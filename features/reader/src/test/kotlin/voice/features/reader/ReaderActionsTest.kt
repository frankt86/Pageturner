package voice.features.reader

import android.net.Uri
import android.os.Looper
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import io.mockk.verifyOrder
import java.io.File
import java.io.IOException
import java.time.Duration
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock
import voice.core.common.DispatcherProvider
import voice.core.data.BookId
import voice.core.data.ChapterId
import voice.core.data.Ebook
import voice.core.data.EbookFormat
import voice.core.data.EbookPosition
import voice.core.data.EditionPlace
import voice.core.data.HighlightColor
import voice.core.ebook.PdfOpenException
import voice.core.ebook.PdfPages
import voice.core.ebook.PdfProblem
import voice.core.ebook.openPdf
import voice.core.opds.komga.RemotePlace
import voice.navigation.Destination

@RunWith(AndroidJUnit4::class)
class ReaderActionsTest {

  @get:Rule val folder = TemporaryFolder()

  private val scope = TestScope()
  private val dispatcher = StandardTestDispatcher(scope.testScheduler)
  private val dispatchers = DispatcherProvider(dispatcher, dispatcher, dispatcher, dispatcher)
  private val epub by lazy { ebook(folder.newFile("book.epub").also(::writeChaptersEpub)) }
  private val pdf by lazy { ebook(folder.newFile("book.pdf"), EbookFormat.Pdf) }
  private val spoken = mutableListOf<String>()
  private var speech: suspend () -> Boolean = { awaitCancellation() }

  @AfterTest
  fun tearDown() {
    unmockkAll()
  }

  private fun environment(vararg ebooks: Ebook) =
    ReaderEnvironment(ebooks.toList(), dispatchers).also { environment ->
      environment.speechPlayer.onPlay = { audio ->
        spoken += environment.speechMaker.textOf(audio)
        speech()
      }
    }

  // platform: Readium reads the book on threads of its own, so the test waits in real time
  private fun waitUntil(condition: () -> Boolean) {
    val end = System.nanoTime() + 20.seconds.inWholeNanoseconds
    while (true) {
      scope.runCurrent()
      shadowOf(Looper.getMainLooper()).idle()
      if (condition()) return
      check(System.nanoTime() < end) { "Waited too long" }
      Thread.sleep(5)
    }
  }

  private fun ReaderEnvironment.open(
    uri: Uri,
    start: EditionPlace? = null,
  ): ReaderViewModel {
    val viewModel = viewModel(uri, start)
    waitUntil { viewModel.state() != ReaderState.Loading }
    scope.runCurrent()
    return viewModel
  }

  private val ReaderViewModel.loaded: ReaderState.Loaded
    get() = state() as ReaderState.Loaded

  private val ReaderViewModel.book: ReadiumBook
    get() = loaded.readium!!

  private val ReaderViewModel.pageCount: Int
    get() = (loaded.content as ReaderContent.Pdf).pdf.pageCount

  private fun ReadiumBook.start(chapter: Int): Locator = positions[chapterStarts[chapter]]

  private fun openPdfWith(answer: (password: String?) -> PdfPages) {
    mockkStatic("voice.core.ebook.PdfPagesKt")
    every { openPdf(any(), any(), any()) } answers { answer(thirdArg()) }
  }

  private fun speakWith(answer: suspend () -> Boolean) {
    speech = answer
  }

  private fun remotePlace(
    totalProgression: Double,
    page: Int? = null,
  ) =
    RemotePlace(
      modified = 5_000,
      totalProgression = totalProgression,
      href = null,
      progression = null,
      page = page,
      completed = false,
    )

  @Test
  fun `the book left the library, the reader says it couldn't open it`() {
    val state = environment().open("file:///gone.epub".toUri()).state()

    assertEquals(expected = ReaderState.Failed(ReaderFailure.Unknown), actual = state)
  }

  @Test
  fun `the file of the book is gone, the reader says so`() {
    val gone = ebook(File(folder.root, "gone.epub"))

    val state = environment(gone).open(gone.uri).state()

    assertEquals(expected = ReaderState.Failed(ReaderFailure.Missing), actual = state)
  }

