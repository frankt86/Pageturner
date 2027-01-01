package voice.features.bookOverview.series

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import io.mockk.Called
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import voice.core.common.DispatcherProvider
import voice.core.data.Book
import voice.core.data.BookCategory
import voice.core.data.BookId
import voice.core.data.Ebook
import voice.core.data.OpdsSource
import voice.core.data.audioSeriesId
import voice.core.data.repo.BookRepository
import voice.core.data.store.CurrentBookStore
import voice.core.data.store.EbooksStore
import voice.core.opds.OpdsCatalog
import voice.core.opds.OpdsCatalogStore
import voice.core.playback.LivePlaybackState
import voice.core.playback.PlayerController
import voice.core.playback.overlay
import voice.core.playback.playstate.PlayStateManager
import voice.core.store.Store
import voice.features.bookOverview.book
import voice.features.bookOverview.ebook
import voice.features.bookOverview.freeBooks.EbookCatalogSources
import voice.features.bookOverview.launchStartedMolecule
import voice.features.bookOverview.overview.bookId
import voice.features.bookOverview.overview.toItemViewState
import voice.navigation.Destination
import voice.navigation.Navigator
import voice.navigation.Origin

class SeriesViewModelTest {

  @BeforeTest
  fun setMainDispatcher() {
    Dispatchers.setMain(UnconfinedTestDispatcher())
  }

  @AfterTest
  fun resetMainDispatcher() {
    Dispatchers.resetMain()
  }

  private val testDispatcher = UnconfinedTestDispatcher()
  private val dispatcherProvider =
    DispatcherProvider(testDispatcher, testDispatcher, testDispatcher)
  private val navigator = mockk<Navigator>(relaxed = true)
  private val playerController =
    mockk<PlayerController>(relaxUnitFun = true) {
      every { livePlaybackStateFlow(any()) } returns flowOf(null)
    }
  private val currentBookStore = Store<BookId?>(null)
  private val books = MutableStateFlow<List<Book>>(emptyList())
  private val playState =
    MutableStateFlow<PlayStateManager.PlayState>(PlayStateManager.PlayState.Paused)
  private val ebooks = Store<List<Ebook>>(emptyList())
  private val catalogs =
    Store(listOf(OpdsCatalog(id = "calibre", name = "Calibre", url = "https://books.test")))

  @Test
  fun `the books are in order and the header names their author once`() = runTest {
    val second = book(name = "Second", series = "Saga", part = "2", author = "Author", time = 0)
    val first =
      book(
        name = "First",
        series = "saga",
        part = "1",
        author = "Author",
        status = BookCategory.FINISHED,
      )
    val other = book(name = "Other", series = "Other", author = "Author")
    books.value = listOf(second, other, first)

    testState {
      val state = awaitItem()!!
      assertEquals(expected = "Saga", actual = state.name)
      assertEquals(expected = "Author", actual = state.author)
      assertEquals(expected = 2, actual = state.bookCount)
      assertEquals(expected = 1, actual = state.finishedCount)
      assertEquals(
        expected =
          listOf(
            SeriesViewState.Book(
              book = first.toItemViewStateWithoutAuthor(),
              part = "1",
              finished = true,
              current = false,
              playing = false,
            ),
            SeriesViewState.Book(
              book = second.toItemViewStateWithoutAuthor(),
              part = "2",
              finished = false,
              current = false,
              playing = false,
            ),
          ),
        actual = state.books,
      )
    }
  }

  @Test
  fun `the button continues the book in progress played last`() = runTest {
    val first =
      book(series = "Saga", part = "1", time = 1_000, lastPlayedAt = Instant.fromEpochSeconds(2))
    val second =
      book(series = "Saga", part = "2", time = 1_000, lastPlayedAt = Instant.fromEpochSeconds(1))
    books.value = listOf(first, second)

    testState {
      assertEquals(
        expected =
          SeriesViewState.Action(bookId = first.id, part = "1", continues = true, playing = false),
        actual = awaitItem()!!.action,
      )
    }
  }

