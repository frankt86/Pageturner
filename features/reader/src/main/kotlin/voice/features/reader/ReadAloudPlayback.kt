package voice.features.reader

import android.net.Uri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.DurationUnit
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.readium.r2.shared.publication.Locator
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.core.data.BookCategory
import voice.core.data.BookId
import voice.core.data.Ebook
import voice.core.data.EbookFormat
import voice.core.data.EbookPosition
import voice.core.data.store.EbooksStore
import voice.core.opds.komga.KomgaSync
import voice.core.playback.EbookPlayback
import voice.core.playback.EbookPlaybackState
import voice.core.playback.PlayerController
import voice.core.sleeptimer.SleepTimerEnding

internal data class ReadAloudPassage(
  val book: Uri,
  val section: Int,
  val range: IntRange,
  val locator: Locator?,
)

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
class ReadAloudPlayback(
  private val store: EbooksStore,
  private val books: ReadAloudBooks,
  private val voice: ReadAloudVoice,
  private val audio: ReadAloudAudio,
  private val speechRateStore: ReaderSpeechRateStore,
  private val sleepTimerEnding: SleepTimerEnding,
  private val readingTime: ReadingTimeRecorder,
  private val komgaSync: KomgaSync,
  private val playerController: PlayerController,
  private val clock: Clock,
  dispatcherProvider: DispatcherProvider,
) : EbookPlayback {

  private val scope = MainScope(dispatcherProvider)
  private val loading = Mutex()

  private class Loaded(
    var ebook: Ebook,
    val book: ReadAloudBook,
    var section: ReadAloudSection,
    var offset: Int,
  ) {
    var passage: IntRange? = null
    var finished = false

    fun moveTo(
      section: ReadAloudSection,
      offset: Int,
    ) {
      this.section = section
      this.offset = offset
      passage = null
      finished = false
    }
  }

  private var loaded: Loaded? = null
  private var playing = false
  private var interrupted = false
  private var reading: Job? = null
  private var speechRate = 1F

  override val state: StateFlow<EbookPlaybackState?>
    field = MutableStateFlow<EbookPlaybackState?>(null)

  internal val passage: StateFlow<ReadAloudPassage?>
    field = MutableStateFlow<ReadAloudPassage?>(null)

  internal val messages: SharedFlow<ReaderMessage>
    field = MutableSharedFlow<ReaderMessage>(extraBufferCapacity = 4)

  internal val sleepTimer: StateFlow<ReadAloudTimer?>
    field = MutableStateFlow<ReadAloudTimer?>(null)

  private var sleepJob: Job? = null
  private var sleepLeft: Duration? = null
  private var speaking = false
  private var shakeToResumeJob: Job? = null
  private var volume = 1F

  internal var shown: Uri? = null

  private val listener =
    object : ReadAloudAudio.Listener {
      override fun onInterrupted(transient: Boolean) {
        if (transient) {
          val resumes = playing || interrupted
          silence()
          interrupted = resumes
        } else {
          pause()
        }
      }

      override fun onInterruptionEnd() {
        if (interrupted) play()
      }
    }

  init {
    scope.launch {
      speechRateStore.data.collect {
        speechRate = it
        publish()
      }
    }
    scope.launch {
      var finished: Set<Uri>? = null
      store.data.collect { ebooks ->
        val before = finished
        val now = ebooks.filter { it.startsOver() }.map { it.uri }.toSet()
        finished = now
        // mirror: like for audiobooks, a sync that finishes the book turns the chapter timer off
        val book = loaded?.ebook?.uri ?: shown ?: return@collect
        if (before != null && !playing && book in now && book !in before) endChapterTimer()
      }
    }
  }

  // order: known before the place is stored, so the reader doesn't take it for a synced one
  private var lastSaved: Pair<Uri, Long>? = null

  internal fun savedAt(book: Uri): Long = lastSaved?.takeIf { it.first == book }?.second ?: 0

  internal fun setSleepTimer(timer: ReadAloudTimer?) {
    sleepJob?.cancel()
    sleepLeft = null
    volume = 1F
    sleepTimer.value = timer
    if (playing) startSleepTimer()
  }

  private fun startSleepTimer() {
    val timer = sleepTimer.value as? ReadAloudTimer.Minutes ?: return
    sleepJob = scope.launch { sleepAfter(timer) }
  }

  internal fun start(
    book: Uri,
    from: Locator? = null,
  ) {
    scope.launch {
      if (load(book, from)) {
        play()
        playerController.showEbook()
      } else {
        send(ReaderMessage.NothingToReadAloud)
      }
    }
  }

  override suspend fun load(book: Uri): Boolean = load(book, from = null)

  private suspend fun load(
    uri: Uri,
    from: Locator?,
  ): Boolean = loading.withLock {
    val stored = store.data.first().firstOrNull { it.uri == uri } ?: return false
    val current = loaded
    if (current != null && current.ebook.uri == uri) {
      if (!playing) followReader(current, stored, from)
      return true
    }
    val book = books.open(stored) ?: return false
    // order: opening a book for the first time can convert its place
    val ebook = store.data.first().firstOrNull { it.uri == uri } ?: stored
    val place = book.place(ebook, from)
    val start =
      firstText(book, place.section, place.offset).takeUnless { from == null && ebook.startsOver() }
        ?: firstText(book, 0, 0)
    if (start == null) {
      book.close()
      return false
    }
    val lastOpened = clock.now().toEpochMilliseconds()
    store.updateData { all ->
      all.map { if (it.uri == uri) it.copy(lastOpened = lastOpened) else it }
    }
    silence()
    shakeToResumeJob?.cancel()
    loaded = Loaded(ebook, book, start.first, start.second)
    publish()
    if (current != null) scope.launch { current.book.close() }
    true
  }

  private suspend fun followReader(
    loaded: Loaded,
    ebook: Ebook,
    from: Locator?,
  ) {
    if (from == null && ebook.positionModified == loaded.ebook.positionModified) return
    val place =
      if (from == null && ebook.startsOver()) EbookPosition() else loaded.book.place(ebook, from)
    val (section, offset) = firstText(loaded.book, place.section, place.offset) ?: return
    loaded.ebook = ebook
    loaded.moveTo(section, offset)
    publish()
  }

  /** Goes to where a sync or the reader moved the book since, so a skip starts from there. */
  private suspend fun followForSkip(loaded: Loaded) {
    val ebook = store.data.first().firstOrNull { it.uri == loaded.ebook.uri } ?: return
    if (ebook.positionModified == loaded.ebook.positionModified) return
    if (!ebook.startsOver()) {
      followReader(loaded, ebook, from = null)
      return
    }
    val last = lastText(loaded.book, loaded.book.sectionCount - 1) ?: return
    loaded.ebook = ebook
    loaded.moveTo(last, last.text.length)
    loaded.finished = true
  }

  // ux: a finished book starts over, but the last page of a PDF counts as finished too
  private fun Ebook.startsOver(): Boolean = format != EbookFormat.Pdf && progress >= 1F

  private suspend fun firstText(
    book: ReadAloudBook,
    section: Int,
    offset: Int,
  ): Pair<ReadAloudSection, Int>? {
    var start = offset
    for (index in section until book.sectionCount) {
      val text = book.section(index)
      nextSentence(text.text, start)?.let {
        return text to it.first
      }
      start = 0
    }
    return null
  }

  override fun play() {
    val loaded = loaded ?: return
    if (playing) return
    if (!audio.start(listener)) return
    interrupted = false
    playing = true
    volume = 1F
    shakeToResumeJob?.cancel()
    startSleepTimer()
    publish()
    read(loaded)
  }

  override fun pause() {
    silence()
    audio.stop()
  }

  private fun silence() {
    reading?.cancel()
    interrupted = false
    speaking = false
    if (!playing) return
    playing = false
    sleepJob?.cancel()
    audio.letSleep()
    if (shown == null) readingTime.paused()
    publish()
    komgaSync.flush()
  }

  override fun pauseForMark(
    book: Uri,
    category: BookCategory,
  ) {
    if (loaded?.ebook?.uri != book) return
    pause()
    shakeToResumeJob?.cancel()
    if (category == BookCategory.FINISHED) endChapterTimer()
  }

  private fun endChapterTimer() {
    if (sleepTimer.value == ReadAloudTimer.EndOfChapter) sleepTimer.value = null
  }

  override fun stop() {
    pause()
    shakeToResumeJob?.cancel()
    val previous = loaded ?: return
    loaded = null
    publish()
    voice.release()
    scope.launch { previous.book.close() }
  }

  private fun read(loaded: Loaded) {
    reading?.cancel()
    speaking = false
    reading = scope.launch {
      loading.withLock { catchUp(loaded) }
      audio.keepAwake()
      if (voice.prepare()) readOn(loaded) else send(ReaderMessage.ReadAloudUnavailable)
      pause()
    }
  }

  private suspend fun catchUp(loaded: Loaded) {
    val ebook = store.data.first().firstOrNull { it.uri == loaded.ebook.uri }
    val moved = ebook != null && ebook.positionModified != loaded.ebook.positionModified
    if (loaded.finished && !moved) {
      val (section, offset) = firstText(loaded.book, 0, 0) ?: return
      loaded.moveTo(section, offset)
      return
    }
    if (ebook != null) followReader(loaded, ebook, from = null)
  }

  private suspend fun readOn(loaded: Loaded) {
    while (true) {
      val section = loaded.section
      val range = nextSentence(section.text, loaded.offset)
      if (range == null) {
        val next = firstText(loaded.book, section.index + 1, 0)
        if (next == null) {
          finish(loaded)
          return
        }
        loaded.moveTo(next.first, next.second)
        if (sleepTimer.value == ReadAloudTimer.EndOfChapter) {
          sleepTimer.value = null
          return
        }
        continue
      }
      loaded.offset = range.first
      loaded.passage = range
      audio.keepAwake()
      publish()
      save(loaded, range)
      speaking = true
      val spoken =
        voice.speak(
          text = section.text.substring(range),
          next = nextSentence(section.text, range.last + 1)?.let(section.text::substring),
          speed = speechRate,
          volume = { volume },
        )
      if (!spoken) {
        send(ReaderMessage.ReadAloudUnavailable)
        return
      }
      loaded.offset = range.last + 1
    }
  }

  private suspend fun save(
    loaded: Loaded,
    range: IntRange,
    atEnd: Boolean = false,
  ) {
    val now = moveTime(loaded)
    val saved = loaded.book.save(loaded.ebook, loaded.section, range)
    val moved = saved.copy(positionModified = now, progress = if (atEnd) 1F else saved.progress)
    val before = loaded.ebook.progress
    loaded.ebook = moved
    if (shown == null || shown == moved.uri) {
      // order: from the place before, so a skip to the end counts as finished in the statistics
      readingTime.opened(BookId(moved.uri), if (atEnd) before else moved.progress)
      readingTime.moved(BookId(moved.uri), moved.progress)
      // guard: a skip while paused would count the pause as reading time
      if (shown == null && !playing) readingTime.paused()
    }
    store.updateData { all ->
      all.map {
        if (it.uri == moved.uri) {
          it.copy(
            position = moved.position,
            readiumLocator = moved.readiumLocator,
            progress = moved.progress,
            positionModified = now,
          )
        } else {
          it
        }
      }
    }
  }

  private suspend fun moveTime(loaded: Loaded): Long {
    val ebook = store.data.first().firstOrNull { it.uri == loaded.ebook.uri }
    // guard: a place synced from a device with a clock ahead would win over each new one
    val now = maxOf(clock.now().toEpochMilliseconds(), (ebook?.positionModified ?: 0) + 1)
    lastSaved = loaded.ebook.uri to now
    return now
  }

  private suspend fun finish(loaded: Loaded) {
    endChapterTimer()
    // order: with a time of its own, so the end reaches the other devices
    val now = moveTime(loaded)
    loaded.ebook = loaded.ebook.copy(progress = 1F, positionModified = now)
    readingTime.moved(BookId(loaded.ebook.uri), 1F)
    store.updateData { all ->
      all.map {
        if (it.uri == loaded.ebook.uri) it.copy(progress = 1F, positionModified = now) else it
      }
    }
    // order: a skip that stops the saving still has to finish the book
    loaded.finished = true
  }

  override fun skip(by: Duration) = move { loaded ->
    if (!playing) followForSkip(loaded)
    val length = by.toCharacters()
    // mirror: like for audiobooks, a skip forward keeps a book that ended finished
    if (loaded.finished && length > 0) return@move false
    val from = loaded.offset
    var pastEnd = false
    var section = loaded.section
    var target = from + length
    while (target < 0) {
      val previous = lastText(loaded.book, section.index - 1)
      if (previous == null) {
        target = 0
      } else {
        section = previous
        target += section.text.length
      }
    }
    while (target >= section.text.length) {
      val next = firstText(loaded.book, section.index + 1, 0)
      if (next == null) {
        target = section.text.length - 1
        pastEnd = true
        break
      }
      target -= section.text.length
      section = next.first
    }
    var start = sentenceStart(section.text, target)
    if (section === loaded.section && length > 0 && start <= from) {
      val current = nextSentence(section.text, from)
      start = current?.let { nextSentence(section.text, it.last + 1)?.first } ?: section.text.length
    }
    if (length > 0 && nextSentence(section.text, start) == null) {
      // order: reading on from the end of a chapter would turn the chapter timer off and pause
      val next = firstText(loaded.book, section.index + 1, 0)
      if (next != null) {
        section = next.first
        start = next.second
      } else {
        pastEnd = true
        if (start == section.text.length) start = from
      }
    }
    // mirror: like for audiobooks, a paused skip finishes the book at its end. While it reads, the
    // last sentence is still read.
    val finishes = pastEnd && !playing
    if (finishes) start = sentenceStart(section.text, section.text.trimEnd().lastIndex)
    loaded.moveTo(section, start)
    finishes
  }

  private suspend fun lastText(
    book: ReadAloudBook,
    index: Int,
  ): ReadAloudSection? {
    for (previous in index downTo 0) {
      val section = book.section(previous)
      if (section.text.isNotBlank()) return section
    }
    return null
  }

  override fun seekTo(position: Duration) = move { loaded ->
    loaded.moveTo(
      section = loaded.section,
      offset = sentenceStart(loaded.section.text, position.toCharacters()),
    )
    false
  }

  /** [to] moves the place and returns whether the book ends there. */
  private fun move(to: suspend (Loaded) -> Boolean) {
    val target = loaded ?: return
    reading?.cancel()
    scope.launch {
      loading.withLock {
        if (loaded !== target) return@launch
        // order: two quick skips, the first one started to read again
        reading?.cancel()
        val atEnd = to(target)
        val sentence = nextSentence(target.section.text, target.offset)
        if (sentence != null) {
          target.passage = sentence
          save(target, sentence, atEnd)
        }
        if (atEnd) {
          endChapterTimer()
          target.offset = target.section.text.length
          target.finished = true
        }
      }
      publish()
      if (playing) read(target)
    }
  }

  private fun Duration.toCharacters(): Int =
    (toDouble(DurationUnit.SECONDS) * CHARACTERS_PER_SECOND * speechRate).roundToInt()

  private fun Int.charactersToTime(): Duration =
    (this * 1000L / (CHARACTERS_PER_SECOND * speechRate)).toLong().milliseconds

  private fun publish() {
    val loaded = loaded
    state.value = loaded?.run {
      EbookPlaybackState(
        book = ebook.uri,
        title = ebook.title,
        author = ebook.shownAuthor,
        cover = ebook.shownCover,
        section = section.index,
        chapter = section.title,
        playing = playing,
        position = offset.charactersToTime(),
        duration = section.text.length.charactersToTime(),
      )
    }
    this.passage.value = loaded?.run {
      passage?.let { ReadAloudPassage(ebook.uri, section.index, it, section.locate(it)) }
    }
  }

  private fun send(message: ReaderMessage) {
    val _ = messages.tryEmit(message)
  }

  private suspend fun sleepAfter(timer: ReadAloudTimer.Minutes) {
    val duration = timer.minutes.minutes
    val fadeOut = sleepTimerEnding.fadeOut().coerceIn(Duration.ZERO, duration)
    while (true) {
      volume = 1F
      var left = sleepLeft ?: duration
      // product: like for audiobooks, only the time the voice speaks counts, and a pause keeps the
      // rest
      while (left > fadeOut) {
        val step = minOf(left - fadeOut, SLEEP_STEP)
        delay(step)
        if (speaking) left -= step
        sleepLeft = left
      }
      val shaken = coroutineScope {
        val shake = async { sleepTimerEnding.awaitShake() }
        val fading = launch {
          while (left > Duration.ZERO) {
            volume = fadeVolume(left = left, fadeOut = fadeOut)
            delay(FADE_STEP)
            if (speaking) left -= FADE_STEP
            sleepLeft = left
          }
        }
        select {
          fading.onJoin { false }
          shake.onAwait { true }
        }
          .also {
            fading.cancel()
            shake.cancel()
          }
      }
      sleepLeft = null
      if (!shaken) break
    }
    sleepTimer.value = null
    shakeToResumeJob = scope.launch {
      val shaken = withTimeoutOrNull(SHAKE_TO_RESUME) { sleepTimerEnding.awaitShake() }
      if (shaken != null) {
        sleepTimer.value = timer
        shakeToResumeJob = null
        play()
      }
    }
    pause()
  }

  private companion object {
    // platform: about 160 words a minute, which the voice speaks at normal speed
    const val CHARACTERS_PER_SECOND = 15

    val FADE_STEP = 200.milliseconds
    val SLEEP_STEP = 500.milliseconds
  }
}