  @Test
  fun `open an ebook, its title and chapters, and the library knows when`() {
    val environment = environment(epub)

    val viewModel = environment.open(epub.uri)

    assertEquals(expected = "The Quiet Orbit", actual = viewModel.loaded.content.title)
    assertEquals(
      expected = listOf("Launch", "Return"),
      actual = viewModel.book.tableOfContents.map { it.second.title },
    )
    assertEquals(expected = 2, actual = viewModel.book.chapterStarts.size)
    assertTrue(environment.stored(epub.uri).lastOpened > 0)
  }

  @Test
  fun `turn a page, the place is saved and an ebook opened again starts there`() {
    val environment = environment(epub)
    val viewModel = environment.open(epub.uri)
    val place = viewModel.book.start(chapter = 1)

    viewModel.onLocatorChange(viewModel.book.start(chapter = 0))
    scope.runCurrent()
    viewModel.onLocatorChange(place)
    scope.runCurrent()

    val stored = environment.stored(epub.uri)
    assertEquals(
      expected = place.locations.totalProgression!!.toFloat(),
      actual = stored.progress,
    )
    assertTrue(stored.positionModified > 0)
    assertEquals(
      expected = place.toJsonString(),
      actual = environment.open(epub.uri).book.locator?.toJsonString(),
    )
  }

  @Test
  fun `the pages show at the saved place, that's no move`() {
    val environment = environment(epub)
    val viewModel = environment.open(epub.uri)
    val place = viewModel.book.start(chapter = 1)
    viewModel.book.locator = place

    viewModel.onLocatorChange(place.copy(title = "Return"))
    scope.runCurrent()

    assertEquals(expected = 0, actual = environment.stored(epub.uri).positionModified)
  }

  @Test
  fun `bookmark a page and tap again, the bookmark is saved and then gone`() {
    val environment = environment(epub)
    val viewModel = environment.open(epub.uri)
    viewModel.onLocatorChange(viewModel.book.start(chapter = 1))

    viewModel.onReadiumBookmarkClick()
    scope.runCurrent()
    assertEquals(
      expected = listOf(viewModel.book.start(chapter = 1).toJsonString()),
      actual = environment.stored(epub.uri).readiumBookmarks,
    )
    assertEquals(expected = 1, actual = environment.open(epub.uri).book.bookmarks.size)

    viewModel.onReadiumBookmarkClick()
    scope.runCurrent()
    assertEquals(expected = emptyList(), actual = environment.stored(epub.uri).readiumBookmarks)
  }

  @Test
  fun `highlights are in the order of the book, and a note and a deletion are saved`() {
    val environment = environment(epub)
    val viewModel = environment.open(epub.uri)
    val first = viewModel.book.start(chapter = 0)
    val second = viewModel.book.start(chapter = 1)

    val later = viewModel.onReadiumHighlightAdd(second, HighlightColor.Blue)!!
    val _ = viewModel.onReadiumHighlightAdd(first, HighlightColor.Yellow)
    assertEquals(
      expected = listOf(first.asStored(), second.asStored()),
      actual = viewModel.book.highlights.map { it.locator },
    )

    viewModel.onReadiumHighlightChange(later, HighlightColor.Pink, "Remember")
    scope.runCurrent()
    val changed = environment.stored(epub.uri).readiumHighlights.first()
    assertEquals(expected = HighlightColor.Pink, actual = changed.color)
    assertEquals(expected = "Remember", actual = changed.note)

    viewModel.onReadiumHighlightDelete(viewModel.book.highlights.first())
    scope.runCurrent()
    assertEquals(
      expected = listOf(changed),
      actual = environment.stored(epub.uri).readiumHighlights,
    )
  }