  @Test
  fun `without a book in progress the button starts the first book not finished`() = runTest {
    val first = book(series = "Saga", part = "1", status = BookCategory.FINISHED)
    val second = book(series = "Saga", time = 0)
    books.value = listOf(first, second)

    testState {
      assertEquals(
        expected =
          SeriesViewState.Action(
            bookId = second.id,
            part = null,
            continues = false,
            playing = false,
          ),
        actual = awaitItem()!!.action,
      )
    }
  }

  @Test
  fun `a finished series has no button`() = runTest {
    books.value =
      listOf(
        book(series = "Saga", status = BookCategory.FINISHED),
        book(series = "Saga", status = BookCategory.FINISHED),
      )

    testState {
      assertEquals(expected = null, actual = awaitItem()!!.action)
    }
  }

  @Test
  fun `while a book of the series plays, the button pauses it and its row shows it`() = runTest {
    val first =
      book(series = "Saga", part = "1", time = 1_000, lastPlayedAt = Instant.fromEpochSeconds(2))
    val second = book(series = "Saga", part = "2", time = 0)
    books.value = listOf(first, second)
    currentBookStore.updateData { second.id }
    playState.value = PlayStateManager.PlayState.Playing(second.id)

    testState {
      val state = awaitItem()!!
      assertEquals(
        expected =
          SeriesViewState.Action(bookId = second.id, part = "2", continues = false, playing = true),
        actual = state.action,
      )
      assertEquals(
        expected = listOf(false to false, true to true),
        actual = state.books.map { it.current to it.playing },
      )

      playState.value = PlayStateManager.PlayState.Paused
      val paused = awaitItem()!!
      assertEquals(
        expected =
          SeriesViewState.Action(bookId = first.id, part = "1", continues = true, playing = false),
        actual = paused.action,
      )
      assertEquals(
        expected = listOf(false to false, true to false),
        actual = paused.books.map { it.current to it.playing },
      )
    }
  }

  @Test
  fun `a series skips playback for a book outside the series`() = runTest {
    val other = book(series = "Other")
    books.value = listOf(other, book(series = "Saga"))
    currentBookStore.updateData { other.id }

    testState {
      assertEquals(expected = false, actual = awaitItem()!!.books.single().current)
      verify { playerController wasNot Called }
    }
  }

  @Test
  fun `playback updates one row and finishing a book changes the series action`() = runTest {
    val first = book(series = "Saga", part = "1", time = 0, id = BookId("podcast://series/part1"))
    val second = book(series = "Saga", part = "2", time = 0, id = BookId("podcast://series/part2"))
    books.value = listOf(second, first)
    currentBookStore.updateData { first.id }
    val playback = MutableStateFlow<LivePlaybackState?>(null)
    every { playerController.livePlaybackStateFlow(first.id) } returns playback

    testState {
      val before = awaitItem()!!
      assertEquals(assertNotNull(first.coverUrl), before.covers.first())
      val live = LivePlaybackState(first.id, first.currentChapter.id, 5_000, true, 1F)
      playback.value = live
      val during = awaitItem()!!
      assertEquals(expected = true, actual = during.action?.continues)

      playback.value = live.copy(positionMs = 6_000)
      val later = awaitItem()!!
      assertEquals(expected = 0.3F, actual = later.books.first().book.progress)
      assertSame(during.books.last(), later.books.last())

      playback.value = live.copy(chapterId = first.chapters.last().id, positionMs = 9_000)
      val nearEnd = awaitItem()!!
      assertEquals(expected = 0, actual = nearEnd.finishedCount)
      assertSame(during.books.last(), nearEnd.books.last())

      playback.value = live.copy(chapterId = second.currentChapter.id)
      assertEquals(expected = before, actual = awaitItem())

      books.value = listOf(second, first.update { it.copy(status = BookCategory.FINISHED) })
      val finished = awaitItem()!!
      assertEquals(expected = 1, actual = finished.finishedCount)
      assertEquals(expected = true, actual = finished.books.first().finished)
      assertEquals(expected = 1F, actual = finished.books.first().book.progress)
      assertEquals(expected = second.id, actual = finished.action?.bookId)
      assertEquals(assertNotNull(second.coverUrl), finished.covers.first())
    }
  }

