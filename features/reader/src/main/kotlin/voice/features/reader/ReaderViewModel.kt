@file:OptIn(ExperimentalReadiumApi::class)

package voice.features.reader

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.services.locateProgression
import org.readium.r2.shared.publication.services.search.search
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.core.data.BookId
import voice.core.data.Ebook
import voice.core.data.EbookFormat
import voice.core.data.EbookPosition
import voice.core.data.EditionPlace
import voice.core.data.HighlightColor
import voice.core.data.ReaderSettings
import voice.core.data.ReadingMode
import voice.core.data.ReadingPace
import voice.core.data.audiobookOf
import voice.core.data.positionAt
import voice.core.data.repo.BookRepository
import voice.core.data.store.EbooksStore
import voice.core.ebook.PdfOpenException
import voice.core.ebook.PdfProblem
import voice.core.ebook.openPdf
import voice.core.logging.api.Logger
import voice.core.opds.komga.KomgaSync
import voice.core.opds.komga.RemotePlace
import voice.core.opds.komga.isSamePlaceAs
import voice.core.playback.EbookPlaybackState
import voice.core.playback.PlayerController
import voice.core.playback.SeekTimeStore
import voice.navigation.Destination
import voice.navigation.Navigator

internal sealed interface ReaderContent {
  val title: String

  class Epub(
    override val title: String,
    /** How long the text is, 0 until it's read. */
    val characters: Int,
  ) : ReaderContent

  class Pdf(
    override val title: String,
    val pdf: PdfFile,
  ) : ReaderContent
}

internal sealed interface ReaderState {
  data object Loading : ReaderState

  data class Failed(val failure: ReaderFailure) : ReaderState

  /** A PDF that needs a password, [wrongPassword] after the one typed in didn't open it. */
  data class Locked(val wrongPassword: Boolean) : ReaderState

  data class Loaded(
    val content: ReaderContent,
    /** The place in a PDF. */
    val position: EbookPosition,
    val readingAloud: Boolean,
    val readAloudOpen: Boolean = false,
    val settings: ReaderSettings,
    val voice: VoiceState,
    /** The bookmarks of a PDF. */
    val bookmarks: List<EbookPosition> = emptyList(),
    /** The book itself, unless it's a PDF. */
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
  val choice: VoiceChoice,
  val speechRate: Float,
  val sleepTimer: ReadAloudTimer? = null,
)

internal sealed interface ReadAloudTimer {
  data class Minutes(val minutes: Int) : ReadAloudTimer