  @Test
  fun `delete a highlight and undo it, its color and note are back`() {
    val environment = environment(epub)
    val viewModel = environment.open(epub.uri)
    val first =
      viewModel.onReadiumHighlightAdd(viewModel.book.start(chapter = 0), HighlightColor.Blue)!!
    val _ = viewModel.onReadiumHighlightAdd(viewModel.book.start(chapter = 1), HighlightColor.Pink)
    viewModel.onReadiumHighlightChange(first, HighlightColor.Green, "Remember")
    scope.runCurrent()
    val before = environment.stored(epub.uri).readiumHighlights

    viewModel.onReadiumHighlightDelete(first)
    val deleted = scope.async { viewModel.deletedMarks.first() }
    scope.runCurrent()
    assertEquals(expected = 1, actual = environment.stored(epub.uri).readiumHighlights.size)

    val marks = runBlocking { deleted.await() }
    assertTrue(marks.highlights)
    marks.restore()
    scope.runCurrent()
    assertEquals(
      expected = before.toSet(),
      actual = environment.stored(epub.uri).readiumHighlights.toSet(),
    )
    assertEquals(
      expected = listOf("Remember", null),
      actual = viewModel.book.highlights.map { it.note },
    )
  }

  @Test
  fun `delete two bookmarks of an ebook and undo the first one, only that one is back`() {
    val environment = environment(epub)
    val viewModel = environment.open(epub.uri)
    for (chapter in 0..1) {
      viewModel.onLocatorChange(viewModel.book.start(chapter))
      viewModel.onReadiumBookmarkClick()
      scope.runCurrent()
    }
    val (first, second) = viewModel.book.bookmarks

    viewModel.onReadiumBookmarkDelete(first)
    viewModel.onReadiumBookmarkDelete(second)
    val deleted = scope.async { viewModel.deletedMarks.first() }
    scope.runCurrent()
    assertEquals(expected = emptyList(), actual = environment.stored(epub.uri).readiumBookmarks)

    runBlocking { deleted.await() }.restore()
    scope.runCurrent()
    assertEquals(
      expected = listOf(first.toJsonString()),
      actual = environment.stored(epub.uri).readiumBookmarks,
    )
    assertEquals(expected = listOf(first), actual = viewModel.book.bookmarks)
  }

  @Test
  fun `search finds the words, tap the result, it's marked for 3 seconds`() {
    val viewModel = environment(epub).open(epub.uri)

    val search = scope.async { viewModel.searchReadium("harbor") }
    waitUntil { search.isCompleted }
    val result = runBlocking { search.await() }.single()
    assertEquals(expected = "harbor", actual = result.text.highlight)

    viewModel.onReadiumSearchResultClick(result)
    scope.advanceTimeBy(2.seconds)
    assertEquals(expected = result, actual = viewModel.book.searchMatch)
    scope.advanceTimeBy(2.seconds)
    assertNull(viewModel.book.searchMatch)
  }

  @Test
  fun `come from the audiobook, the ebook opens in the same chapter`() {
    val viewModel =
      environment(epub).open(epub.uri, start = EditionPlace(fraction = 0.6F, chapter = "2. Return"))

    val book = viewModel.book
    assertEquals(expected = "Return", actual = book.chapterTitle(book.locator!!))
  }

  @Test
  fun `listen, the audiobook plays from the chapter of the ebook`() {
    val environment = environment(epub)
    environment.addAudiobook(audiobook("Launch", "Return"))
    val id = BookId("audiobook")
    val viewModel = environment.open(epub.uri)
    assertEquals(expected = true, actual = viewModel.loaded.audiobook)
    viewModel.onLocatorChange(viewModel.book.start(chapter = 1))

    viewModel.onListenClick()
    scope.runCurrent()

    verifyOrder {
      environment.playerController.setPosition(id, 0, ChapterId("Return"))
      environment.playerController.playBook(id)
      environment.navigator.goTo(Destination.Playback(id))
    }
  }

  @Test
  fun `no audiobook of the ebook, nothing to listen to`() {
    val environment = environment(epub)
    val viewModel = environment.open(epub.uri)
    assertEquals(expected = false, actual = viewModel.loaded.audiobook)

    viewModel.onListenClick()
    scope.runCurrent()

    verify(exactly = 0) { environment.playerController.playBook(any()) }
  }