  @Test
  fun `the progress follows playback`() = runTest {
    val book = book(series = "Saga", author = "Author", time = 0)
    books.value = listOf(book, book(series = "Saga", author = "Author", time = 0))
    currentBookStore.updateData { book.id }
    val livePlaybackState =
      LivePlaybackState(
        bookId = book.id,
        chapterId = book.content.currentChapter,
        positionMs = 5_000,
        isPlaying = true,
        playbackSpeed = 1F,
      )
    every { playerController.livePlaybackStateFlow(book.id) } returns flowOf(livePlaybackState)

    testState() {
      awaitItem()
      val row = awaitItem()!!.books.single { it.book.id == book.id }
      assertEquals(
        expected = book.overlay(livePlaybackState).toItemViewStateWithoutAuthor(),
        actual = row.book,
      )
    }
  }

  @Test
  fun `the button plays or pauses its book and stays on the series`() {
    val book = book(series = "Saga", time = 1_000)

    viewModel().onActionClick(book.id)

    verify(exactly = 1) { playerController.playPause(book.id) }
    verify(exactly = 0) { navigator.goTo(any()) }
  }

  @Test
  fun `the screen closes once the series has no books`() = runTest {
    books.value = listOf(book(series = "Saga"))

    testState {
      assertEquals(expected = 1, actual = awaitItem()!!.bookCount)
      books.value = emptyList()
      assertEquals(expected = null, actual = awaitItem())
    }
    verify { navigator.remove(Destination.Series("Saga")) }
  }

  @Test
  fun `a series of ebooks links to their catalog only when all books come from it`() = runTest {
    val source = OpdsSource("calibre", "entry", "https://books.test/saga")
    val first = ebook(series = "Saga").copy(opdsSource = source)
    ebooks.updateData { listOf(first) }
    val model = viewModel()

    backgroundScope
      .launchStartedMolecule { model.viewState() }
      .test {
        assertNull(awaitItem())
        val feed = assertNotNull(awaitItem()!!.feed)
        assertEquals(SeriesViewState.Feed("calibre", "Calibre", catalog = true), feed)
        model.onFeedClick(feed.id)
        verify { navigator.goTo(Destination.OpdsFeed("calibre")) }

        books.value = listOf(book(series = "Saga"))
        assertNull(awaitItem()!!.feed)
      }
  }

  @Test
  fun `a series links to the feed only when all books come from it`() = runTest {
    val first = book(series = "Saga", id = audioSeriesId("rss/one/1"))
    val second = book(series = "Saga", id = audioSeriesId("rss/one/2"))
    books.value = listOf(first, second)
    val model = viewModel()

    backgroundScope
      .launchStartedMolecule { model.viewState() }
      .test {
        assertNull(awaitItem())
        val feed = assertNotNull(awaitItem()!!.feed)
        assertEquals("Stories", feed.name)
        model.onFeedClick(feed.id)
        verify { navigator.goTo(Destination.AddRssFeed(Origin.Default, sourceId = "one")) }

        books.value += book(series = "Saga", id = audioSeriesId("rss/two/1"))
        assertNull(awaitItem()!!.feed)
        books.value = listOf(first, second, book(series = "Saga"))
        assertNull(awaitItem()!!.feed)
      }
  }

  @Test
  fun `more options open the actions of the series`() = runTest {
    viewModel().onMoreClick()

    verify { navigator.goTo(Destination.SeriesActions("Saga")) }
  }

