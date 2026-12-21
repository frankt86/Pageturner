package voice.features.opds.catalogs

import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.molecule.RecompositionMode
import app.cash.molecule.launchMolecule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import voice.core.common.DispatcherProvider
import voice.core.data.folders.FolderType
import voice.core.opds.CatalogType
import voice.core.opds.FeedResult
import voice.core.opds.OpdsCatalogStore
import voice.core.opds.OpdsCatalogs
import voice.core.opds.OpdsClient
import voice.core.opds.download.DownloadFolder
import voice.features.opds.MemoryDataStore
import voice.features.opds.catalog
import voice.features.opds.downloadFolders
import voice.features.opds.feed
import voice.features.opds.folder.DownloadFolderItem
import voice.features.opds.folder.DownloadFolderSheetState
import voice.navigation.Destination
import voice.navigation.Navigator

@RunWith(AndroidJUnit4::class)
class OpdsCatalogsViewModelTest {

  private val scope = TestScope()
  private val calibre = catalog(username = "mara", password = "secret")
  private val store = OpdsCatalogStore(MemoryDataStore(listOf(calibre)))
  private val client =
    mockk<OpdsClient> {
      coEvery { feed(any(), any()) } returns FeedResult.Success(feed(title = "Mara's books"))
    }
  private val navigator = mockk<Navigator>(relaxUnitFun = true)
  private val books = DownloadFolder("content://books".toUri(), "Books", FolderType.Root)
  private val authors = DownloadFolder("content://authors".toUri(), "Authors", FolderType.Author)
  private val currentFolder = MutableStateFlow<DownloadFolder?>(null)
  private val folders = downloadFolders(MutableStateFlow(listOf(books, authors)), currentFolder)
  private val viewModel =
    OpdsCatalogsViewModel(
      catalogs = OpdsCatalogs(store, client),
      navigator = navigator,
      downloadFolders = folders,
      dispatcherProvider =
        DispatcherProvider(
          scope.coroutineContext,
          scope.coroutineContext,
          scope.coroutineContext,
        ),
    )

  @Test
  fun `the catalogs have their name and their address without the scheme`() = scope.runTest {
    val catalogs =
      backgroundScope.launchMolecule(RecompositionMode.Immediate) { viewModel.catalogs() }
    val _ = store.updateData {
      it + catalog(id = "komga", name = "Comics", url = "http://10.0.0.2:25600/")
    }
    runCurrent()

    assertEquals(
      expected =
        listOf(
          CatalogViewState(
            id = "calibre",
            name = "Calibre-Web",
            address = "books.example.com/opds",
            type = CatalogType.Opds,
          ),
          CatalogViewState(
            id = "komga",
            name = "Comics",
            address = "10.0.0.2:25600",
            type = CatalogType.Opds,
          ),
        ),
      actual = catalogs.value,
    )
  }

  @Test
  fun `tap a catalog, its start page opens`() {
    viewModel.onOpen("calibre")

    verify { navigator.goTo(Destination.OpdsFeed(catalogId = "calibre")) }
  }

  @Test
  fun `add a catalog without a name, it takes the title of its feed and the editor closes`() =
    scope.runTest {
      viewModel.onAdd()
      viewModel.onEditorChange(viewModel.editor!!.copy(url = "library.example.com/opds"))
      viewModel.onSave()
      runCurrent()

      val added = store.data.first().last()
      assertEquals(expected = "Mara's books", actual = added.name)
      assertEquals(expected = "https://library.example.com/opds", actual = added.url)
      assertNull(viewModel.editor)
    }

  @Test
  fun `no address yet, save does nothing`() = scope.runTest {
    viewModel.onAdd()
    viewModel.onSave()
    runCurrent()

    assertEquals(expected = CatalogEditorState(), actual = viewModel.editor)
    coVerify(exactly = 0) {
      val _ = client.feed(any(), any())
    }
  }

  @Test
  fun `edit a catalog, the editor has what was saved, and saving keeps one catalog`() =
    scope.runTest {
      viewModel.onEdit("calibre")
      runCurrent()

      assertEquals(
        expected =
          CatalogEditorState(
            id = "calibre",
            name = "Calibre-Web",
            url = "https://books.example.com/opds",
            username = "mara",
            password = "secret",
          ),
        actual = viewModel.editor,
      )

      viewModel.onEditorChange(viewModel.editor!!.copy(name = "Home"))
      viewModel.onSave()
      runCurrent()

      assertEquals(expected = listOf(calibre.copy(name = "Home")), actual = store.data.first())
    }

