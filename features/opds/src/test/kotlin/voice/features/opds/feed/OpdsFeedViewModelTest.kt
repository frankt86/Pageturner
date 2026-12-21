package voice.features.opds.feed

import android.net.Uri
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.molecule.RecompositionMode
import app.cash.molecule.launchMolecule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import voice.core.common.DispatcherProvider
import voice.core.data.BookId
import voice.core.data.folders.FolderType
import voice.core.opds.FeedResult
import voice.core.opds.OpdsCatalogStore
import voice.core.opds.OpdsCatalogs
import voice.core.opds.OpdsClient
import voice.core.opds.download.DownloadFolder
import voice.core.opds.download.OpdsAudiobookDownloads
import voice.core.opds.download.OpdsDownloadState
import voice.core.opds.download.OpdsDownloads
import voice.core.opds.download.OpdsEntryKey
import voice.core.opds.feed.OpdsNavigation
import voice.core.opds.feed.OpdsSearch
import voice.features.opds.MemoryDataStore
import voice.features.opds.catalog
import voice.features.opds.cbz
import voice.features.opds.downloadFolders
import voice.features.opds.epub
import voice.features.opds.feed
import voice.features.opds.m4b
import voice.features.opds.publication
import voice.navigation.Destination
import voice.navigation.Navigator

@RunWith(AndroidJUnit4::class)
class OpdsFeedViewModelTest {

  private val scope = TestScope()
  private val calibre = catalog(username = "mara", password = "secret")
  private val emma = publication("emma", title = "Emma", authors = listOf("Jane Austen"))
  private val dune = publication("dune", title = "Dune")
  private val client = mockk<OpdsClient>()
  private val ebooks = MutableStateFlow<Map<String, Uri>>(emptyMap())
  private val ebookStates = MutableStateFlow<Map<OpdsEntryKey, OpdsDownloadState>>(emptyMap())
  private val downloads =
    mockk<OpdsDownloads>(relaxUnitFun = true) {
      every { downloaded("calibre") } returns ebooks
      every { states } returns ebookStates
    }
  private val audiobooks = MutableStateFlow<Map<String, BookId>>(emptyMap())
  private val audiobookStates = MutableStateFlow<Map<OpdsEntryKey, OpdsDownloadState>>(emptyMap())
  private val audiobookDownloads =
    mockk<OpdsAudiobookDownloads>(relaxUnitFun = true) {
      every { downloaded("calibre") } returns audiobooks
      every { states } returns audiobookStates
      coEvery { shouldAskForNotifications() } returns true
    }
  private val books = DownloadFolder("content://books".toUri(), "Books", FolderType.Root)
  private val currentFolder = MutableStateFlow<DownloadFolder?>(books)
  private val folders = downloadFolders(MutableStateFlow(listOf(books)), currentFolder)
  private val navigator = mockk<Navigator>(relaxUnitFun = true)

  private fun viewModel(
    destination: Destination.OpdsFeed = Destination.OpdsFeed(catalogId = "calibre"),
  ) =
    OpdsFeedViewModel(
      catalogs = OpdsCatalogs(OpdsCatalogStore(MemoryDataStore(listOf(calibre))), client),
      client = client,
      downloads = downloads,
      audiobookDownloads = audiobookDownloads,
      downloadFolders = folders,
      navigator = navigator,
      dispatcherProvider =
        DispatcherProvider(
          scope.coroutineContext,
          scope.coroutineContext,
          scope.coroutineContext,
        ),
      destination = destination,
    )

  private fun OpdsFeedViewModel.start(): StateFlow<OpdsFeedViewState> =
    scope.backgroundScope
      .launchMolecule(RecompositionMode.Immediate) { viewState() }
      .also { scope.runCurrent() }

  private fun answer(
    url: String,
    result: FeedResult,
  ) {
    coEvery { client.feed(calibre, url) } returns result
  }