  @Test
  fun `the ebooks of the series are listed with the audiobooks, by part, hidden ones too`() =
    runTest {
      val first = book(name = "First", series = "Saga", part = "1", author = "Author", time = 0)
      val second = ebook(name = "Second", series = "saga", part = "2")
      val third = book(name = "Third", series = "Saga", part = "3", author = "Author", time = 0)
      val hidden = ebook(name = "Zz", series = "Saga").copy(hidden = true)
      val missing = ebook(series = "Saga").copy(available = false)
      books.value = listOf(third, first)
      ebooks.updateData { listOf(hidden, second, missing) }

      testState {
        val state = awaitItem()!!
        assertEquals(expected = 4, actual = state.bookCount)
        assertEquals(
          expected = listOf(first.id, second.bookId, third.id, hidden.bookId),
          actual = state.books.map { it.book.id },
        )
        assertEquals(
          expected = listOf(false, true, false, true),
          actual = state.books.map { it.book.isEbook },
        )
        assertEquals(
          expected = listOf(false, false, false, true),
          actual = state.books.map { it.book.hidden },
        )
        assertEquals(expected = listOf("1", "2", "3", null), actual = state.books.map { it.part })
      }
    }

  @Test
  fun `the button continues an ebook read last`() = runTest {
    val first =
      book(series = "Saga", part = "1", time = 1_000, lastPlayedAt = Instant.fromEpochSeconds(1))
    val second = ebook(series = "Saga", part = "2", progress = 0.3F, lastOpened = 2_000)
    books.value = listOf(first)
    ebooks.updateData { listOf(second) }

    testState {
      assertEquals(
        expected =
          SeriesViewState.Action(
            bookId = second.bookId,
            part = "2",
            continues = true,
            playing = false,
            ebook = true,
          ),
        actual = awaitItem()!!.action,
      )
    }
  }

  @Test
  fun `an ebook opens in the reader, and its actions on a long press`() = runTest {
    val ebook = ebook(series = "Saga")
    ebooks.updateData { listOf(ebook) }
    val viewModel = viewModel()

    viewModel.onBookClick(ebook.bookId)
    viewModel.onActionClick(ebook.bookId)
    viewModel.onBookLongClick(ebook.bookId)

    verify(exactly = 2) { navigator.goTo(Destination.Reader(ebook.uri)) }
    verify { navigator.goTo(Destination.EbookActions(ebook.uri)) }
    verify(exactly = 0) { playerController.playPause(any()) }
  }

  @Test
  fun `an audiobook opens in the player`() = runTest {
    val book = book(series = "Saga")

    viewModel().onBookClick(book.id)

    verify { navigator.goTo(Destination.Playback(book.id)) }
  }

  private fun Book.toItemViewStateWithoutAuthor() = toItemViewState().copy(author = null)

  private fun viewModel(): SeriesViewModel {
    return SeriesViewModel(
      repo =
        mockk<BookRepository> {
          every { flow() } returns books
        },
      ebooksStore = EbooksStore(ebooks),
      navigator = navigator,
      playerController = playerController,
      currentBookStore = CurrentBookStore(currentBookStore) { true },
      playStateManager = PlayStateManager(playState),
      freeBookLibrary = mockk { every { rssSources } returns flowOf(mapOf("one" to "Stories")) },
      ebookCatalogs = EbookCatalogSources(OpdsCatalogStore(catalogs), EbooksStore(ebooks)),
      dispatcherProvider = dispatcherProvider,
      name = "Saga",
    )
  }

  private suspend fun TestScope.testState(
    validate: suspend ReceiveTurbine<SeriesViewState?>.() -> Unit,
  ) {
    val viewModel = viewModel()
    backgroundScope
      .launchStartedMolecule {
        viewModel.viewState()
      }
      .test {
        assertEquals(expected = null, actual = awaitItem())
        validate()
      }
  }
}
