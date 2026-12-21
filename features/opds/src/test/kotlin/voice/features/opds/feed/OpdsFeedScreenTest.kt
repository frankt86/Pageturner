package voice.features.opds.feed

import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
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
import voice.core.ui.VoiceTheme
import voice.features.opds.MemoryDataStore
import voice.features.opds.catalog
import voice.features.opds.cbz
import voice.features.opds.downloadFolders
import voice.features.opds.feed
import voice.features.opds.m4b
import voice.features.opds.publication
import voice.navigation.Destination
import voice.navigation.Navigator

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h1600dp")
class OpdsFeedScreenTest {

  @get:Rule val compose = createComposeRule()

  private val calibre = catalog()
  private val emma = publication("emma", title = "Emma", authors = listOf("Jane Austen"))
  private val client = mockk<OpdsClient>()
  private val ebooks = MutableStateFlow<Map<String, Uri>>(emptyMap())
  private val ebookStates = MutableStateFlow<Map<OpdsEntryKey, OpdsDownloadState>>(emptyMap())
  private val downloads =
    mockk<OpdsDownloads>(relaxUnitFun = true) {
      every { downloaded(any()) } returns ebooks
      every { states } returns ebookStates
    }
  private val audiobooks = MutableStateFlow<Map<String, BookId>>(emptyMap())
  private val audiobookDownloads =
    mockk<OpdsAudiobookDownloads>(relaxUnitFun = true) {
      every { downloaded(any()) } returns audiobooks
      every { states } returns MutableStateFlow(emptyMap())
      coEvery { shouldAskForNotifications() } returns false
    }
  private val books = DownloadFolder("content://books".toUri(), "Books", FolderType.Root)
  private val currentFolder = MutableStateFlow<DownloadFolder?>(books)
  private val folders = downloadFolders(MutableStateFlow(listOf(books)), currentFolder)
  private val navigator = mockk<Navigator>(relaxUnitFun = true)

  private fun setContent(result: FeedResult) {
    answer(calibre.feedUrl, result)
    val viewModel =
      OpdsFeedViewModel(
        catalogs = OpdsCatalogs(OpdsCatalogStore(MemoryDataStore(listOf(calibre))), client),
        client = client,
        downloads = downloads,
        audiobookDownloads = audiobookDownloads,
        downloadFolders = folders,
        navigator = navigator,
        dispatcherProvider = DispatcherProvider(),
        destination = Destination.OpdsFeed(catalogId = calibre.id),
      )
    compose.setContent {
      VoiceTheme {
        OpdsFeedScreen(viewState = viewModel.viewState(), listener = viewModel)
      }
    }
  }

  private fun answer(
    url: String,
    result: FeedResult,
  ) {
    coEvery { client.feed(any(), url) } returns result
  }

  @Test
  fun `a page with shelves and books, tap a shelf, it opens`() {
    val shelf =
      OpdsNavigation(title = "Authors", url = "https://a.example", summary = "Books by author")
    setContent(FeedResult.Success(feed(emma, navigation = listOf(shelf))))

    compose.onNodeWithText("Start").assertIsDisplayed()
    compose.onNodeWithText("Books by author").assertIsDisplayed()
    compose.onNodeWithText("Jane Austen").assertIsDisplayed()
    compose.onNodeWithText("Search this catalog").assertDoesNotExist()
    compose.onNodeWithText("Authors").performClick()

    compose.runOnIdle {
      verify {
        navigator.goTo(
          Destination.OpdsFeed(calibre.id, url = "https://a.example", title = "Authors"),
        )
      }
    }
  }

  @Test
  fun `the page doesn't load, try again, the books show`() {
    setContent(FeedResult.Unreachable)
    compose.onNodeWithText("This page didn't load").assertIsDisplayed()

    answer(calibre.feedUrl, FeedResult.Success(feed(emma)))
    compose.onNodeWithText("Try again").performClick()

    compose.onNodeWithText("Emma").assertIsDisplayed()
    compose.onNodeWithText("This page didn't load").assertDoesNotExist()
  }

  @Test
  fun `an empty page says that there's nothing`() {
    setContent(FeedResult.Success(feed()))

    compose.onNodeWithText("Nothing here yet").assertIsDisplayed()
  }

  @Test
  fun `type a search and press search on the keyboard, the results open`() {
    val search = OpdsSearch.Template("https://books.example.com/{searchTerms}")
    coEvery { client.searchUrl(any(), search, "emma") } returns "https://results.example"
    setContent(FeedResult.Success(feed(emma, search = search)))

    val field = compose.onNodeWithText("Search this catalog")
    field.performTextInput("emma")
    compose.onNodeWithText("emma").performImeAction()

    compose.runOnIdle {
      verify {
        navigator.goTo(
          Destination.OpdsFeed(calibre.id, url = "https://results.example", title = "emma"),
        )
      }
    }
  }