  @Test
  fun `the reading time counts while the reader shows and stops when it's left`() {
    val environment = environment(epub)
    val viewModel = environment.viewModel(epub.uri)
    viewModel.onResume()
    waitUntil { viewModel.state() != ReaderState.Loading }
    val id = BookId(epub.uri)
    verify { environment.readingTime.opened(id, 0F) }

    val place = viewModel.book.start(chapter = 1)
    viewModel.onLocatorChange(place)
    verify { environment.readingTime.moved(id, place.locations.totalProgression!!.toFloat()) }

    viewModel.onPause()
    viewModel.onLocatorChange(viewModel.book.start(chapter = 0))
    verify(exactly = 1) { environment.readingTime.paused() }
    verify(exactly = 1) { environment.readingTime.moved(any(), any()) }
  }

  @Test
  fun `Komga has a newer place, the ebook goes there and says so`() {
    val environment = environment(epub)
    coEvery { environment.komgaSync.newerPlace(any()) } returns remotePlace(0.8)
    val viewModel = environment.open(epub.uri)
    val jump = scope.async { viewModel.readiumJumps.first() }
    val message = scope.async { viewModel.messages.first() }
    waitUntil { jump.isCompleted && message.isCompleted }

    val locator = runBlocking { jump.await() }
    assertEquals(expected = "Return", actual = viewModel.book.chapterTitle(locator))
    assertEquals(
      expected = ReaderMessage.MovedToRemotePlace,
      actual = runBlocking { message.await() },
    )
    val stored = environment.stored(epub.uri)
    assertEquals(expected = 0.8F, actual = stored.progress)
    assertEquals(expected = 5_000, actual = stored.positionModified)
  }

  @Test
  fun `read aloud, from the place on screen to the end of the book`() {
    speakWith { true }
    val viewModel = environment(epub).open(epub.uri)
    viewModel.onLocatorChange(viewModel.book.start(chapter = 1))

    viewModel.onStartReadingClick()
    waitUntil { spoken.isNotEmpty() && !viewModel.loaded.readingAloud }

    assertEquals(expected = "The harbor was quiet.", actual = spoken.first())
    assertTrue(spoken.size >= 60)
  }

  @Test
  fun `read aloud with the sleep timer at the end of the chapter, the next one stays unread`() {
    speakWith { true }
    val viewModel = environment(epub).open(epub.uri)
    viewModel.onSleepTimerSelect(ReadAloudTimer.EndOfChapter)

    viewModel.onStartReadingClick()
    waitUntil { spoken.isNotEmpty() && !viewModel.loaded.readingAloud }

    assertEquals(expected = "The lighthouse went dark.", actual = spoken.first())
    assertEquals(expected = false, actual = "The harbor was quiet." in spoken)
    assertNull(viewModel.loaded.voice.sleepTimer)
  }

  @Test
  fun `read aloud with a sleep timer of 15 minutes, it stops then and not before`() {
    speakWith { awaitCancellation() }
    val viewModel = environment(epub).open(epub.uri)
    viewModel.onSleepTimerSelect(ReadAloudTimer.Minutes(15))
    viewModel.onStartReadingClick()
    waitUntil { spoken.isNotEmpty() }

    scope.advanceTimeBy(14.minutes)
    assertEquals(expected = true, actual = viewModel.loaded.readingAloud)
    scope.advanceTimeBy(2.minutes)
    assertEquals(expected = false, actual = viewModel.loaded.readingAloud)
    assertNull(viewModel.loaded.voice.sleepTimer)
  }

  @Test
  fun `pause and play in the notification, read aloud stops and goes on`() {
    speakWith { awaitCancellation() }
    val environment = environment(epub)
    val viewModel = environment.open(epub.uri)
    viewModel.onStartReadingClick()
    waitUntil { spoken.size == 1 }
    val shown = environment.readAloud.state.value
    assertEquals(expected = "The Quiet Orbit", actual = shown?.title)
    assertEquals(expected = "Launch", actual = shown?.chapter)

    environment.readAloud.pause()
    scope.runCurrent()
    assertEquals(expected = false, actual = viewModel.loaded.readingAloud)

    environment.readAloud.play()
    waitUntil { spoken.size == 2 }
    assertEquals(expected = true, actual = viewModel.loaded.readingAloud)
  }