  @Test
  fun `open a catalog, its start page with title, shelves and books`() = scope.runTest {
    val shelf = OpdsNavigation(title = "Authors", url = "https://a.example", summary = null)
    answer(calibre.feedUrl, FeedResult.Success(feed(emma, dune, navigation = listOf(shelf))))

    val state = viewModel().start().value

    assertEquals(expected = FeedStatus.Loaded, actual = state.status)
    assertEquals(expected = "Start", actual = state.title)
    assertEquals(expected = listOf(shelf), actual = state.navigation)
    assertEquals(expected = listOf("Emma", "Dune"), actual = state.publications.map { it.title })
    assertEquals(
      expected = listOf("Jane Austen", null),
      actual = state.publications.map { it.authors },
    )
    assertEquals(expected = false, actual = state.canSearch)
  }

  @Test
  fun `open a shelf, its own page and the title that was tapped`() = scope.runTest {
    answer("https://books.example.com/new", FeedResult.Success(feed(emma)))

    val state =
      viewModel(
          Destination.OpdsFeed("calibre", url = "https://books.example.com/new", title = "New"),
        )
        .start()
        .value

    assertEquals(expected = "New", actual = state.title)
    assertEquals(expected = listOf("emma"), actual = state.publications.map { it.id })
  }

  @Test
  fun `the feed lists a book twice, it shows once`() = scope.runTest {
    answer(calibre.feedUrl, FeedResult.Success(feed(emma, dune, emma)))

    assertEquals(
      expected = listOf("emma", "dune"),
      actual = viewModel().start().value.publications.map { it.id },
    )
  }

  @Test
  fun `the page doesn't load, try again, it loads`() = scope.runTest {
    answer(calibre.feedUrl, FeedResult.Unreachable)
    val viewModel = viewModel()
    val state = viewModel.start()
    assertEquals(expected = FeedStatus.Failed, actual = state.value.status)

    answer(calibre.feedUrl, FeedResult.Success(feed(emma)))
    viewModel.onRetry()
    runCurrent()

    assertEquals(expected = FeedStatus.Loaded, actual = state.value.status)
    assertEquals(expected = 1, actual = state.value.publications.size)
  }

  @Test
  fun `the catalog was removed, the page fails without a request`() = scope.runTest {
    every { downloads.downloaded("gone") } returns ebooks
    every { audiobookDownloads.downloaded("gone") } returns audiobooks

    val state = viewModel(Destination.OpdsFeed("gone")).start()

    assertEquals(expected = FeedStatus.Failed, actual = state.value.status)
    coVerify(exactly = 0) {
      val _ = client.feed(any(), any())
    }
  }

  @Test
  fun `load more, the new books follow without the ones that are there already`() = scope.runTest {
    answer(calibre.feedUrl, FeedResult.Success(feed(emma, nextUrl = "page2")))
    answer("page2", FeedResult.Success(feed(emma, dune, nextUrl = "page3")))
    val viewModel = viewModel()
    val state = viewModel.start()

    viewModel.onLoadMore()
    runCurrent()

    assertEquals(
      expected = listOf("emma", "dune"),
      actual = state.value.publications.map { it.id },
    )
    assertEquals(expected = true, actual = state.value.hasMore)
    assertEquals(expected = false, actual = state.value.loadingMore)
  }

  @Test
  fun `a page names itself as the next one, the list ends`() = scope.runTest {
    answer(calibre.feedUrl, FeedResult.Success(feed(emma, nextUrl = "page2")))
    answer("page2", FeedResult.Success(feed(dune, nextUrl = "page2")))
    val viewModel = viewModel()
    val state = viewModel.start()

    viewModel.onLoadMore()
    runCurrent()

    assertEquals(expected = false, actual = state.value.hasMore)
  }

  @Test
  fun `load more twice at once, one request`() = scope.runTest {
    val page = CompletableDeferred<FeedResult>()
    answer(calibre.feedUrl, FeedResult.Success(feed(emma, nextUrl = "page2")))
    coEvery { client.feed(calibre, "page2") } coAnswers { page.await() }
    val viewModel = viewModel()
    val state = viewModel.start()

    viewModel.onLoadMore()
    viewModel.onLoadMore()
    runCurrent()
    assertEquals(expected = true, actual = state.value.loadingMore)
    val _ = page.complete(FeedResult.Success(feed(dune)))
    runCurrent()

    coVerify(exactly = 1) {
      val _ = client.feed(calibre, "page2")
    }
    assertEquals(expected = 2, actual = state.value.publications.size)
  }