  @Test
  fun `scroll to the end, the next page loads by itself`() {
    val first = Array(40) { publication("a$it", title = "First $it") }
    setContent(FeedResult.Success(feed(*first, nextUrl = "page2")))
    answer("page2", FeedResult.Success(feed(publication("b", title = "Second page"))))
    compose.waitForIdle()
    coVerify(exactly = 0) {
      val _ = client.feed(any(), "page2")
    }

    compose.onNode(hasScrollToIndexAction()).performScrollToIndex(39)
    compose.waitForIdle()
    compose.onNode(hasScrollToIndexAction()).performScrollToIndex(40)

    compose.onNodeWithText("Second page").assertIsDisplayed()
    coVerify(exactly = 1) {
      val _ = client.feed(any(), "page2")
    }
  }

  @Test
  fun `the next page doesn't load, tap try again, it loads`() {
    answer("page2", FeedResult.Unreachable)
    setContent(FeedResult.Success(feed(emma, nextUrl = "page2")))
    compose.onNodeWithText("Emma").assertIsDisplayed()

    answer("page2", FeedResult.Success(feed(publication("dune", title = "Dune"))))
    compose.onNodeWithText("Try again").performClick()

    compose.onNodeWithText("Dune").assertIsDisplayed()
    compose.onNodeWithText("Try again").assertDoesNotExist()
  }

  @Test
  fun `tap a book, download it, stop it, download it to the end and read it`() {
    setContent(FeedResult.Success(feed(emma)))
    val key = OpdsEntryKey(calibre.id, "emma")

    compose.onNodeWithText("Emma").performClick()
    compose.onNodeWithText("Download EPUB").performScrollTo().performClick()
    compose.runOnIdle { verify { downloads.download(calibre, emma) } }

    ebookStates.value = mapOf(key to OpdsDownloadState.Downloading(0.5F, 1_000_000, 2_000_000))
    compose.onNodeWithText("Stop download").performScrollTo().performClick()
    compose.runOnIdle { verify { downloads.cancel(key) } }

    ebookStates.value = emptyMap()
    val uri = "content://books/emma.epub".toUri()
    ebooks.value = mapOf("emma" to uri)
    compose.onNodeWithText("Read now").performScrollTo().performClick()
    compose.runOnIdle { verify { navigator.goTo(Destination.Reader(uri)) } }
    compose.onNodeWithText("Read now").assertDoesNotExist()
    compose.onNodeWithContentDescription("In your library").assertExists()
  }

  @Test
  fun `a download fails, the sheet says so and downloads again`() {
    ebookStates.value = mapOf(OpdsEntryKey(calibre.id, "emma") to OpdsDownloadState.Failed)
    setContent(FeedResult.Success(feed(emma)))

    compose.onNodeWithText("Emma").performClick()
    compose.onNodeWithText("The download didn't finish").assertExists()
    compose.onNodeWithText("Download again").performScrollTo().performClick()

    compose.runOnIdle { verify(exactly = 1) { downloads.download(calibre, emma) } }
  }

  @Test
  fun `the first download asks for the folder, choose it, the book downloads`() {
    currentFolder.value = null
    setContent(FeedResult.Success(feed(emma)))

    compose.onNodeWithText("Emma").performClick()
    compose.onNodeWithText("Download EPUB").performScrollTo().performClick()
    compose.onNodeWithText("Download folder").assertExists()
    compose.onNodeWithText("Books").performScrollTo().performClick()

    compose.runOnIdle {
      coVerify { folders.choose(books.uri) }
      verify(exactly = 1) { downloads.download(calibre, emma) }
    }
    compose.onNodeWithText("Download folder").assertDoesNotExist()
  }

  @Test
  fun `an audiobook, download it with its format and size, then listen`() {
    val audio = publication("audio", title = "Emma, read aloud", acquisitions = listOf(m4b))
    setContent(FeedResult.Success(feed(audio)))

    compose.onNodeWithText("Emma, read aloud").performClick()
    compose.onNodeWithText("M4B", substring = true).assertExists()
    compose.onNodeWithText("Download audiobook").performScrollTo().performClick()
    compose.runOnIdle { verify { audiobookDownloads.download(calibre, audio) } }

    audiobooks.value = mapOf("audio" to BookId("emma"))
    compose.onNodeWithText("Listen now").performScrollTo().performClick()
    compose.runOnIdle { verify { navigator.goTo(Destination.Playback(BookId("emma"))) } }
  }

  @Test
  fun `a comic can't be downloaded, the sheet says why`() {
    val comic = publication("comic", title = "Panels", acquisitions = listOf(cbz))
    setContent(FeedResult.Success(feed(comic)))

    compose.onNodeWithText("Panels").performClick()

    compose.onNodeWithText("Download").performScrollTo().assertIsNotEnabled()
    compose.onNodeWithText("This book only comes as CBZ.", substring = true).assertExists()
  }
}