  @Test
  fun `the phone can't speak, read aloud stops and says so`() {
    speakWith { false }
    val viewModel = environment(epub).open(epub.uri)
    val message = scope.async { viewModel.messages.first() }

    viewModel.onStartReadingClick()
    waitUntil { message.isCompleted }

    assertEquals(
      expected = ReaderMessage.ReadAloudUnavailable,
      actual = runBlocking { message.await() },
    )
    assertEquals(expected = 1, actual = spoken.size)
  }

  @Test
  fun `change the settings and the speed of the voice, both are kept`() {
    val environment = environment(epub)
    val viewModel = environment.open(epub.uri)

    viewModel.onSettingsChange(viewModel.loaded.settings.copy(textSize = 24F))
    viewModel.onSpeechRateChange(1.4F)
    scope.runCurrent()

    assertEquals(expected = 24F, actual = viewModel.loaded.settings.textSize)
    assertEquals(
      expected = 24F,
      actual = runBlocking { environment.settingsStore.data.first().textSize },
    )
    assertEquals(
      expected = 1.4F,
      actual = runBlocking { environment.speechRateStore.data.first() },
    )
  }

  @Test
  fun `leave the book, reading aloud goes on and the place goes to Komga`() {
    speakWith { awaitCancellation() }
    val environment = environment(epub)
    val viewModel = environment.open(epub.uri)
    viewModel.onStartReadingClick()
    waitUntil { spoken.isNotEmpty() }

    viewModel.close()
    scope.runCurrent()

    assertEquals(expected = true, actual = environment.readAloud.state.value?.playing)
    verify { environment.komgaSync.flush() }
    assertEquals(expected = true, actual = environment.open(epub.uri).loaded.readingAloud)
  }

  @Test
  fun `the voice turns the page, its own place stays saved`() {
    speakWith { awaitCancellation() }
    val environment = environment(epub)
    val viewModel = environment.open(epub.uri)
    viewModel.onStartReadingClick()
    waitUntil { viewModel.loaded.readingAloud && spoken.isNotEmpty() }
    val place = environment.stored(epub.uri).readiumLocator

    viewModel.onLocatorChange(viewModel.book.positions[1])
    scope.runCurrent()

    assertEquals(
      expected = "The lighthouse went dark.",
      actual = place?.toLocator()?.text?.highlight,
    )
    assertEquals(expected = place, actual = environment.stored(epub.uri).readiumLocator)
  }

  @Test
  fun `pause, turn to another chapter and play, the voice goes on there`() {
    speakWith { awaitCancellation() }
    val environment = environment(epub)
    val viewModel = environment.open(epub.uri)
    viewModel.onLocatorChange(viewModel.book.start(chapter = 0))
    viewModel.onStartReadingClick()
    waitUntil { viewModel.loaded.readingAloud && spoken.isNotEmpty() }

    viewModel.onReadAloudPauseClick()
    scope.runCurrent()
    ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
    val chapter = viewModel.book.start(chapter = 1)
    viewModel.onLocatorChange(chapter)
    scope.runCurrent()
    assertEquals(
      expected = chapter.toJsonString(),
      actual = environment.stored(epub.uri).readiumLocator,
    )

    viewModel.onStartReadingClick()
    waitUntil { spoken.size == 2 }
    assertEquals(expected = "The harbor was quiet.", actual = spoken.last())
  }

  @Test
  fun `skip forward, the voice goes on further in the chapter`() {
    speakWith { awaitCancellation() }
    val environment = environment(epub)
    val viewModel = environment.open(epub.uri)
    viewModel.onStartReadingClick()
    waitUntil { viewModel.loaded.readingAloud && spoken.isNotEmpty() }

    viewModel.onReadAloudSkip(forward = true)
    waitUntil { spoken.size == 2 }

    assertTrue(environment.readAloud.state.value!!.position in 10.seconds..20.seconds)
    viewModel.onReadAloudCloseClick()
    scope.runCurrent()
    assertEquals(expected = false, actual = viewModel.loaded.readAloudOpen)
  }

