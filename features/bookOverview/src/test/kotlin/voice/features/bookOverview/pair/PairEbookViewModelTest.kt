package voice.features.bookOverview.pair

import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.mockk
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import voice.core.data.Ebook
import voice.core.data.EbookFormat
import voice.core.data.repo.BookRepository
import voice.core.data.store.EbooksStore
import voice.features.bookOverview.MemoryDataStore
import voice.features.bookOverview.book
import voice.features.bookOverview.bottomSheet.BottomSheetItem
import voice.features.bookOverview.overview.bookId

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class PairEbookViewModelTest {

  private val dispatcher = StandardTestDispatcher()
  private val book = book(name = "Dune", author = "Frank Herbert")
  private val sameName = ebook("dune", "Dune")
  private val other = ebook("annotated", "The annotated edition")
  private val repo =
    mockk<BookRepository> {
      coEvery { get(book.id) } returns book
    }
  private val store = EbooksStore(MemoryDataStore(listOf(other, sameName)))
  private val viewModel = PairEbookViewModel(repo, store)

  @BeforeTest
  fun setUp() {
    Dispatchers.setMain(dispatcher)
  }

  @AfterTest
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun `the ebook of the same name is paired and comes first`() =
    runTest(dispatcher) {
      viewModel.onItemClick(book.id, BottomSheetItem.PairEbook)

      val state = viewModel.state.value!!
      assertEquals(sameName.bookId, state.paired)
      assertEquals(listOf(sameName.bookId, other.bookId), state.candidates.map { it.id })
    }

  @Test
  fun `the picked ebook becomes the ebook of the audiobook`() =
    runTest(dispatcher) {
      viewModel.onItemClick(book.id, BottomSheetItem.PairEbook)
      viewModel.onPick(other.bookId)
      advanceUntilIdle()

      assertNull(viewModel.state.value)
      val ebooks = store.data.first()
      assertEquals(book.id.value, ebooks.first { it.uri == other.uri }.pairedAudiobook)
      assertTrue(ebooks.first { it.uri == sameName.uri }.unpaired)
    }

  @Test
  fun `no pair keeps the ebook of the same name from pairing`() =
    runTest(dispatcher) {
      viewModel.onItemClick(book.id, BottomSheetItem.PairEbook)
      viewModel.onPick(null)
      advanceUntilIdle()

      assertTrue(store.data.first().first { it.uri == sameName.uri }.unpaired)
    }

  private fun ebook(
    file: String,
    title: String,
  ) =
    Ebook(
      uri = "content://books/$file.epub".toUri(),
      name = title,
      format = EbookFormat.Epub,
      author = "Herbert, Frank",
    )
}
