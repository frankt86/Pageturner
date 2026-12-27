package voice.features.readLog

import android.net.Uri
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import voice.core.common.DispatcherProvider
import voice.core.common.PickedCover
import voice.core.common.PickedCovers
import voice.core.store.Store
import voice.navigation.Navigator

class ReadLogAddViewModelTest {

  private val scope = TestScope()
  private val store = ReadLogStore(Store(ReadLog()))
  private val navigator = mockk<Navigator>(relaxUnitFun = true)
  private val pickedCovers = PickedCovers()
  private val openLibrary = mockk<OpenLibrary>()
  private val dune =
    OpenLibraryBook(
      key = "/works/OL1W",
      title = "Dune",
      author = "Frank Herbert",
      cover = "https://covers.openlibrary.org/b/id/1-M.jpg",
      year = 1965,
      pages = 600,
    )
  private val covers = mockk<ReadLogCovers>()
  private val viewModel =
    ReadLogAddViewModel(
      openLibrary = openLibrary,
      store = store,
      covers = covers,
      navigator = navigator,
      pickedCovers = pickedCovers,
      dispatcherProvider =
        DispatcherProvider(scope.coroutineContext, scope.coroutineContext, scope.coroutineContext),
    )

  @Test
  fun `type, Open Library is asked once the typing pauses`() = scope.runTest {
    coEvery { openLibrary.search("dune") } returns listOf(dune)

    viewModel.onQueryChange("du")
    advanceTimeBy(100.milliseconds)
    viewModel.onQueryChange("dune")
    advanceTimeBy(399.milliseconds)
    assertEquals(BookSearch.Idle, viewModel.search)
    advanceTimeBy(2.milliseconds)
    runCurrent()

    assertEquals(BookSearch.Results(listOf(dune)), viewModel.search)
    coVerify(exactly = 1) {
      val _ = openLibrary.search(any())
    }
  }

  @Test
  fun `Open Library can't be reached, an error shows`() = scope.runTest {
    coEvery { openLibrary.search(any()) } returns null
    viewModel.onQueryChange("dune")
    viewModel.onSearch()
    runCurrent()

    assertEquals(BookSearch.Error, viewModel.search)
  }

  @Test
  fun `pick a result and save, it is finished today with its cover, and the screen closes`() =
    scope.runTest {
      viewModel.onResultClick(dune)
      val editor = viewModel.editor!!
      assertEquals("Dune", editor.title)
      assertEquals("Frank Herbert", editor.author)
      assertEquals(dune.cover, editor.cover)
      assertEquals(Shelf.Finished, editor.shelf)

      viewModel.onSave()
      runCurrent()

      val saved = store.data.first().books.single()
      assertEquals(editor, saved)
      assertEquals("/works/OL1W", saved.openLibraryKey)
      verify { navigator.goBack() }
    }

  @Test
  fun `add a book by hand for later, it has no date`() = scope.runTest {
    coEvery { openLibrary.search(any()) } returns emptyList()
    viewModel.onQueryChange("  My Notes ")
    viewModel.onAddOwn()
    viewModel.onEditorChange(viewModel.editor!!.copy(shelf = Shelf.ForLater))
    viewModel.onSave()
    runCurrent()

    val saved = store.data.first().books.single()
    assertEquals("My Notes", saved.title)
    assertEquals(Shelf.ForLater, saved.shelf)
    assertNull(saved.finishedAt)
    assertNull(saved.cover)
  }

  @Test
  fun `a book without a title can't be saved`() = scope.runTest {
    viewModel.onAddOwn()
    viewModel.onSave()
    runCurrent()

    assertEquals(emptyList(), store.data.first().books)
  }

  @Test
  fun `the cover search hands back a cover, the new book gets a copy of it`() = scope.runTest {
    val downloaded = mockk<Uri>()
    coEvery { covers.copy(downloaded) } returns "file:/files/readLogCovers/web.jpg"
    backgroundScope.launch { viewModel.receivePickedCovers() }
    viewModel.onResultClick(dune)
    runCurrent()

    pickedCovers.pick(PickedCover(key = viewModel.editor!!.id, file = downloaded))
    runCurrent()

    assertEquals("file:/files/readLogCovers/web.jpg", viewModel.editor?.cover)
    assertNull(pickedCovers.latest.value)
  }
}
