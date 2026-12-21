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
import voice.core.data.BookId
import voice.core.data.Ebook
import voice.core.data.EbookFormat
import voice.core.data.store.EbooksStore
import voice.core.opds.komga.KomgaSync
import voice.core.playback.EbookPlayback
import voice.core.playback.EbookPlaybackState
import voice.core.playback.PlayerController
import voice.core.sleeptimer.SleepTimerEnding

/**
 * What is read aloud of [book], or was when it paused, for the reader to mark on its pages.
 * [locator] is null for a PDF.
 */
internal data class ReadAloudPassage(
  val book: Uri,
  val section: Int,
  val range: IntRange,
  val locator: Locator?,
)

/** Reads books aloud on its own, so the reading goes on when the reader closes. */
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
  private var shakeToResumeJob: Job? = null
  private var volume = 1F

  /** The book on screen, the reader records its reading time. */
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
  }

  internal fun setSleepTimer(timer: ReadAloudTimer?) {
    sleepTimer.value = timer
  }

  /** Reads [book] aloud from [from], the place on screen, or from its saved place. */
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
  ): Boolean =
    loading.withLock {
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
      // ux: a finished book starts over, but the last page of a PDF counts as finished too
      val startsOver =
        from == null && ebook.format != EbookFormat.Pdf && ebook.progress >= 1F
      val start =
        firstText(book, place.section, place.offset).takeUnless { startsOver }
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

  /** Goes on where the reader went since the reading paused. */
  private suspend fun followReader(
    loaded: Loaded,
    ebook: Ebook,
    from: Locator?,
  ) {
    if (from == null && ebook.positionModified == loaded.ebook.positionModified) return
    val place = loaded.book.place(ebook, from)
    val (section, offset) = firstText(loaded.book, place.section, place.offset) ?: return
    loaded.ebook = ebook
    loaded.moveTo(section, offset)
    publish()
  }

  private suspend fun firstText(
    book: ReadAloudBook,
    section: Int,
    offset: Int,
  ): Pair<ReadAloudSection, Int>? {
    var start = offset
    for (index in section until book.sectionCount) {
      val text = book.section(index)
      nextSentence(text.text, start)?.let { return text to it.first }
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
    val timer = sleepTimer.value
    if (timer is ReadAloudTimer.Minutes) {
      sleepJob = scope.launch { sleepAfter(timer) }
    }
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
    if (!playing) return
    playing = false
    sleepJob?.cancel()
    audio.letSleep()
    if (shown == null) readingTime.paused()
    publish()
    komgaSync.flush()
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
    reading = scope.launch {
      loading.withLock { catchUp(loaded) }
      voice.prepare()
      readOn(loaded)
      pause()
    }
  }

  private suspend fun catchUp(loaded: Loaded) {
    if (loaded.finished) {
      val (section, offset) = firstText(loaded.book, 0, 0) ?: return
      loaded.moveTo(section, offset)
      return
    }
    val ebook = store.data.first().firstOrNull { it.uri == loaded.ebook.uri } ?: return
    followReader(loaded, ebook, from = null)
  }

  private suspend fun readOn(loaded: Loaded) {
    while (true) {
      val section = loaded.section
      val range = nextPassage(section.text, loaded.offset)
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
      val spoken =
        voice.speak(
          text = section.text.substring(range),
          next = nextPassage(section.text, range.last + 1)?.let(section.text::substring),
          speed = speechRate,
          volume = { volume },
          onNaturalFailed = { send(ReaderMessage.NaturalVoiceUnavailable) },
        )
      if (!spoken) {
        send(ReaderMessage.ReadAloudUnavailable)
        return
      }
      loaded.offset = range.last + 1
    }
  }

  /** Sentences for the natural voice, so it starts speaking soon, longer chunks for the phone's. */
  private fun nextPassage(
    text: String,
    from: Int,
  ): IntRange? =
    // the phone's voice takes a new volume with each passage, so short ones fade out smoothly
    if (voice.usesNatural || volume < 1F) nextSentence(text, from) else nextChunk(text, from)

  private suspend fun save(
    loaded: Loaded,
    range: IntRange,
  ) {
    val now = clock.now().toEpochMilliseconds()
    val moved = loaded.book.save(loaded.ebook, loaded.section, range).copy(positionModified = now)
    loaded.ebook = moved
    if (shown == null || shown == moved.uri) {
      readingTime.opened(BookId(moved.uri), moved.progress)
      readingTime.moved(BookId(moved.uri), moved.progress)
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

  private suspend fun finish(loaded: Loaded) {
    loaded.finished = true
    readingTime.moved(BookId(loaded.ebook.uri), 1F)
    store.updateData { all ->
      all.map { if (it.uri == loaded.ebook.uri) it.copy(progress = 1F) else it }
    }
  }

  override fun skip(by: Duration) = move { loaded ->
    val length = by.toCharacters()
    val from = loaded.offset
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
        break
      }
      target -= section.text.length
      section = next.first
    }
    var start = sentenceStart(section.text, target)
    if (section === loaded.section && length > 0 && start <= from) {
      val current = nextSentence(section.text, from)
      start = current?.let { nextSentence(section.text, it.last + 1)?.first } ?: from
    }
    loaded.moveTo(section, start)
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
  }

  private fun move(to: suspend (Loaded) -> Unit) {
    val target = loaded ?: return
    reading?.cancel()
    scope.launch {
      loading.withLock {
        if (loaded !== target) return@launch
        // order: two quick skips, the first one started to read again
        reading?.cancel()
        to(target)
        val sentence = nextSentence(target.section.text, target.offset)
        if (sentence != null) {
          target.passage = sentence
          save(target, sentence)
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
    state.value =
      loaded?.run {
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
    this.passage.value =
      loaded?.run {
        passage?.let { ReadAloudPassage(ebook.uri, section.index, it, section.locate(it)) }
      }
  }

  private fun send(message: ReaderMessage) {
    val _ = messages.tryEmit(message)
  }

  /**
   * Like the audiobook sleep timer, the voice fades out before it stops. A shake while it fades
   * starts the timer again, and a shake soon after it stopped reads on.
   */
  private suspend fun sleepAfter(timer: ReadAloudTimer.Minutes) {
    val duration = timer.minutes.minutes
    val fadeOut = sleepTimerEnding.fadeOut().coerceIn(Duration.ZERO, duration)
    while (true) {
      volume = 1F
      delay(duration - fadeOut)
      val shaken = coroutineScope {
        val shake = async { sleepTimerEnding.awaitShake() }
        val fading = launch {
          var left = fadeOut
          while (left > Duration.ZERO) {
            volume = fadeVolume(left = left, fadeOut = fadeOut)
            delay(FADE_STEP)
            left -= FADE_STEP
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
    // about 160 words a minute, which both voices speak at normal speed
    const val CHARACTERS_PER_SECOND = 15

    val FADE_STEP = 200.milliseconds
  }
}