  @Test
  fun `more books don't load, the ones there stay, and trying again loads them`() = scope.runTest {
    answer(calibre.feedUrl, FeedResult.Success(feed(emma, nextUrl = "page2")))
    answer("page2", FeedResult.Unreachable)
    val viewModel = viewModel()
    val state = viewModel.start()

    viewModel.onLoadMore()
    runCurrent()
    assertEquals(expected = true, actual = state.value.loadMoreFailed)
    assertEquals(expected = FeedStatus.Loaded, actual = state.value.status)
    assertEquals(expected = 1, actual = state.value.publications.size)

    answer("page2", FeedResult.Success(feed(dune)))
    viewModel.onLoadMore()
    runCurrent()
    assertEquals(expected = false, actual = state.value.loadMoreFailed)
    assertEquals(expected = 2, actual = state.value.publications.size)
  }

  @Test
  fun `search, the results open as a page with the search as its title`() = scope.runTest {
    val search = OpdsSearch.Template("https://books.example.com/search/{searchTerms}")
    answer(calibre.feedUrl, FeedResult.Success(feed(emma, search = search)))
    coEvery { client.searchUrl(calibre, search, "left hand ") } returns "https://results.example"
    val viewModel = viewModel()
    val state = viewModel.start()
    assertEquals(expected = true, actual = state.value.canSearch)

    viewModel.onSearch(" ")
    viewModel.onSearch("left hand ")
    runCurrent()

    verify(exactly = 1) { navigator.goTo(any()) }
    verify {
      navigator.goTo(
        Destination.OpdsFeed("calibre", url = "https://results.example", title = "left hand"),
      )
    }
    assertEquals(expected = false, actual = state.value.searching)
  }

  @Test
  fun `the catalog doesn't say how it searches, the search fails`() = scope.runTest {
    val search = OpdsSearch.Description("https://books.example.com/osd")
    answer(calibre.feedUrl, FeedResult.Success(feed(emma, search = search)))
    coEvery { client.searchUrl(calibre, search, "emma") } returns null
    val viewModel = viewModel()
    val state = viewModel.start()

    viewModel.onSearch("emma")
    runCurrent()

    assertEquals(expected = true, actual = state.value.searchFailed)
    verify(exactly = 0) { navigator.goTo(any()) }
  }

  @Test
  fun `download with a folder chosen, the ebook and the audiobook start right away`() =
    scope.runTest {
      val both = publication("both", acquisitions = listOf(epub, m4b))
      answer(calibre.feedUrl, FeedResult.Success(feed(both)))
      val viewModel = viewModel()
      val state = viewModel.start()

      viewModel.onDownload("both")
      viewModel.onDownloadAudiobook("both")
      runCurrent()

      verify { downloads.download(calibre, both) }
      verify { audiobookDownloads.download(calibre, both) }
      assertNull(state.value.downloadFolder)
    }

  @Test
  fun `the first download asks for the folder, choose one, then it starts`() = scope.runTest {
    currentFolder.value = null
    answer(calibre.feedUrl, FeedResult.Success(feed(emma)))
    val viewModel = viewModel()
    val state = viewModel.start()

    viewModel.onDownload("emma")
    runCurrent()
    val _ = assertNotNull(state.value.downloadFolder)
    verify(exactly = 0) { downloads.download(any(), any()) }

    viewModel.onDownloadFolderChoose(books.uri)
    runCurrent()
    assertNull(state.value.downloadFolder)
    coVerify { folders.choose(books.uri) }
    verify(exactly = 1) { downloads.download(calibre, emma) }
  }

  @Test
  fun `the first download asks for the folder, close the sheet, nothing downloads`() =
    scope.runTest {
      currentFolder.value = null
      answer(calibre.feedUrl, FeedResult.Success(feed(emma)))
      val viewModel = viewModel()
      val state = viewModel.start()

      viewModel.onDownload("emma")
      runCurrent()
      viewModel.onDownloadFolderDismiss()
      runCurrent()

      assertNull(state.value.downloadFolder)
      verify(exactly = 0) { downloads.download(any(), any()) }
    }

