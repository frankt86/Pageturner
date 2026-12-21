@file:OptIn(ExperimentalReadiumApi::class)

package voice.features.reader

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.services.content.Content
import org.readium.r2.shared.publication.services.content.content
import org.readium.r2.shared.publication.services.locateProgression
import org.readium.r2.shared.publication.services.search.search
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.core.data.BookId
import voice.core.data.Ebook
import voice.core.data.EbookFormat
import voice.core.data.EbookPosition
import voice.core.data.EditionPlace
import voice.core.data.Highlight
import voice.core.data.HighlightColor
import voice.core.data.ReaderSettings
import voice.core.data.ReadingPace
import voice.core.data.audiobookOf
import voice.core.data.chapterIn
import voice.core.data.positionAt
import voice.core.data.repo.BookRepository
import voice.core.data.store.CurrentBookStore
import voice.core.data.store.EbooksStore
import voice.core.ebook.PdfOpenException
import voice.core.ebook.PdfProblem
import voice.core.ebook.bookTextFile
import voice.core.ebook.bookTextFolder
import voice.core.ebook.openPdf
import voice.core.ebook.parseEpub
import voice.core.logging.api.Logger
import voice.core.opds.komga.KomgaSync
import voice.core.opds.komga.RemotePlace
import voice.core.opds.komga.isSamePlaceAs
import voice.core.playback.PlayerController
import voice.core.sleeptimer.SleepTimerEnding
import voice.navigation.Destination
import voice.navigation.Navigator

internal sealed interface ReaderContent {
  val title: String
  val sectionCount: Int

  class Epub(
    override val title: String,
    val chapters: List<String>,
    val chapterTitles: List<String?>,
  ) : ReaderContent {
    override val sectionCount: Int
      get() = chapters.size

    val totalLength: Int = chapters.sumOf { it.length }
  }

  class Pdf(
    override val title: String,
    val pdf: PdfFile,
  ) : ReaderContent {
    override val sectionCount: Int
      get() = pdf.pageCount
  }
}

internal sealed interface ReaderState {
  data object Loading : ReaderState

  data class Failed(val failure: ReaderFailure) : ReaderState

  /** A PDF that needs a password, [wrongPassword] after the one typed in didn't open it. */
  data class Locked(val wrongPassword: Boolean) : ReaderState

  data class Loaded(
    val content: ReaderContent,
    val position: EbookPosition,
    val readingAloud: Boolean,
    /** The part of the text read aloud right now, in the section of [position]. */
    val readingRange: IntRange?,
    val settings: ReaderSettings,
    val voice: VoiceState,
    val bookmarks: List<EbookPosition> = emptyList(),
    val highlights: List<Highlight> = emptyList(),
    /** Shown for a moment after jumping to a search result. */
    val searchMatch: BookRange? = null,
    /** The book in the new book engine, while it's on. */
    val readium: ReadiumBook? = null,
    val pace: ReadingPace = ReadingPace(),
    /** The file names of the fonts the reader added. */
    val fonts: List<String> = emptyList(),
    val fontImportFailed: Boolean = false,
    /** A themes file couldn't be written or had no themes. */
    val themesFileFailed: Boolean = false,
    /** The library has the audiobook of this book. */
    val audiobook: Boolean = false,
  ) : ReaderState
}

internal data class VoiceState(
  val natural: Boolean,
  val naturalReady: Boolean,
  /** 0 to 1 while the natural voice downloads. */
  val downloadProgress: Float?,
  val downloadFailed: Boolean,
  val speechRate: Float,
  /** The voices of the natural voice for the phone's language, empty if it doesn't speak it. */
  val speakers: List<NaturalSpeaker>,
  val speaker: NaturalSpeaker?,
  val sleepTimer: ReadAloudTimer? = null,
)

internal sealed interface ReadAloudTimer {
  data class Minutes(val minutes: Int) : ReadAloudTimer

  data object EndOfChapter : ReadAloudTimer
}

internal enum class ReaderMessage {
  ReadAloudUnavailable,
  NothingToReadAloud,
  NaturalVoiceUnavailable,
  MovedToRemotePlace,
  MovedToSyncedPlace,
}