  @Test
  fun `the catalog can't be read, the editor says why and nothing is saved`() = scope.runTest {
    mapOf(
        FeedResult.Unreachable to CatalogError.Unreachable,
        FeedResult.WrongCredentials to CatalogError.WrongCredentials,
        FeedResult.NotACatalog to CatalogError.NotACatalog,
      )
      .forEach { (result, error) ->
        coEvery { client.feed(any(), any()) } returns result
        viewModel.onAdd()
        viewModel.onEditorChange(viewModel.editor!!.copy(url = "https://example.com/opds"))
        viewModel.onSave()
        runCurrent()

        assertEquals(
          expected = CatalogEditorState(url = "https://example.com/opds", error = error),
          actual = viewModel.editor,
        )
      }
    assertEquals(expected = listOf(calibre), actual = store.data.first())
  }

  @Test
  fun `an error shows, change the address, the error goes away`() = scope.runTest {
    coEvery { client.feed(any(), any()) } returns FeedResult.NotACatalog
    viewModel.onAdd()
    viewModel.onEditorChange(viewModel.editor!!.copy(url = "https://example.com"))
    viewModel.onSave()
    runCurrent()

    viewModel.onEditorChange(viewModel.editor!!.copy(url = "https://example.com/opds"))

    assertNull(viewModel.editor!!.error)
  }

  @Test
  fun `while the catalog is checked, changes and a second save don't count`() = scope.runTest {
    val answer = CompletableDeferred<FeedResult>()
    coEvery { client.feed(any(), any()) } coAnswers { answer.await() }
    viewModel.onAdd()
    viewModel.onEditorChange(viewModel.editor!!.copy(url = "https://example.com/opds"))
    viewModel.onSave()
    runCurrent()
    val checking = viewModel.editor!!

    viewModel.onEditorChange(checking.copy(url = "https://other.example.com"))
    viewModel.onSave()
    runCurrent()

    assertEquals(expected = true, actual = checking.busy)
    assertEquals(expected = checking, actual = viewModel.editor)
    val _ = answer.complete(FeedResult.Unreachable)
    runCurrent()
    coVerify(exactly = 1) {
      val _ = client.feed(any(), any())
    }
  }

  @Test
  fun `close the editor during the check and edit another catalog, its editor stays as it is`() =
    scope.runTest {
      val answer = CompletableDeferred<FeedResult>()
      coEvery { client.feed(any(), any()) } coAnswers { answer.await() }
      viewModel.onAdd()
      viewModel.onEditorChange(viewModel.editor!!.copy(url = "https://example.com/opds"))
      viewModel.onSave()
      runCurrent()
      viewModel.onEditorDismiss()
      viewModel.onEdit("calibre")
      runCurrent()
      val editing = viewModel.editor

      val _ = answer.complete(FeedResult.WrongCredentials)
      runCurrent()

      assertEquals(expected = "calibre", actual = editing?.id)
      assertEquals(expected = editing, actual = viewModel.editor)
    }

  @Test
  fun `remove a catalog, it's gone and the editor closes`() = scope.runTest {
    viewModel.onEdit("calibre")
    runCurrent()
    viewModel.onRemove()
    runCurrent()

    assertEquals(expected = emptyList(), actual = store.data.first())
    assertNull(viewModel.editor)
  }

  @Test
  fun `the sheet of the download folder marks the chosen one and closes after a choice`() =
    scope.runTest {
      currentFolder.value = books
      val sheet =
        backgroundScope.launchMolecule(RecompositionMode.Immediate) {
          viewModel.downloadFolderSheet()
        }
      runCurrent()
      assertNull(sheet.value)

      viewModel.onDownloadFolderClick()
      runCurrent()
      assertEquals(
        expected =
          DownloadFolderSheetState(
            folders =
              listOf(
                DownloadFolderItem(books.uri, "Books", FolderType.Root, selected = true),
                DownloadFolderItem(authors.uri, "Authors", FolderType.Author, selected = false),
              ),
          ),
        actual = sheet.value,
      )

      viewModel.onDownloadFolderChoose(authors.uri)
      runCurrent()
      coVerify { folders.choose(authors.uri) }
      assertNull(sheet.value)
    }

  @Test
  fun `pick a folder that can't take downloads, the sheet stays and says so`() = scope.runTest {
    val picked = "content://picked".toUri()
    coEvery { folders.addAndChoose(picked) } returns false
    val sheet =
      backgroundScope.launchMolecule(RecompositionMode.Immediate) {
        viewModel.downloadFolderSheet()
      }
    viewModel.onDownloadFolderClick()
    viewModel.onDownloadFolderPick(picked)
    runCurrent()

    assertEquals(expected = true, actual = sheet.value?.failed)
    assertEquals(expected = false, actual = sheet.value?.busy)

    coEvery { folders.addAndChoose(picked) } returns true
    viewModel.onDownloadFolderPick(picked)
    runCurrent()

    assertNull(sheet.value)
  }
}