  @Test
  fun `turn the pages of a PDF, the page and the progress are saved`() {
    openPdfWith { pdfPages(pageCount = 11) }
    val environment = environment(pdf)
    val viewModel = environment.open(pdf.uri)
    assertEquals(expected = 11, actual = viewModel.pageCount)

    viewModel.onPageTurned(5, pageProgress = 0.5F)
    scope.runCurrent()

    val stored = environment.stored(pdf.uri)
    assertEquals(expected = EbookPosition(section = 5), actual = stored.position)
    assertEquals(expected = 0.5F, actual = stored.progress)
    assertEquals(expected = EbookPosition(section = 5), actual = viewModel.loaded.position)
  }

  @Test
  fun `bookmark a page of a PDF and tap again, the bookmark is saved and then gone`() {
    openPdfWith { pdfPages() }
    val environment = environment(pdf)
    val viewModel = environment.open(pdf.uri)
    val pages = listOf(3)

    viewModel.onBookmarkClick(pages)
    scope.runCurrent()
    assertEquals(
      expected = listOf(EbookPosition(section = 3)),
      actual = environment.stored(pdf.uri).bookmarks,
    )

    viewModel.onBookmarkClick(pages)
    scope.runCurrent()
    assertEquals(expected = emptyList(), actual = environment.stored(pdf.uri).bookmarks)
  }

  @Test
  fun `a locked PDF asks for the password until it's right, and keeps it`() {
    openPdfWith { password ->
      when (password) {
        "orbit" -> pdfPages()
        null -> throw PdfOpenException(PdfProblem.Password, IOException())
        else -> throw PdfOpenException(PdfProblem.WrongPassword, IOException())
      }
    }
    val environment = environment(pdf)
    val viewModel = environment.open(pdf.uri)
    assertEquals(expected = ReaderState.Locked(wrongPassword = false), actual = viewModel.state())

    viewModel.onPasswordEnter("wrong")
    scope.runCurrent()
    assertEquals(expected = ReaderState.Locked(wrongPassword = true), actual = viewModel.state())

    viewModel.onPasswordEnter("orbit")
    scope.runCurrent()
    assertEquals(expected = 10, actual = viewModel.pageCount)
    assertEquals(expected = "orbit", actual = environment.stored(pdf.uri).pdfPassword)
  }

  @Test
  fun `a damaged PDF, the reader says why`() {
    openPdfWith { throw PdfOpenException(PdfProblem.Damaged, IOException()) }

    assertEquals(
      expected = ReaderState.Failed(ReaderFailure.Damaged),
      actual = environment(pdf).open(pdf.uri).state(),
    )
  }

  @Test
  fun `Komga moves a PDF, listen starts the audiobook at the new place`() {
    openPdfWith { pdfPages(pageCount = 11) }
    val environment = environment(pdf)
    environment.addAudiobook(audiobook("The whole book"))
    coEvery { environment.komgaSync.newerPlace(any()) } returns remotePlace(0.5, page = 5)
    val viewModel = environment.open(pdf.uri)
    waitUntil { viewModel.loaded.position == EbookPosition(section = 5) }

    viewModel.onListenClick()
    scope.runCurrent()

    verify {
      environment.playerController.setPosition(
        BookId("audiobook"),
        50_000,
        ChapterId("The whole book"),
      )
    }
  }

  @Test
  fun `turn a page before Komga answers, the reader stays there`() {
    openPdfWith { pdfPages(pageCount = 11) }
    val environment = environment(pdf)
    val answer = CompletableDeferred<RemotePlace?>()
    coEvery { environment.komgaSync.newerPlace(any()) } coAnswers { answer.await() }
    val viewModel = environment.open(pdf.uri)

    viewModel.onPageTurned(1, pageProgress = 0.1F)
    val _ = answer.complete(remotePlace(0.5, page = 5))
    scope.runCurrent()

    assertEquals(expected = EbookPosition(section = 1), actual = viewModel.loaded.position)
    assertEquals(
      expected = EbookPosition(section = 5),
      actual = environment.stored(pdf.uri).position,
    )
  }

  @Test
  fun `cancel the password, the reader closes`() {
    openPdfWith { throw PdfOpenException(PdfProblem.Password, IOException()) }
    val environment = environment(pdf)

    environment.open(pdf.uri).onPasswordCancel()

    verify { environment.navigator.goBack() }
  }
}