@AssistedInject
class ReaderViewModel(
  private val store: EbooksStore,
  private val settingsStore: ReaderSettingsStore,
  private val naturalVoiceStore: ReaderNaturalVoiceStore,
  private val naturalSpeakerStore: ReaderNaturalSpeakerStore,
  private val speechRateStore: ReaderSpeechRateStore,
  private val paceStore: ReadingPaceStore,
  private val application: Application,
  private val navigator: Navigator,
  private val dispatcherProvider: DispatcherProvider,
  private val komgaSync: KomgaSync,
  private val readingTime: ReadingTimeRecorder,
  private val readAloudSession: ReadAloudSession,
  private val bookRepository: BookRepository,
  private val playerController: PlayerController,
  private val currentBookStore: CurrentBookStore,
  private val sleepTimerEnding: SleepTimerEnding,
  @Assisted private val uri: Uri,
  @Assisted private val start: EditionPlace?,
) {

  private val bookId = BookId(uri)

  // the reading time counts while the reader shows a book
  private var resumed = false
  private var readProgress: Float? = null

  private val scope = MainScope(dispatcherProvider)
  private var content by mutableStateOf<ReaderContent?>(null)

  /** Shown with the new engine while the old one's text is read. */
  private var textPending by mutableStateOf<ReaderContent.Epub?>(null)
  private var textFailed by mutableStateOf(false)
  private var failure by mutableStateOf<ReaderFailure?>(null)
  private var locked by mutableStateOf<ReaderState.Locked?>(null)

  /** The EPUB to read, which for a Kindle book is the one converted from it. */
  private var epubUri = uri
  private var position by mutableStateOf(EbookPosition())
  private var readAloudJob by mutableStateOf<Job?>(null)
  private var readAloud: ReadAloud? = null
  private var sleepTimer by mutableStateOf<ReadAloudTimer?>(null)
  private var sleepJob: Job? = null
  private var shakeToResumeJob: Job? = null

  /** Goes down while the sleep timer fades out. */
  @Volatile private var readAloudVolume = 1F
  private var opened: Ebook? = null
  private var readingRange by mutableStateOf<IntRange?>(null)
  private var settings by mutableStateOf(ReaderSettings())
  private var fonts by mutableStateOf(emptyList<String>())
  private var fontImportFailed by mutableStateOf(false)
  private var themesFileFailed by mutableStateOf(false)
  private var audiobook by mutableStateOf<BookId?>(null)
  private val neuralVoice by lazy { NeuralVoice(application) }
  private var naturalVoice by mutableStateOf(true)
  private var naturalReady by mutableStateOf(false)
  private var downloadProgress by mutableStateOf<Float?>(null)
  private var downloadFailed by mutableStateOf(false)
  private var speechRate by mutableFloatStateOf(1F)
  private val speakers = naturalSpeakers(Locale.getDefault())
  private var speakerId by mutableIntStateOf(-1)
  private val selectedSpeaker: NaturalSpeaker?
    get() = speakers.firstOrNull { it.id == speakerId } ?: speakers.firstOrNull()

  private var bookmarks by mutableStateOf(emptyList<EbookPosition>())
  private var highlights by mutableStateOf(emptyList<Highlight>())
  private var searchMatch by mutableStateOf<BookRange?>(null)
  private var searchMatchJob: Job? = null
  private var readium by mutableStateOf<ReadiumBook?>(null)
  private var useNaturalVoice = false
  private var pace by mutableStateOf(ReadingPace())
  private var lastProgress: Double? = null
  private var lastProgressAt = 0L

  /**
   * Whether the reader moved since the book opened, so a place from the server that comes later
   * doesn't take them away.
   */
  private var turnedPage = false

  /** When the place shown was reached, here or on another device. A later one comes from a sync. */
  private var placeModified = 0L

  /** The pages for a new place aren't shown yet. */
  private var settling = true
  private val syncJobs = mutableListOf<Job>()

  /** The place from the server the book went to, for the new engine when it's switched on later. */
  private var remotePlace: RemotePlace? = null

  private val messageChannel = Channel<ReaderMessage>(Channel.CONFLATED)
  internal val messages: Flow<ReaderMessage> = messageChannel.receiveAsFlow()

  private val readiumJumpChannel = Channel<Locator>(Channel.CONFLATED)
  internal val readiumJumps: Flow<Locator> = readiumJumpChannel.receiveAsFlow()

  init {
    scope.launch {
      settingsStore.data.collect { settings = it }
    }
    scope.launch {
      speechRateStore.data.collect { speechRate = it }
    }
    scope.launch {
      fonts = withContext(dispatcherProvider.io) { importedFonts(application) }
    }
    scope.launch {
      paceStore.data.collect { pace = it }
    }
    scope.launch {
      naturalSpeakerStore.data.collect { speakerId = it }
    }
    scope.launch {
      readAloudSession.commands.collect { command ->
        if (readAloudSession.now.value?.book != uri) return@collect
        when (command) {
          ReadAloudCommand.Play -> onStartReadingClick()
          ReadAloudCommand.Pause -> stopReadingAloud()
          ReadAloudCommand.Stop -> {
            stopReadingAloud()
            readAloudSession.clear(uri)
          }
        }
      }
    }
    scope.launch {
      naturalReady = withContext(dispatcherProvider.io) { neuralVoice.isDownloaded }
      naturalVoice = naturalVoiceStore.data.first()
      if (naturalReady && naturalVoice) neuralVoice.prepare()
    }
    scope.launch {
      val stored = store.data.first().firstOrNull { it.uri == uri }
      if (stored == null) {
        failure = ReaderFailure.Unknown
        return@launch
      }
      open(stored, stored.pdfPassword, typed = false)
      audiobook =
        withContext(dispatcherProvider.io) { bookRepository.all().audiobookOf(stored)?.id }
    }
  }

  /**
   * Opens the book, a PDF with [password] if it's locked. [typed] is set when the reader just typed
   * it in.
   */
  private suspend fun open(
    stored: Ebook,
    password: String?,
    typed: Boolean,
  ) {
    val started = SystemClock.elapsedRealtime()
    // the book shows at the place here right away, a newer one from the server follows when it
    // comes
    val newerPlace = scope.async { komgaSync.newerPlace(stored) }
    val epub = stored.format != EbookFormat.Pdf
    if (stored.format.isKindle) {
      // both engines read the EPUB converted from it, made once and kept
      epubUri =
        try {
          withContext(dispatcherProvider.io) { kindleEpubUri(application, uri) }
        } catch (e: Exception) {
          Logger.w(e, "Could not convert a ${stored.format}")
          newerPlace.cancel()
          failure = readerFailure(e)
          return
        }
    }
    val newEngine = epub && settingsStore.data.first().newBookEngine
    val book = if (newEngine) openReadium(stored, start = start) else null
    val loaded =
      if (book == null) {
        try {
          withContext(dispatcherProvider.io) { load(stored, password) }
        } catch (e: PdfOpenException) {
          newerPlace.cancel()
          if (e.problem == PdfProblem.Password || e.problem == PdfProblem.WrongPassword) {
            // a kept password that stopped working isn't one the reader just got wrong
            locked = ReaderState.Locked(wrongPassword = typed)
          } else {
            Logger.w(e, "Could not open a ${stored.format}")
            failure = readerFailure(e)
          }
          return
        } catch (e: Exception) {
          Logger.w(e, "Could not open a ${stored.format}")
          newerPlace.cancel()
          failure = readerFailure(e)
          return
        }
      } else {
        null
      }
    opened = stored
    position = stored.position
    placeModified = stored.positionModified
    readProgress = stored.progress
    if (resumed) readingTime.opened(bookId, stored.progress)
    bookmarks = stored.bookmarks
    highlights = stored.highlights
    if (book != null) {
      textPending =
        ReaderContent.Epub(
          title = stored.customName ?: book.publication.metadata.title ?: stored.name,
          chapters = emptyList(),
          chapterTitles = emptyList(),
        )
    }
    readium = book
    content = loaded
    if (start != null && loaded != null) moveTo(positionAt(loaded, start))
    Logger.d(
      "Showing the ${stored.format} after ${SystemClock.elapsedRealtime() - started} ms, in the new engine: ${book != null}",
    )
    scope.launch {
      store.updateData { ebooks ->
        ebooks.map {
          // the password is kept, so the PDF opens without it next time
          if (it.uri == uri)
            it.copy(lastOpened = System.currentTimeMillis(), pdfPassword = password)
          else it
        }
      }
    }
    scope.launch {
      val place =
        try {
          newerPlace.await()
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Logger.w(e, "Could not take the place from Komga")
          null
        }
      if (place != null) takeRemotePlace(stored, place)
    }
    followSync()
    if (book != null) {
      // the new engine shows the book, the text of the old one is for the time left and when
      // switching back
      content =
        try {
          withContext(dispatcherProvider.io) { load(stored, password) }
        } catch (e: Exception) {
          Logger.w(e, "Could not read the text of an EPUB")
          textFailed = true
          null
        }
    }
    if (epub && !newEngine) {
      val _ = settingsStore.data.first { it.newBookEngine }
      val latest = store.data.first().firstOrNull { it.uri == uri } ?: stored
      readium = openReadium(latest, remotePlace, start)
    }
  }

  private suspend fun openReadium(
    ebook: Ebook,
    place: RemotePlace? = null,
    start: EditionPlace? = null,
  ): ReadiumBook? {
    val started = SystemClock.elapsedRealtime()
    val book =
      withContext(dispatcherProvider.io) {
        openReadiumBook(application, epubUri, ebook, place, start)
      }
    Logger.d(
      "The new engine took ${SystemClock.elapsedRealtime() - started} ms to open the book, opened: ${book != null}",
    )
    if (book != null) {
      scope.launch {
        val pages = withContext(dispatcherProvider.io) { book.publication.printPages() }
        book.printPages = pages
      }
    }
    return book
  }

  /** The chapter of [place] by its title, else the same part of the whole book. */
  private fun positionAt(
    content: ReaderContent,
    place: EditionPlace,
  ): EbookPosition =
    when (content) {
      is ReaderContent.Epub -> {
        val total = content.totalLength.coerceAtLeast(1)
        val starts = content.chapters.runningFold(0) { start, chapter -> start + chapter.length }
        val section =
          place.chapterIn(
            titles = content.chapterTitles,
            starts = starts.map { it.toFloat() / total },
          )
        if (section != null) {
          val length = content.chapters[section].length
          EbookPosition(section, (length * place.inChapter.coerceIn(0F, 1F)).toInt())
        } else {
          positionAtFraction(content, place.fraction)
        }
      }
      is ReaderContent.Pdf -> positionAtFraction(content, place.fraction)
    }

  private fun positionAtFraction(
    content: ReaderContent,
    fraction: Float,
  ): EbookPosition =
    when (content) {
      is ReaderContent.Epub -> {
        var left = (content.totalLength * fraction.coerceIn(0F, 1F)).toInt()
        val section =
          content.chapters.indexOfFirst { chapter ->
            (left < chapter.length).also { inside -> if (!inside) left -= chapter.length }
          }
        if (section == -1) EbookPosition(content.sectionCount - 1, 0)
        else EbookPosition(section, left)
      }
      is ReaderContent.Pdf ->
        EbookPosition((fraction * (content.sectionCount - 1)).roundToInt().coerceAtLeast(0), 0)
    }

  /** Where the reader is, for the audiobook to find: the chapter and the place in it. */
  private fun editionPlace(): EditionPlace {
    val fraction = readProgress ?: 0F
    val book = readium?.takeIf { settings.newBookEngine }
    if (book != null) {
      val locator = book.locator ?: return EditionPlace(fraction)
      return EditionPlace(
        fraction = fraction,
        chapter = book.chapterTitle(locator),
        inChapter = locator.locations.progression?.toFloat() ?: 0F,
      )
    }
    val content = content as? ReaderContent.Epub ?: return EditionPlace(fraction)
    val section = position.section
    val length = content.chapters.getOrNull(section)?.length ?: return EditionPlace(fraction)
    return EditionPlace(
      fraction = fraction,
      chapter = content.chapterTitles.getOrNull(section),
      inChapter = position.offset.toFloat() / length.coerceAtLeast(1),
    )
  }

  internal fun onListenClick() {
    val id = audiobook ?: return
    val place = editionPlace()
    stopReadingAloud()
    scope.launch {
      val book = bookRepository.get(id) ?: return@launch
      val (chapter, time) = book.positionAt(place)
      playerController.pauseIfCurrentBookDifferentFrom(id)
      bookRepository.updateBook(id) {
        it.copy(
          currentChapter = chapter,
          positionInChapter = time,
          lastPlayedAt = Clock.System.now(),
        )
      }
      // the player keeps the place of the book it has loaded and would write it back
      if (currentBookStore.data.first() == id && playerController.livePlaybackState(id) != null) {
        playerController.setPosition(time, chapter)
      }
      currentBookStore.updateData { id }
      playerController.play()
      navigator.goTo(Destination.Playback(id))
    }
  }

  private suspend fun takeRemotePlace(
    stored: Ebook,
    place: RemotePlace,
  ) {
    // opened at the place of the audiobook, which is newer than the server's
    val action = remotePlaceAction(place, stored.progress, turnedPage || start != null)
    Logger.d("A newer place from Komga: $action")
    when (action) {
      RemotePlaceAction.Ignore -> Unit
      RemotePlaceAction.Note,
      RemotePlaceAction.KeepForNextTime -> {
        val _ = takePlace(stored, place, content)
      }
      RemotePlaceAction.Jump -> {
        val ebook = takePlace(stored, place, content)
        remotePlace = place
        position = ebook.position
        readium?.let { book ->
          val locator =
            book.publication.locatorAt(place)
              ?: book.publication.locateProgression(place.totalProgression)
              ?: return@let
          // the pages that aren't made yet start there, the ones on screen go there
          jumpTo(book, locator)
        }
        messageChannel.trySend(ReaderMessage.MovedToRemotePlace)
      }
    }
  }

  private fun jumpTo(
    book: ReadiumBook,
    locator: Locator,
  ) {
    settling = true
    book.locator = locator
    readiumJumpChannel.trySend(locator)
  }

  private fun followSync() {
    val ebook = store.data.mapNotNull { ebooks -> ebooks.firstOrNull { it.uri == uri } }
    syncJobs += scope.launch {
      ebook
        .distinctUntilChanged { old, new ->
          old.bookmarks == new.bookmarks &&
            old.highlights == new.highlights &&
            old.readiumBookmarks == new.readiumBookmarks &&
            old.readiumHighlights == new.readiumHighlights
        }
        .collect {
          bookmarks = it.bookmarks
          highlights = it.highlights
          readium?.bookmarks = it.locatedBookmarks()
          readium?.highlights = it.locatedHighlights()
        }
    }
    syncJobs += scope.launch {
      ebook
        .distinctUntilChangedBy { it.positionModified }
        .collect { if (it.positionModified > placeModified) takeSyncedPlace(it) }
    }
  }

  private suspend fun takeSyncedPlace(ebook: Ebook) {
    placeModified = ebook.positionModified
    // product: like an audiobook that plays, a book read aloud stays where it is
    if (readAloudJob != null) return
    val book = readium
    if (book != null) {
      val locator =
        ebook.readiumLocator?.toLocator()
          ?: book.publication.locateProgression(ebook.progress.toDouble())
          ?: return
      if (book.locator?.isSamePlaceAs(locator) == true) return
      jumpTo(book, locator)
    } else {
      if (position == ebook.position) return
      position = ebook.position
    }
    readProgress = ebook.progress
    messageChannel.trySend(ReaderMessage.MovedToSyncedPlace)
  }

  // guard: a device with a clock ahead would otherwise pull the reader back after every page
  private fun nextMoveTime(): Long =
    maxOf(System.currentTimeMillis(), placeModified + 1).also { placeModified = it }

  private fun updateEbook(transform: (Ebook) -> Ebook) {
    scope.launch {
      store.updateData { ebooks -> ebooks.map { if (it.uri == uri) transform(it) else it } }
    }
  }

  internal fun onPasswordEnter(password: String) {
    if (locked == null) return
    locked = null
    scope.launch {
      val stored = store.data.first().firstOrNull { it.uri == uri }
      if (stored == null) {
        failure = ReaderFailure.Unknown
      } else {
        open(stored, password, typed = true)
      }
    }
  }

  internal fun onPasswordCancel() {
    navigator.goBack()
  }

  /** Moves to the place from the server, unless it's about where the book is already. */
  private suspend fun takePlace(
    ebook: Ebook,
    place: RemotePlace,
    content: ReaderContent?,
  ): Ebook {
    val moved = !place.isSamePlaceAs(ebook.progress)
    // while the text isn't read yet, the new engine shows the book and the old one's place stays
    val newPosition = if (moved && content != null) place.position(content) else ebook.position
    val progress = if (moved) place.totalProgression.toFloat() else ebook.progress
    fun Ebook.withPlace() =
      copy(
        position = newPosition,
        progress = progress,
        // the new book engine finds the place from the server or the progress
        readiumLocator = if (moved) null else readiumLocator,
        positionModified = place.modified,
        opdsSource = opdsSource?.copy(syncedPosition = place.modified),
      )
    placeModified = maxOf(placeModified, place.modified)
    store.updateData { ebooks -> ebooks.map { if (it.uri == uri) it.withPlace() else it } }
    return ebook.withPlace()
  }

  private fun load(
    ebook: Ebook,
    password: String?,
  ): ReaderContent {
    return when (ebook.format) {
      EbookFormat.Epub,
      EbookFormat.Mobi,
      EbookFormat.Azw3 -> {
        val text = bookText()
        ReaderContent.Epub(
          title = ebook.customName ?: text.title ?: ebook.name,
          chapters = text.chapters,
          chapterTitles = text.chapterTitles,
        )
      }
      EbookFormat.Pdf -> {
        ReaderContent.Pdf(title = ebook.title, pdf = PdfFile(openPdf(application, uri, password)))
      }
    }
  }

  /** The text of the EPUB, from the cache when the file is the same as when it was read last. */
  private fun bookText(): BookText {
    val started = SystemClock.elapsedRealtime()
    val folder = bookTextFolder(application)
    val file = bookTextFile(folder, uri.toString())
    val key = bookTextKey(application, uri)
    key
      ?.let { readBookText(file, it) }
      ?.let { cached ->
        Logger.d(
          "Read the text of ${cached.chapters.size} chapters from the cache in ${SystemClock.elapsedRealtime() - started} ms",
        )
        return cached
      }
    // keyed by the book's own file, which also decides when a Kindle book is converted again
    val epub = application.contentResolver.openInputStream(epubUri)!!.use { parseEpub(it) }
    val text = BookText(epub.title, epub.chapters.map { it.text }, epub.chapters.map { it.title })
    Logger.d(
      "Read the text of ${text.chapters.size} chapters from the book in ${SystemClock.elapsedRealtime() - started} ms",
    )
    if (key != null) {
      try {
        writeBookText(file, key, text)
        pruneBookTexts(folder)
      } catch (e: IOException) {
        Logger.w(e, "Could not keep the text of a book")
      }
    }
    return text
  }

  internal fun state(): ReaderState {
    // when the new engine can't open the book, the old one shows it
    val readium = readium?.takeIf { settings.newBookEngine }
    val content = content ?: textPending?.takeIf { readium != null }
    val failure = failure ?: ReaderFailure.Unknown.takeIf { readium == null && textFailed }
    val locked = locked
    return when {
      failure != null -> ReaderState.Failed(failure)
      locked != null -> locked
      content == null -> ReaderState.Loading
      else ->
        ReaderState.Loaded(
          content = content,
          position = position,
          readingAloud = readAloudJob != null,
          readingRange = readingRange,
          settings = settings,
          voice =
            VoiceState(
              natural = naturalVoice,
              naturalReady = naturalReady,
              downloadProgress = downloadProgress,
              downloadFailed = downloadFailed,
              speechRate = speechRate,
              speakers = speakers,
              speaker = selectedSpeaker,
              sleepTimer = sleepTimer,
            ),
          bookmarks = bookmarks,
          highlights = highlights,
          searchMatch = searchMatch,
          readium = readium,
          pace = pace,
          fonts = fonts,
          fontImportFailed = fontImportFailed,
          themesFileFailed = themesFileFailed,
          audiobook = audiobook != null,
        )
    }
  }

  internal fun onReadiumBookmarkClick() {
    val book = readium ?: return
    val page = book.locator ?: return
    val onPage = book.bookmarks.filter { book.isOnPage(it, page) }
    if (onPage.isEmpty()) {
      val bookmark = page.asStored()
      book.bookmarks = (book.bookmarks + bookmark).sortedBy { it.locations.totalProgression ?: 0.0 }
      updateEbook { it.copy(readiumBookmarks = it.readiumBookmarks + bookmark.toJsonString()) }
    } else {
      deleteReadiumBookmarks(book, onPage)
    }
  }

  internal fun onReadiumJump() {
    turnedPage = true
    stopReadingAloud()
  }

  /** A page turned or the text scrolled by hand. */
  internal fun onUserMove() {
    turnedPage = true
  }

  internal fun onReadiumHighlightAdd(
    locator: Locator,
    color: HighlightColor,
  ): LocatedHighlight? {
    val book = readium ?: return null
    val highlight = LocatedHighlight(locator.asStored(), color, note = null)
    book.highlights =
      (book.highlights + highlight).sortedBy { it.locator.locations.totalProgression ?: 0.0 }
    updateEbook { it.copy(readiumHighlights = it.readiumHighlights + highlight.stored()) }
    return highlight
  }

  internal fun onReadiumHighlightChange(
    old: LocatedHighlight,
    color: HighlightColor,
    note: String?,
  ) {
    val book = readium ?: return
    book.highlights =
      book.highlights.map { if (it.id == old.id) it.copy(color = color, note = note) else it }
    updateEbook { ebook ->
      ebook.copy(
        readiumHighlights =
          ebook.readiumHighlights.map {
            if (it.located()?.id == old.id) it.copy(color = color, note = note) else it
          },
      )
    }
  }

  internal fun onReadiumHighlightDelete(highlight: LocatedHighlight) {
    val book = readium ?: return
    book.highlights = book.highlights.filter { it.id != highlight.id }
    updateEbook { ebook ->
      ebook.copy(
        readiumHighlights = ebook.readiumHighlights.filter { it.located()?.id != highlight.id },
      )
    }
  }

  internal suspend fun searchReadium(query: String): List<Locator> {
    val book = readium ?: return emptyList()
    return withContext(dispatcherProvider.io) {
      val iterator = book.publication.search(query) ?: return@withContext emptyList()
      val results = mutableListOf<Locator>()
      try {
        while (results.size < 500) {
          val page = iterator.next().getOrNull() ?: break
          results += page.locators
        }
      } finally {
        iterator.close()
      }
      results
    }
  }

  internal fun onReadiumSearchResultClick(locator: Locator) {
    val book = readium ?: return
    turnedPage = true
    stopReadingAloud()
    searchMatchJob?.cancel()
    book.searchMatch = locator
    searchMatchJob = scope.launch {
      delay(3.seconds)
      book.searchMatch = null
    }
  }

  internal fun onReadiumBookmarkDelete(bookmark: Locator) {
    val book = readium ?: return
    deleteReadiumBookmarks(book, listOf(bookmark))
  }

  private fun deleteReadiumBookmarks(
    book: ReadiumBook,
    deleted: List<Locator>,
  ) {
    book.bookmarks = book.bookmarks - deleted.toSet()
    updateEbook { ebook ->
      ebook.copy(readiumBookmarks = ebook.readiumBookmarks.filter { it.toLocator() !in deleted })
    }
  }

  internal fun onLocatorChange(locator: Locator) {
    val book = readium ?: return
    if (book.locator == locator) return
    val previous = book.locator
    // guard: only opening the book must not win over the real place on another device
    val moved =
      previous?.isSamePlaceAs(locator) != true && !(settling && isPageOf(previous, locator))
    if (previous?.isSamePlaceAs(locator) != true) settling = false
    book.locator = locator
    val json = locator.toJsonString()
    val progress = locator.locations.totalProgression?.toFloat()
    locator.locations.totalProgression?.let { measurePace(it) }
    progress?.let { read(it) }
    val shownSince = if (moved) nextMoveTime() else placeModified
    updateEbook { ebook ->
      // guard: a place just synced isn't on screen yet, and must not be replaced by the old one
      if (ebook.positionModified > shownSince) return@updateEbook ebook
      ebook.copy(
        readiumLocator = json,
        progress = progress ?: ebook.progress,
        positionModified = shownSince,
      )
    }
  }

  internal fun onPageTurned(
    page: Page,
    pageProgress: Float,
  ) {
    turnedPage = true
    stopReadingAloud()
    val newPosition = EbookPosition(page.section, page.start)
    measurePace(progress(newPosition).toDouble())
    moveTo(newPosition, pageProgress)
  }

  /**
   * The scrolled book shows [newPosition] at the top. Reading aloud moves the text itself, so it
   * keeps its place.
   */
  internal fun onScrolled(newPosition: EbookPosition) {
    if (readAloudJob != null) return
    // scrolling moves a few lines at a time, the pace is measured over longer stretches
    if (SystemClock.elapsedRealtime() - lastProgressAt >= SCROLL_PACE_STEP.inWholeMilliseconds) {
      measurePace(progress(newPosition).toDouble())
    }
    moveTo(newPosition)
  }

  /** Learns how fast the reader reads from the turns forward, leaving out jumps and breaks. */
  private fun measurePace(progress: Double) {
    val content = content as? ReaderContent.Epub ?: return
    val now = SystemClock.elapsedRealtime()
    val previous = lastProgress
    val millis = now - lastProgressAt
    lastProgress = progress
    lastProgressAt = now
    if (previous == null || readAloudJob != null) return
    val characters = (progress - previous) * content.totalLength
    if (
      characters <= 0 ||
        characters > MAX_CHARACTERS_PER_TURN ||
        millis < 1_000 ||
        millis > IDLE.inWholeMilliseconds
    )
      return
    scope.launch { paceStore.updateData { it.plus(characters, millis) } }
  }

  internal fun onChapterClick(section: Int) {
    turnedPage = true
    stopReadingAloud()
    moveTo(EbookPosition(section, 0))
  }

  internal fun onBookmarkClick(visiblePages: List<Page>) {
    val page = visiblePages.firstOrNull() ?: return
    val onPage = bookmarks.filter { bookmark -> visiblePages.any { it.contains(bookmark) } }
    changeBookmarks { all ->
      if (onPage.isEmpty()) {
        (all + EbookPosition(page.section, page.start)).sortedWith(positionOrder)
      } else {
        all - onPage.toSet()
      }
    }
  }

  internal fun onBookmarkDelete(bookmark: EbookPosition) {
    changeBookmarks { it - bookmark }
  }

  internal fun onMarkClick(position: EbookPosition) {
    turnedPage = true
    stopReadingAloud()
    moveTo(position)
  }

  internal fun onHighlightAdd(
    range: BookRange,
    color: HighlightColor,
  ): Highlight {
    val highlight =
      Highlight(section = range.section, start = range.start, end = range.end, color = color)
    changeHighlights { all ->
      (all + highlight).sortedWith(compareBy<Highlight>({ it.section }, { it.start }))
    }
    return highlight
  }

  internal fun onHighlightChange(
    old: Highlight,
    new: Highlight,
  ) {
    changeHighlights { all -> all.map { if (it == old) new else it } }
  }

  internal fun onHighlightDelete(highlight: Highlight) {
    changeHighlights { it - highlight }
  }

  internal suspend fun search(query: String): List<SearchResult> {
    val content = content ?: return emptyList()
    return searchBook(content, query)
  }

  internal fun onSearchResultClick(result: SearchResult) {
    turnedPage = true
    stopReadingAloud()
    moveTo(EbookPosition(result.match.section, result.match.start))
    searchMatchJob?.cancel()
    searchMatch = result.match
    searchMatchJob = scope.launch {
      delay(3.seconds)
      searchMatch = null
    }
  }

  // guard: only the change is written, or marks synced at the same time would be lost
  private fun changeBookmarks(change: (List<EbookPosition>) -> List<EbookPosition>) {
    bookmarks = change(bookmarks)
    updateEbook { it.copy(bookmarks = change(it.bookmarks)) }
  }

  private fun changeHighlights(change: (List<Highlight>) -> List<Highlight>) {
    highlights = change(highlights)
    updateEbook { it.copy(highlights = change(it.highlights)) }
  }

  internal fun onSettingsChange(settings: ReaderSettings) {
    this.settings = settings
    scope.launch { settingsStore.updateData { settings } }
  }

  internal fun onFontImport(uri: Uri) {
    scope.launch {
      val name = withContext(dispatcherProvider.io) { importFont(application, uri) }
      fontImportFailed = name == null
      if (name != null) {
        fonts = withContext(dispatcherProvider.io) { importedFonts(application) }
        onSettingsChange(settings.copy(customFont = name))
      }
    }
  }

  internal fun onThemesExport(uri: Uri) {
    val themes = settings.savedThemes
    scope.launch {
      themesFileFailed =
        !withContext(dispatcherProvider.io) { exportThemes(application, uri, themes) }
    }
  }

  internal fun onThemesImport(uri: Uri) {
    scope.launch {
      val imported = withContext(dispatcherProvider.io) { importThemes(application, uri) }
      themesFileFailed = imported.isEmpty()
      if (imported.isNotEmpty())
        onSettingsChange(settings.copy(savedThemes = settings.savedThemes + imported))
    }
  }

  fun onCloseClick() {
    navigator.goBack()
  }

  internal fun onVoiceSelect(natural: Boolean) {
    naturalVoice = natural
    scope.launch { naturalVoiceStore.updateData { natural } }
    if (natural && naturalReady) neuralVoice.prepare()
    if (natural && !naturalReady && downloadProgress == null) {
      downloadFailed = false
      downloadProgress = 0F
      scope.launch {
        val ready = neuralVoice.download { progress -> downloadProgress = progress }
        downloadProgress = null
        naturalReady = ready
        downloadFailed = !ready
        if (ready && naturalVoice) neuralVoice.prepare()
      }
    }
  }

  internal fun onSpeechRateChange(rate: Float) {
    speechRate = rate
    scope.launch { speechRateStore.updateData { rate } }
  }

  internal fun onSpeakerSelect(speaker: NaturalSpeaker) {
    speakerId = speaker.id
    scope.launch { naturalSpeakerStore.updateData { speaker.id } }
  }

  internal fun onSleepTimerSelect(timer: ReadAloudTimer?) {
    sleepTimer = timer
  }

  internal fun stopReadingAloudClick() {
    stopReadingAloud()
  }

  internal fun onStartReadingClick() {
    if (readAloudJob != null) return
    val content = content
    val book = readium?.takeIf { settings.newBookEngine }
    if (book == null && content == null) return
    turnedPage = true
    val speaker = readAloud ?: ReadAloud(application).also { readAloud = it }
    useNaturalVoice = naturalVoice && naturalReady
    shakeToResumeJob?.cancel()
    readAloudVolume = 1F
    val timer = sleepTimer
    if (timer is ReadAloudTimer.Minutes) {
      sleepJob = scope.launch { sleepAfter(timer) }
    }
    val ebook = opened
    readAloudSession.update(
      ReadAloudNow(
        book = uri,
        title = content?.title ?: textPending?.title ?: ebook?.title.orEmpty(),
        author = ebook?.shownAuthor,
        cover = ebook?.shownCover?.let(::coverUri),
        playing = true,
        chapter = editionPlace().chapter,
      ),
    )
    readAloudJob = scope.launch {
      try {
        if (book != null) {
          readAloudFrom(book, speaker)
        } else if (content != null) {
          readAloudFrom(content, speaker)
        }
      } finally {
        if (readAloudJob == coroutineContext[Job]) {
          readAloudJob = null
          readingRange = null
          book?.readingAloud = null
          sleepJob?.cancel()
          readAloudSession.paused(uri)
        }
      }
    }
  }

  /**
   * Like the audiobook sleep timer, the voice fades out before it stops. A shake while it fades
   * starts the timer again, and a shake soon after it stopped reads on.
   */
  private suspend fun sleepAfter(timer: ReadAloudTimer.Minutes) {
    val duration = timer.minutes.minutes
    val fadeOut = sleepTimerEnding.fadeOut().coerceIn(Duration.ZERO, duration)
    while (true) {
      readAloudVolume = 1F
      delay(duration - fadeOut)
      val shaken = coroutineScope {
        val shake = async { sleepTimerEnding.awaitShake() }
        val fading = launch {
          val start = TimeSource.Monotonic.markNow()
          while (start.elapsedNow() < fadeOut) {
            readAloudVolume = fadeVolume(left = fadeOut - start.elapsedNow(), fadeOut = fadeOut)
            delay(200)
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
    sleepTimer = null
    shakeToResumeJob = scope.launch {
      withTimeoutOrNull(SHAKE_TO_RESUME) {
        sleepTimerEnding.awaitShake()
        sleepTimer = timer
        onStartReadingClick()
      }
    }
    stopReadingAloud()
  }

  private fun sleepsBefore(
    chapter: Any,
    firstChapter: Any?,
  ): Boolean {
    if (sleepTimer != ReadAloudTimer.EndOfChapter || chapter == firstChapter) return false
    sleepTimer = null
    return true
  }

  /**
   * Speaks [text] with the natural voice, or the phone's when that fails, and returns false when
   * the phone can't speak.
   */
  private suspend fun speak(
    text: String,
    next: String?,
    speaker: ReadAloud,
  ): Boolean {
    val naturalSpeaker = selectedSpeaker
    if (
      useNaturalVoice &&
        (naturalSpeaker == null ||
          !neuralVoice.speak(text, next, speechRate, naturalSpeaker) { readAloudVolume })
    ) {
      useNaturalVoice = false
      messageChannel.trySend(ReaderMessage.NaturalVoiceUnavailable)
    }
    if (!useNaturalVoice && !speaker.speak(text, speechRate, readAloudVolume)) {
      messageChannel.trySend(ReaderMessage.ReadAloudUnavailable)
      return false
    }
    return true
  }

  /** Sentences for the natural voice, so it starts speaking soon, longer chunks for the phone's. */
  private fun nextPassage(
    text: String,
    from: Int,
  ): IntRange? =
    // the phone's voice takes a new volume with each passage, so short ones fade out smoothly
    if (useNaturalVoice || readAloudVolume < 1F) nextSentence(text, from) else nextChunk(text, from)

  private suspend fun readAloudFrom(
    book: ReadiumBook,
    speaker: ReadAloud,
  ) {
    val passages = flow {
      val iterator = book.publication.content(book.locator)?.iterator() ?: return@flow
      while (iterator.hasNext()) {
        val element = iterator.next() as? Content.TextElement ?: continue
        val text = element.text
        var offset = 0
        while (true) {
          val chunk = nextPassage(text, offset) ?: break
          val spoken = text.substring(chunk)
          // the text around it finds the part of the paragraph to highlight
          val locator =
            element.locator.copy(
              text =
                Locator.Text(
                  before =
                    text.substring((chunk.first - 40).coerceAtLeast(0), chunk.first).ifEmpty {
                      null
                    },
                  highlight = spoken,
                  after =
                    text
                      .substring(chunk.last + 1, (chunk.last + 41).coerceAtMost(text.length))
                      .ifEmpty { null },
                ),
            )
          emit(Passage(spoken, locator))
          offset = chunk.last + 1
        }
      }
    }
    var firstChapter: Any? = null
    val hadText =
      speakInTurn(passages) { passage, next ->
        val chapter = passage.place.href
        if (firstChapter == null) firstChapter = chapter
        if (sleepsBefore(chapter, firstChapter)) return@speakInTurn false
        book.readingAloud = passage.place
        readAloudSession.chapter(uri, book.chapterTitle(passage.place))
        speak(passage.text, next, speaker)
      }
    if (!hadText) {
      messageChannel.trySend(ReaderMessage.NothingToReadAloud)
    }
  }

  private suspend fun readAloudFrom(
    content: ReaderContent,
    speaker: ReadAloud,
  ) {
    val passages = flow {
      var section = position.section
      var offset = position.offset
      while (section < content.sectionCount) {
        val text =
          when (content) {
            is ReaderContent.Epub -> content.chapters[section]
            is ReaderContent.Pdf -> content.pdf.text(section)
          }
        while (true) {
          val chunk = nextPassage(text, offset) ?: break
          emit(Passage(text.substring(chunk), EbookPosition(section, chunk.first) to chunk))
          offset = chunk.last + 1
        }
        section++
        offset = 0
      }
    }
    val firstChapter = position.section
    val hadText =
      speakInTurn(passages) { passage, next ->
        val (place, range) = passage.place
        if (sleepsBefore(place.section, firstChapter)) return@speakInTurn false
        moveTo(place)
        readingRange = range
        readAloudSession.chapter(
          uri,
          (content as? ReaderContent.Epub)?.chapterTitles?.getOrNull(place.section),
        )
        speak(passage.text, next, speaker)
      }
    if (!hadText) {
      messageChannel.trySend(ReaderMessage.NothingToReadAloud)
    }
  }

  private fun stopReadingAloud() {
    readAloudJob?.cancel()
    readAloudJob = null
    readingRange = null
    readium?.readingAloud = null
    sleepJob?.cancel()
    readAloudSession.paused(uri)
  }

  private fun moveTo(
    newPosition: EbookPosition,
    progress: Float = progress(newPosition),
  ) {
    if (newPosition == position) return
    position = newPosition
    read(progress)
    val now = nextMoveTime()
    updateEbook { it.copy(position = newPosition, progress = progress, positionModified = now) }
  }

  private fun progress(position: EbookPosition): Float {
    val progress =
      when (val content = content) {
        null -> 0F
        is ReaderContent.Epub -> {
          val read = content.chapters.take(position.section).sumOf { it.length } + position.offset
          read.toFloat() / content.totalLength.coerceAtLeast(1)
        }
        is ReaderContent.Pdf ->
          position.section.toFloat() / (content.sectionCount - 1).coerceAtLeast(1)
      }
    return progress.coerceIn(0F, 1F)
  }

  internal fun onResume() {
    resumed = true
    readProgress?.let { readingTime.opened(bookId, it) }
  }

  internal fun onPause() {
    resumed = false
    readingTime.paused()
  }

  private fun read(progress: Float) {
    readProgress = progress
    if (resumed) readingTime.moved(bookId, progress)
  }

  /**
   * Called when the reader leaves for good, not when the window changes size, e.g. when unfolding.
   */
  fun close() {
    syncJobs.forEach { it.cancel() }
    readingTime.paused()
    shakeToResumeJob?.cancel()
    stopReadingAloud()
    readAloudSession.clear(uri)
    readAloud?.shutdown()
    if (naturalReady) neuralVoice.release()
    val content = content
    val publication = readium?.publication
    scope.launch {
      if (content is ReaderContent.Pdf) content.pdf.close()
      publication?.close()
      komgaSync.flush()
    }
  }

  @AssistedFactory
  interface Factory {
    fun create(
      uri: Uri,
      start: EditionPlace?,
    ): ReaderViewModel
  }
}

// a spread of two pages of small text, more is a jump
private const val MAX_CHARACTERS_PER_TURN = 6_000

// a longer time on a page is a break
private val IDLE = 2.minutes

private val SCROLL_PACE_STEP = 10.seconds

private fun coverUri(cover: String): Uri =
  if (cover.startsWith("/")) File(cover).toUri() else cover.toUri()

private val positionOrder = compareBy<EbookPosition>({ it.section }, { it.offset })
