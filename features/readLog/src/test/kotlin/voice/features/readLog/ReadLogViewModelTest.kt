package voice.features.readLog

import android.net.Uri
import androidx.compose.runtime.snapshots.Snapshot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.molecule.RecompositionMode
import app.cash.molecule.launchMolecule
import app.cash.turbine.test
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import voice.core.common.DispatcherProvider
import voice.core.common.PickedCover
import voice.core.common.PickedCovers
import voice.core.store.Store
import voice.navigation.Destination
import voice.navigation.Navigator

@RunWith(AndroidJUnit4::class)
class ReadLogViewModelTest {

  private val scope = TestScope()
  private val dune =
    LogBook(
      id = "ebook:dune",
      title = "Dune",
      author = "Frank Herbert",
      finishedAt = 1_000,
      libraryKey = "ebook:dune",
    )
  private val hobbit = LogBook(id = "hobbit", title = "The Hobbit", shelf = Shelf.ForLater)
  private val store = ReadLogStore(Store(ReadLog(listOf(dune, hobbit))))
  private val navigator = mockk<Navigator>(relaxUnitFun = true)
  private val pickedCovers = PickedCovers()
  private val openLibrary = mockk<OpenLibrary>()
  private val covers = mockk<ReadLogCovers>()
  private val viewModel =
    ReadLogViewModel(
      store = store,
      navigator = navigator,
      openLibrary = openLibrary,
      covers = covers,
      pickedCovers = pickedCovers,
      dispatcherProvider =
        DispatcherProvider(scope.coroutineContext, scope.coroutineContext, scope.coroutineContext),
    )

  private suspend fun saved() = store.data.first().books

  @Test
  fun `open a book, remove its date and rate it, save, the list keeps it without a date`() =
    scope.runTest {
      viewModel.onBookClick(dune.id)
      runCurrent()
      assertEquals(dune, viewModel.editor)

      viewModel.onEditorChange(dune.copy(finishedAt = null, rating = 3))
      viewModel.onSave()
      runCurrent()

      assertNull(viewModel.editor)
      assertEquals(dune.copy(finishedAt = null, rating = 3), saved().first())
    }

  @Test
  fun `move a book to another shelf, its date goes`() = scope.runTest {
    viewModel.onBookClick(dune.id)
    runCurrent()
    viewModel.onEditorChange(dune.copy(shelf = Shelf.InProgress))
    viewModel.onSave()
    runCurrent()

    assertEquals(dune.copy(shelf = Shelf.InProgress, finishedAt = null), saved().first())
  }

  @Test
  fun `remove a library book, it stays out of the list`() = scope.runTest {
    viewModel.onBookClick(dune.id)
    runCurrent()
    viewModel.onRemove()
    runCurrent()

    assertEquals(listOf(hobbit), saved())
    assertEquals(setOf("ebook:dune"), store.data.first().removedLibraryKeys)
  }

  @Test
  fun `tap the cover, pick one Open Library found, the book gets it`() = scope.runTest {
    coEvery { openLibrary.search("Dune Frank Herbert") } returns
      listOf(
        olBook("/works/1", cover = "https://covers/1.jpg"),
        olBook("/works/2", cover = null),
        olBook("/works/3", cover = "https://covers/1.jpg"),
        olBook("/works/4", cover = "https://covers/4.jpg"),
      )
    viewModel.onBookClick(dune.id)
    runCurrent()

    viewModel.onCoverClick()
    assertEquals(CoverChoices.Loading, viewModel.coverChoices)
    runCurrent()
    assertEquals(
      CoverChoices.Found(listOf("https://covers/1.jpg", "https://covers/4.jpg")),
      viewModel.coverChoices,
    )

    viewModel.onCoverChoose("https://covers/4.jpg")
    assertNull(viewModel.coverChoices)
    viewModel.onSave()
    runCurrent()
    assertEquals("https://covers/4.jpg", saved().first().cover)
  }

  @Test
  fun `the cover lookup fails, an error shows`() = scope.runTest {
    coEvery { openLibrary.search(any()) } returns null
    viewModel.onBookClick(dune.id)
    runCurrent()

    viewModel.onCoverClick()
    runCurrent()

    assertEquals(CoverChoices.Error, viewModel.coverChoices)
  }

  @Test
  fun `pick a photo, the book gets the copy`() = scope.runTest {
    val photo = mockk<Uri>()
    coEvery { covers.copy(photo) } returns "file:/files/readLogCovers/a.jpg"
    viewModel.onBookClick(hobbit.id)
    runCurrent()

    viewModel.onPhotoPicked(photo)
    runCurrent()
    viewModel.onSave()
    runCurrent()

    assertEquals("file:/files/readLogCovers/a.jpg", saved().last().cover)
  }

  @Test
  fun `a photo that can't be read leaves the cover as it was`() = scope.runTest {
    val photo = mockk<Uri>()
    coEvery { covers.copy(photo) } returns null
    viewModel.onBookClick(hobbit.id)
    runCurrent()

    viewModel.onPhotoPicked(photo)
    runCurrent()

    assertEquals(hobbit, viewModel.editor)
  }

  @Test
  fun `switch shelves, the list shows the books on that shelf`() = scope.runTest {
    backgroundScope
      .launchMolecule(RecompositionMode.Immediate) { viewModel.viewState() }
      .filterNotNull()
      .test {
        assertEquals(listOf(dune), awaitItem().sections.flatMap { it.books })

        viewModel.onShelfChange(Shelf.ForLater)
        Snapshot.sendApplyNotifications()
        assertEquals(listOf(hobbit), awaitItem().sections.flatMap { it.books })
      }
  }

  @Test
  fun `search the web for a cover, the cover search opens with the title and author`() =
    scope.runTest {
      viewModel.onBookClick(dune.id)
      runCurrent()

      viewModel.onCoverSearchClick()

      verify {
        navigator.goTo(
          Destination.LogBookCoverFromInternet(key = dune.id, query = "Dune Frank Herbert"),
        )
      }
    }

  @Test
  fun `the cover search hands back a cover, the open book gets a copy of it`() = scope.runTest {
    val downloaded = mockk<Uri>()
    coEvery { covers.copy(downloaded) } returns "file:/files/readLogCovers/web.jpg"
    backgroundScope.launch { viewModel.receivePickedCovers() }
    viewModel.onBookClick(dune.id)
    runCurrent()

    val other = PickedCover(key = "another book", file = downloaded)
    pickedCovers.pick(other)
    runCurrent()
    assertEquals(dune.cover, viewModel.editor?.cover)
    assertEquals(other, pickedCovers.latest.value)

    pickedCovers.pick(PickedCover(key = dune.id, file = downloaded))
    runCurrent()
    assertEquals("file:/files/readLogCovers/web.jpg", viewModel.editor?.cover)
    assertNull(pickedCovers.latest.value)
  }

  @Test
  fun `tap add, the search opens`() {
    viewModel.onAdd()
    verify { navigator.goTo(Destination.ReadLogAdd) }
  }

  private fun olBook(
    key: String,
    cover: String?,
  ) = OpenLibraryBook(key, "Dune", "Frank Herbert", cover, year = 1965, pages = 600)
}