  data object EndOfChapter : ReadAloudTimer
}

internal enum class ReaderMessage {
  ReadAloudUnavailable,
  NothingToReadAloud,
  MovedToRemotePlace,
  MovedToSyncedPlace,
}

/** Bookmarks or highlights that were just deleted. [restore] brings them back. */
internal class DeletedMarks(
  val highlights: Boolean,
  val restore: () -> Unit,
)

@AssistedInject
class ReaderViewModel(
  private val store: EbooksStore,
  private val settingsStore: ReaderSettingsStore,
  private val speechRateStore: ReaderSpeechRateStore,
  private val paceStore: ReadingPaceStore,
  private val application: Application,
  private val navigator: Navigator,
  private val dispatcherProvider: DispatcherProvider,
  private val komgaSync: KomgaSync,
  private val readingTime: ReadingTimeRecorder,
  private val readiumBooks: ReadiumBooks,
  private val readAloud: ReadAloudPlayback,
  private val readAloudVoice: ReadAloudVoice,
  private val bookRepository: BookRepository,
  private val playerController: PlayerController,
  private val seekTimeStore: SeekTimeStore,
  @Assisted private val uri: Uri,
  @Assisted private val start: EditionPlace?,
) {

  private val bookId = BookId(uri)

  // the reading time counts while the reader shows a book
  private var resumed = false
  private var readProgress: Float? = null

  private val scope = MainScope(dispatcherProvider)
  private var content by mutableStateOf<ReaderContent?>(null)

  private var failure by mutableStateOf<ReaderFailure?>(null)
  private var locked by mutableStateOf<ReaderState.Locked?>(null)

  private var position by mutableStateOf(EbookPosition())
  private var readAloudState by mutableStateOf<EbookPlaybackState?>(null)
  private val readingAloud: Boolean
    get() = readAloudState?.playing == true

  private var passage by mutableStateOf<ReadAloudPassage?>(null)
  private var passageShownAt: Long? = null
  private var sleepTimer by mutableStateOf<ReadAloudTimer?>(null)
  private var settings by mutableStateOf(ReaderSettings())
  private var fonts by mutableStateOf(emptyList<String>())
  private var fontImportFailed by mutableStateOf(false)
  private var themesFileFailed by mutableStateOf(false)
  private var audiobook by mutableStateOf<BookId?>(null)
  private var voiceChoice by mutableStateOf(VoiceChoice())
  private var speechRate by mutableFloatStateOf(1F)
  private var bookmarks by mutableStateOf(emptyList<EbookPosition>())
  private var searchMatchJob: Job? = null
  private var readium by mutableStateOf<ReadiumBook?>(null)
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

  private val messageChannel = Channel<ReaderMessage>(Channel.CONFLATED)
  internal val messages: Flow<ReaderMessage> = messageChannel.receiveAsFlow()

  // guard: buffered, so that no undo gets lost while the message of an earlier one still shows
  private val deletions = Channel<DeletedMarks>(Channel.UNLIMITED)
  internal val deletedMarks: Flow<DeletedMarks> = deletions.receiveAsFlow()

  private var undoMove by mutableStateOf<(() -> Unit)?>(null)

  /** Whether the reader can go back to the place they left when a sync moved them. */
  internal val canUndoMove: Boolean
    get() = undoMove != null

  private val readiumJumpChannel = Channel<Locator>(Channel.CONFLATED)
  internal val readiumJumps: Flow<Locator> = readiumJumpChannel.receiveAsFlow()

  private val readAloudJob = scope.launch {
    launch {
      readAloud.state.collect { state -> readAloudState = state?.takeIf { it.book == uri } }
    }
    launch { readAloud.passage.collect { passage -> show(passage?.takeIf { it.book == uri }) } }
    launch { readAloud.sleepTimer.collect { sleepTimer = it } }
    launch { readAloudVoice.choice.collect { voiceChoice = it } }
    launch { readAloud.messages.collect { messageChannel.trySend(it) } }
  }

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
    scope.launch { readAloudVoice.refresh() }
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
    val opened: ReadiumBooks.Opened?
    val loaded: ReaderContent
    try {
      if (stored.format == EbookFormat.Pdf) {
        opened = null
        loaded =
          ReaderContent.Pdf(
            title = stored.title,
            pdf =
              withContext(dispatcherProvider.io) { PdfFile(openPdf(application, uri, password)) },
          )
      } else {
        opened = withContext(dispatcherProvider.io) { readiumBooks.open(stored, start) }
        loaded =
          ReaderContent.Epub(
            title = stored.customName ?: opened.book.publication.metadata.title ?: stored.name,
            characters = 0,
          )
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      newerPlace.cancel()
      if (
        e is PdfOpenException &&
          (e.problem == PdfProblem.Password || e.problem == PdfProblem.WrongPassword)
      ) {
        // a kept password that stopped working isn't one the reader just got wrong
        locked = ReaderState.Locked(wrongPassword = typed)
      } else {
        Logger.w(e, "Could not open a ${stored.format}")
        failure = readerFailure(e)
      }
      return
    }
    val book = opened?.book
    placeModified = stored.positionModified
    if (book == null) {
      position = stored.position
      bookmarks = stored.bookmarks
    }
    readProgress = stored.progress
    if (resumed) readingTime.opened(bookId, stored.progress)
    readium = book
    show(passage)
    content = loaded
    if (start != null) book?.locator?.let { saveLocator(it, nextMoveTime()) }
    if (start != null && loaded is ReaderContent.Pdf) moveTo(positionAt(loaded, start.fraction))
    Logger.d("Showing the ${stored.format} after ${SystemClock.elapsedRealtime() - started} ms")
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
    if (opened != null) {
      val book = opened.book
      scope.launch {
        book.printPages = withContext(dispatcherProvider.io) { book.publication.printPages() }
      }
      scope.launch {
        try {
          val text = withContext(dispatcherProvider.io) { readiumBooks.text(uri, opened.epubUri) }
          content = ReaderContent.Epub(loaded.title, text.chapters.sumOf { it.length })
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Logger.w(e, "Could not read the text of an EPUB")
        }
      }
    }
  }

  private fun positionAt(
    content: ReaderContent.Pdf,
    fraction: Float,
  ): EbookPosition =
    EbookPosition((fraction * (content.pdf.pageCount - 1)).roundToInt().coerceAtLeast(0), 0)

  /** Where the reader is, for the audiobook to find: the chapter and the place in it. */
  private fun editionPlace(): EditionPlace {
    val fraction = readProgress ?: 0F
    val book = readium ?: return EditionPlace(fraction)
    val locator = book.locator ?: return EditionPlace(fraction)
    return EditionPlace(
      fraction = fraction,
      chapter = book.chapterTitle(locator),
      inChapter = locator.locations.progression?.toFloat() ?: 0F,
    )
  }

  internal fun onListenClick() {
    val id = audiobook ?: return
    val place = editionPlace()
    readAloud.stop()
    scope.launch {
      val book = bookRepository.get(id) ?: return@launch
      val (chapter, time) = book.positionAt(place)
      playerController.setPosition(id, time, chapter)
      playerController.playBook(id)
      navigator.goTo(Destination.Playback(id))
    }
  }

  private suspend fun takeRemotePlace(
    stored: Ebook,
    place: RemotePlace,
  ) {
    // opened at the place of the audiobook, which is newer than the server's
    val moved = turnedPage || start != null || readAloudState != null
    val action = remotePlaceAction(place, stored.progress, moved)
    Logger.d("A newer place from Komga: $action")
    when (action) {
      RemotePlaceAction.Ignore -> Unit
      RemotePlaceAction.Note,
      RemotePlaceAction.KeepForNextTime -> {
        val _ = takePlace(stored, place)
      }
      RemotePlaceAction.Jump -> {
        val ebook = takePlace(stored, place)
        readProgress = ebook.progress
        undoMove = wayBack()
        if (content is ReaderContent.Pdf) position = ebook.position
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
            old.readiumBookmarks == new.readiumBookmarks &&
            old.readiumHighlights == new.readiumHighlights
        }
        .collect {
          if (readium == null) bookmarks = it.bookmarks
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
    if (readingAloud) return
    if (ebook.positionModified <= readAloud.savedAt(uri)) return
    val book = readium
    if (book != null) {
      val locator =
        ebook.readiumLocator
          // compat: a device that didn't convert the place yet sends it with a locator left behind
          ?.takeUnless { ebook.hasOldPlace }
          ?.toLocator() ?: book.publication.locateProgression(ebook.progress.toDouble()) ?: return
      if (book.locator?.isSamePlaceAs(locator) == true) return
      undoMove = wayBack()
      jumpTo(book, locator)
    } else {
      if (position == ebook.position) return
      undoMove = wayBack()
      position = ebook.position
    }
    readProgress = ebook.progress
    messageChannel.trySend(ReaderMessage.MovedToSyncedPlace)
  }

  /** Goes back to the place shown now, as a move of the reader, so it wins on the other devices. */
  private fun wayBack(): (() -> Unit)? {
    val book = readium
    if (book == null) {
      val place = position
      return { moveTo(place) }
    }
    val place = book.locator ?: return null
    return {
      jumpTo(book, place)
      place.locations.totalProgression?.let { read(it.toFloat()) }
      saveLocator(place, nextMoveTime())
    }
  }

  internal fun onUndoMoveClick() {
    val goBack = undoMove ?: return
    undoMove = null
    turnedPage = true
    stopReadingAloud()
    goBack()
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
  ): Ebook {
    val moved = !place.isSamePlaceAs(ebook.progress)
    val pdf = content as? ReaderContent.Pdf
    val newPosition =
      if (moved && pdf != null) place.pdfPosition(pdf.pdf.pageCount) else ebook.position
    val progress = if (moved) place.totalProgression.toFloat() else ebook.progress
    fun Ebook.withPlace() =
      copy(
        position = newPosition,
        progress = progress,
        // the reader finds the place from the progress
        readiumLocator = if (moved) null else readiumLocator,
        positionModified = place.modified,
        opdsSource = opdsSource?.copy(syncedPosition = place.modified),
      )
    placeModified = maxOf(placeModified, place.modified)
    store.updateData { ebooks -> ebooks.map { if (it.uri == uri) it.withPlace() else it } }
    return ebook.withPlace()
  }

  internal fun state(): ReaderState {
    val content = content
    val failure = failure
    val locked = locked
    return when {
      failure != null -> ReaderState.Failed(failure)
      locked != null -> locked
      content == null -> ReaderState.Loading
      else ->
        ReaderState.Loaded(
          content = content,
          position = position,
          readingAloud = readingAloud,
          readAloudOpen = readAloudState != null,
          settings = settings,
          voice =
            VoiceState(
              choice = voiceChoice,
              speechRate = speechRate,
              sleepTimer = sleepTimer,
            ),
          bookmarks = bookmarks,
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
    deleteMarks(
      find = { ebook -> ebook.readiumHighlights.filter { it.located()?.id == highlight.id } },
      highlights = true,
    ) { ebook, deleted, back ->
      val others = ebook.readiumHighlights.filter { it.located()?.id != highlight.id }
      ebook.copy(readiumHighlights = if (back) others + deleted else others)
    }
  }

  /**
   * Takes the marks that [find] returns from the stored book and offers to undo it. [change] takes
   * them away or puts them back, as they were stored.
   */
  private fun <T> deleteMarks(
    find: (Ebook) -> List<T>,
    highlights: Boolean = false,
    change: (Ebook, deleted: List<T>, back: Boolean) -> Ebook,
  ) {
    scope.launch {
      var deleted = emptyList<T>()
      store.updateData { ebooks ->
        ebooks.map { ebook ->
          if (ebook.uri == uri) {
            deleted = find(ebook)
            change(ebook, deleted, false)
          } else {
            ebook
          }
        }
      }
      if (deleted.isEmpty()) return@launch
      deletions.send(
        DeletedMarks(highlights) { updateEbook { change(it, deleted, true) } },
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
    book.bookmarks -= bookmark
    deleteMarks(
      find = { ebook -> ebook.readiumBookmarks.filter { it.toLocator() == bookmark } },
    ) { ebook, deleted, back ->
      val others = ebook.readiumBookmarks.filter { it.toLocator() != bookmark }
      ebook.copy(readiumBookmarks = if (back) others + deleted else others)
    }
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
    val progress = locator.locations.totalProgression
    // scrolling moves a few lines at a time, the pace is measured over longer stretches
    val measured =
      settings.readingMode != ReadingMode.Scroll ||
        SystemClock.elapsedRealtime() - lastProgressAt >= SCROLL_PACE_STEP.inWholeMilliseconds
    progress?.let {
      if (measured) measurePace(it)
      read(it.toFloat())
    }
    if (readAloudTurnsPages) return
    if (moved) show(null)
    saveLocator(locator, reachedAt = if (moved) nextMoveTime() else placeModified)
  }

  private fun saveLocator(
    locator: Locator,
    reachedAt: Long,
  ) {
    val json = locator.toJsonString()
    updateEbook { ebook ->
      // guard: a place just synced isn't on screen yet, and must not be replaced by the old one
      if (ebook.positionModified > reachedAt) return@updateEbook ebook
      ebook.copy(
        readiumLocator = json,
        progress = locator.locations.totalProgression?.toFloat() ?: ebook.progress,
        positionModified = reachedAt,
      )
    }
  }

  /** A page of a PDF was turned to. */
  internal fun onPageTurned(
    page: Int,
    pageProgress: Float,
  ) {
    turnedPage = true
    stopReadingAloud()
    moveTo(EbookPosition(page), pageProgress)
  }

  /**
   * The scrolled PDF shows [page] in the middle. Reading aloud moves the pages itself, so it keeps
   * its place.
   */
  internal fun onScrolled(page: Int) {
    if (readAloudTurnsPages || page == position.section) return
    show(null)
    moveTo(EbookPosition(page))
  }

  /** Learns how fast the reader reads from the turns forward, leaving out jumps and breaks. */
  private fun measurePace(progress: Double) {
    val content = content as? ReaderContent.Epub ?: return
    val now = SystemClock.elapsedRealtime()
    val previous = lastProgress
    val millis = now - lastProgressAt
    lastProgress = progress
    lastProgressAt = now
    if (previous == null || readAloudTurnsPages) return
    val characters = (progress - previous) * content.characters
    if (
      characters <= 0 ||
        characters > MAX_CHARACTERS_PER_TURN ||
        millis < 1_000 ||
        millis > IDLE.inWholeMilliseconds
    )
      return
    scope.launch { paceStore.updateData { it.plus(characters, millis) } }
  }

  /** Bookmarks the first of the [visiblePages] of a PDF, or takes their bookmarks away. */
  internal fun onBookmarkClick(visiblePages: List<Int>) {
    val page = visiblePages.firstOrNull() ?: return
    val onPage = bookmarks.filter { it.section in visiblePages }
    changeBookmarks { all ->
      if (onPage.isEmpty()) {
        (all + EbookPosition(page)).sortedWith(positionOrder)
      } else {
        all - onPage.toSet()
      }
    }
  }

  internal fun onBookmarkDelete(bookmark: EbookPosition) {
    bookmarks -= bookmark
    deleteMarks(
      find = { ebook -> ebook.bookmarks.filter { it == bookmark } },
    ) { ebook, deleted, back ->
      val others = ebook.bookmarks - bookmark
      ebook.copy(
        bookmarks = if (back) (others + deleted).sortedWith(positionOrder) else others,
      )
    }
  }

  internal fun onBookmarkOpen(position: EbookPosition) {
    turnedPage = true
    stopReadingAloud()
    moveTo(position)
  }

  internal suspend fun search(query: String): List<SearchResult> {
    val content = content as? ReaderContent.Pdf ?: return emptyList()
    return searchPdf(content.pdf.pageCount, query) { content.pdf.text(it) }
  }

  internal fun onSearchResultClick(result: SearchResult) {
    turnedPage = true
    stopReadingAloud()
    moveTo(EbookPosition(result.page, result.matchStart))
  }

  // guard: only the change is written, or marks synced at the same time would be lost
  private fun changeBookmarks(change: (List<EbookPosition>) -> List<EbookPosition>) {
    bookmarks = change(bookmarks)
    updateEbook { it.copy(bookmarks = change(it.bookmarks)) }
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

  internal fun onVoiceSelect(voice: NaturalVoice) {
    scope.launch { readAloudVoice.select(voice) }
  }

  internal fun onVoiceDownloadClick() {
    scope.launch {
      if (voiceChoice.status is VoiceStatus.Unavailable) {
        readAloudVoice.refresh()
      } else {
        val _ = readAloudVoice.download()
      }
    }
  }

  internal fun onSpeechRateChange(rate: Float) {
    speechRate = rate
    scope.launch { speechRateStore.updateData { rate } }
  }

  internal fun onSleepTimerSelect(timer: ReadAloudTimer?) {
    readAloud.setSleepTimer(timer)
  }

  internal fun onReadAloudPauseClick() {
    readAloud.pause()
  }

  internal fun onReadAloudCloseClick() {
    readAloud.stop()
  }

  internal fun onReadAloudSkip(forward: Boolean) {
    val by = seekTimeStore.value
    readAloud.skip(if (forward) by else -by)
  }

  internal fun onStartReadingClick() {
    turnedPage = true
    if (passage != null) {
      readAloud.play()
      return
    }
    scope.launch { readAloud.start(uri, from = readium?.topOfPage()) }
  }

  internal val readAloudTurnsPages: Boolean
    get() {
      val shownAt = passageShownAt
      return readingAloud ||
        (shownAt != null &&
          SystemClock.elapsedRealtime() - shownAt < PAGE_FOLLOWS_WITHIN.inWholeMilliseconds)
    }

  private fun show(passage: ReadAloudPassage?) {
    this.passage = passage
    passageShownAt = if (passage != null) SystemClock.elapsedRealtime() else null
    readium?.readingAloud = passage?.locator
    if (passage != null && passage.locator == null) {
      position = EbookPosition(passage.section, passage.range.first)
      if (content != null) read(progress(position))
    }
  }

  private fun stopReadingAloud() {
    if (readAloudState != null) readAloud.pause()
    show(null)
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

  /** The progress at a place in a PDF. */
  private fun progress(position: EbookPosition): Float {
    val content = content as? ReaderContent.Pdf ?: return 0F
    return fractionOf(position.section, content.pdf.pageCount).coerceIn(0F, 1F)
  }

  internal fun onResume() {
    resumed = true
    readAloud.shown = uri
    readProgress?.let { readingTime.opened(bookId, it) }
    // ux: back from the Play Store with a newer speech service, the voice is there without a tap
    if (voiceChoice.status is VoiceStatus.Unavailable) {
      scope.launch { readAloudVoice.refresh() }
    }
  }

  internal fun onPause() {
    resumed = false
    if (readAloud.shown == uri) readAloud.shown = null
    if (!readingAloud) readingTime.paused()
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
    readAloudJob.cancel()
    if (readAloud.state.value == null) readAloudVoice.release()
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

// platform: the pages of a book take a moment to load and to show the place they are sent to
private val PAGE_FOLLOWS_WITHIN = 3.seconds

private val positionOrder = compareBy<EbookPosition>({ it.section }, { it.offset })
