package voice.features.opds.catalogs

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import voice.core.common.DispatcherProvider
import voice.core.data.folders.FolderType
import voice.core.opds.CatalogType
import voice.core.opds.FeedResult
import voice.core.opds.OpdsCatalog
import voice.core.opds.OpdsCatalogStore
import voice.core.opds.OpdsCatalogs
import voice.core.opds.OpdsClient
import voice.core.opds.download.DownloadFolder
import voice.core.ui.VoiceTheme
import voice.features.opds.MemoryDataStore
import voice.features.opds.catalog
import voice.features.opds.downloadFolders
import voice.features.opds.feed
import voice.navigation.Destination
import voice.navigation.Navigator

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h1600dp")
class OpdsCatalogsScreenTest {

  @get:Rule val compose = createComposeRule()

  private val client =
    mockk<OpdsClient> {
      coEvery { feed(any(), any()) } returns FeedResult.Success(feed(title = "Mara's books"))
    }
  private val navigator = mockk<Navigator>(relaxUnitFun = true)
  private val books = DownloadFolder("content://books".toUri(), "Books", FolderType.Root)
  private val authors = DownloadFolder("content://authors".toUri(), "Authors", FolderType.Author)
  private val folders =
    downloadFolders(MutableStateFlow(listOf(books, authors)), MutableStateFlow(books))
  private val store = OpdsCatalogStore(MemoryDataStore(emptyList()))

  private val saved: List<OpdsCatalog>
    get() = runBlocking { store.data.first() }

  private fun setContent(vararg catalogs: OpdsCatalog) {
    runBlocking {
      val _ = store.updateData { catalogs.toList() }
    }
    val viewModel =
      OpdsCatalogsViewModel(
        catalogs = OpdsCatalogs(store, client),
        navigator = navigator,
        downloadFolders = folders,
        dispatcherProvider = DispatcherProvider(),
      )
    compose.setContent {
      VoiceTheme {
        OpdsCatalogsScreen(viewModel)
      }
    }
  }

  @Test
  fun `no catalogs, the screen says what to add`() {
    setContent()

    compose.onNodeWithText("No catalogs yet").assertIsDisplayed()
    compose.onNodeWithContentDescription("Add catalog").assertIsDisplayed()
  }

  @Test
  fun `the catalogs with their addresses, tap one, it opens`() {
    setContent(catalog(), catalog(id = "2", name = "Comics", url = "https://komga.example.com"))

    compose.onNodeWithText("books.example.com/opds").assertIsDisplayed()
    compose.onNodeWithText("komga.example.com").assertIsDisplayed()
    compose.onNodeWithText("Comics").performClick()

    compose.runOnIdle { verify { navigator.goTo(Destination.OpdsFeed(catalogId = "2")) } }
  }

  @Test
  fun `back leaves the screen`() {
    setContent()

    compose.onNodeWithContentDescription("Back").performClick()

    compose.runOnIdle { verify { navigator.goBack() } }
  }

  @Test
  fun `add a catalog with a password, everything typed is saved and it shows in the list`() {
    setContent()

    compose.onNodeWithContentDescription("Add catalog").performClick()
    compose.onNodeWithText("Save").performScrollTo().assertIsNotEnabled()
    compose.onNodeWithText("Address").performTextInput("library.example.com/opds")
    compose.onNodeWithText("Name").performTextInput("Library")
    compose.onNodeWithText("Username").performTextInput("mara")
    compose.onNodeWithText("Password").performTextInput("secret")
    compose.onNodeWithText("Save").performScrollTo().assertIsEnabled().performClick()
    compose.waitForIdle()

    assertEquals(
      expected =
        listOf(
          listOf("Library", "https://library.example.com/opds", "mara", "secret"),
        ),
      actual = saved.map { listOf(it.name, it.url, it.username, it.password) },
    )
    compose.onNodeWithText("Save").assertDoesNotExist()
    compose.onNodeWithText("library.example.com/opds").assertIsDisplayed()
  }

  @Test
  fun `add a Komga server without the sync of the progress`() {
    setContent()

    compose.onNodeWithContentDescription("Add catalog").performClick()
    compose.onNodeWithText("Sync reading progress").assertDoesNotExist()
    compose.onNodeWithText("Komga").performClick()
    compose.onNodeWithText("The address of your Komga server, as in your browser").assertExists()
    compose.onNodeWithText("Address").performTextInput("komga.example.com")
    compose.onNodeWithText("Sync reading progress").performScrollTo().performClick().assertIsOff()
    compose.onNodeWithText("Save").performScrollTo().performClick()
    compose.waitForIdle()

    val catalog = saved.single()
    assertEquals(expected = CatalogType.Komga, actual = catalog.type)
    assertEquals(expected = false, actual = catalog.syncProgress)
    assertEquals(expected = "Mara's books", actual = catalog.name)
  }

  @Test
  fun `the password is wrong, the editor says so and keeps what was typed`() {
    coEvery { client.feed(any(), any()) } returns FeedResult.WrongCredentials
    setContent()

    compose.onNodeWithContentDescription("Add catalog").performClick()
    compose.onNodeWithText("Address").performTextInput("library.example.com/opds")
    compose.onNodeWithText("Save").performScrollTo().performClick()

    compose.onNodeWithText("The username or password isn't right").assertExists()
    compose.onNodeWithText("library.example.com/opds").assertExists()
    compose.onNodeWithText("Save").assertIsEnabled()
    assertEquals(expected = emptyList(), actual = saved)
  }

  @Test
  fun `edit a catalog, its new name shows`() {
    setContent(catalog())

    compose.onNodeWithContentDescription("Edit").performClick()
    compose.onNodeWithText("Name").performTextReplacement("Home")
    compose.onNodeWithText("Save").performScrollTo().performClick()

    compose.onNodeWithText("Home").assertIsDisplayed()
    compose.onNodeWithText("Calibre-Web").assertDoesNotExist()
  }

  @Test
  fun `LibriVox has a fixed address, so only its name can change`() {
    setContent(catalog(name = "LibriVox").copy(type = CatalogType.LibriVox))

    compose.onNodeWithContentDescription("Edit").performClick()

    compose.onNodeWithText("Name").assertExists()
    compose.onNodeWithText("Address").assertDoesNotExist()
    compose.onNodeWithText("Password").assertDoesNotExist()
  }

  @Test
  fun `remove a catalog, it's gone from the list`() {
    setContent(catalog(), catalog(id = "2", name = "Comics", url = "https://komga.example.com"))

    compose.onAllNodesWithContentDescription("Edit")[1].performClick()
    compose.onNodeWithText("Remove catalog").performScrollTo().performClick()

    compose.onNodeWithText("Comics").assertDoesNotExist()
    compose.onNodeWithText("Calibre-Web").assertIsDisplayed()
  }

  @Test
  fun `the download folder shows, tap it and choose another`() {
    setContent(catalog())

    compose.onNodeWithText("Books").assertIsDisplayed()
    compose.onNodeWithText("Download folder").performClick()
    compose.onNodeWithText("Authors").performScrollTo().performClick()
    compose.waitForIdle()

    coVerify { folders.choose(authors.uri) }
    compose.onNodeWithText("Authors").assertDoesNotExist()
  }
}