  @Test
  fun `a download runs, fails or is done, the book shows it`() = scope.runTest {
    answer(calibre.feedUrl, FeedResult.Success(feed(emma)))
    val state = viewModel().start()
    val key = OpdsEntryKey("calibre", "emma")
    fun download(): EntryDownload? {
      scope.runCurrent()
      return state.value.publications.single().download
    }
    assertEquals(expected = EntryDownload.Available("EPUB"), actual = download())

    ebookStates.value = mapOf(key to OpdsDownloadState.Downloading(0.5F, 50, 100))
    assertEquals(expected = EntryDownload.Downloading(0.5F, 50, 100), actual = download())

    ebookStates.value = mapOf(key to OpdsDownloadState.Failed)
    assertEquals(expected = EntryDownload.Failed, actual = download())

    ebookStates.value = emptyMap()
    ebooks.value = mapOf("emma" to "content://books/emma.epub".toUri())
    assertEquals(expected = EntryDownload.Downloaded, actual = download())
    assertEquals(
      expected = "content://books/emma.epub".toUri(),
      actual = state.value.publications.single().readUri,
    )
  }

  @Test
  fun `an audiobook has no ebook to download, a comic can't be read, a book can come as both`() =
    scope.runTest {
      answer(
        calibre.feedUrl,
        FeedResult.Success(
          feed(
            publication("audio", acquisitions = listOf(m4b)),
            publication("comic", acquisitions = listOf(cbz)),
            publication("both", acquisitions = listOf(epub, m4b)),
          ),
        ),
      )

      val (audio, comic, both) = viewModel().start().value.publications

      assertNull(audio.download)
      assertEquals(expected = EntryDownload.Available("M4B", 2_000_000), actual = audio.audiobook)
      assertEquals(expected = EntryDownload.Unavailable("CBZ"), actual = comic.download)
      assertNull(comic.audiobook)
      assertEquals(expected = EntryDownload.Available("EPUB"), actual = both.download)
      assertEquals(expected = EntryDownload.Available("M4B", 2_000_000), actual = both.audiobook)
    }

  @Test
  fun `only covers on the catalog's own server get the password`() = scope.runTest {
    val own = "https://books.example.com/cover.jpg"
    val other = "https://images.example.org/small.jpg"
    answer(
      calibre.feedUrl,
      FeedResult.Success(feed(publication("emma", coverUrl = own, thumbnailUrl = other))),
    )

    val book = viewModel().start().value.publications.single()

    assertEquals(
      expected = CoverImage(own, "Basic bWFyYTpzZWNyZXQ="),
      actual = book.cover,
    )
    assertEquals(expected = CoverImage(other, null), actual = book.thumbnail)
  }

  @Test
  fun `read and listen open the book and close its sheet`() = scope.runTest {
    answer(calibre.feedUrl, FeedResult.Success(feed(emma)))
    val viewModel = viewModel()
    val state = viewModel.start()
    val uri = "content://books/emma.epub".toUri()

    viewModel.onPublicationClick("emma")
    runCurrent()
    assertEquals(expected = "Emma", actual = state.value.selected?.title)
    viewModel.onRead(uri)
    runCurrent()
    assertNull(state.value.selected)
    verify { navigator.goTo(Destination.Reader(uri)) }

    viewModel.onPublicationClick("emma")
    viewModel.onListen(BookId("emma"))
    runCurrent()
    assertNull(state.value.selected)
    verify { navigator.goTo(Destination.Playback(BookId("emma"))) }
  }

  @Test
  fun `stop a download, only that of the book stops`() {
    val viewModel = viewModel()

    viewModel.onCancelDownload("emma")
    viewModel.onCancelAudiobookDownload("dune")

    verify(exactly = 1) { downloads.cancel(OpdsEntryKey("calibre", "emma")) }
    verify(exactly = 1) { audiobookDownloads.cancel(OpdsEntryKey("calibre", "dune")) }
  }

  @Test
  fun `asked for notifications once, not again`() = scope.runTest {
    answer(calibre.feedUrl, FeedResult.Success(feed(emma)))
    val viewModel = viewModel()
    val state = viewModel.start()
    assertEquals(expected = true, actual = state.value.askForNotifications)

    viewModel.onAskedForNotifications()
    runCurrent()

    assertEquals(expected = false, actual = state.value.askForNotifications)
    coVerify { audiobookDownloads.onAskedForNotifications() }
  }
}
