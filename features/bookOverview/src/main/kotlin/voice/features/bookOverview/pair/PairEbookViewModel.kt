package voice.features.bookOverview.pair

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import voice.core.data.BookId
import voice.core.data.isRemote
import voice.core.data.pairEditions
import voice.core.data.repo.BookRepository
import voice.core.data.store.EbooksStore
import voice.core.data.unpairAudiobook
import voice.core.strings.R as StringsR
import voice.features.bookOverview.bottomSheet.BottomSheetItem
import voice.features.bookOverview.bottomSheet.BottomSheetItemViewModel
import voice.features.bookOverview.di.BookActionsScope

/** Pairs an audiobook with its ebook, for books whose names differ too much to be found. */
@SingleIn(BookActionsScope::class)
@ContributesIntoSet(BookActionsScope::class)
class PairEbookViewModel(
  private val repo: BookRepository,
  private val ebooksStore: EbooksStore,
) : BottomSheetItemViewModel {

  private val scope = MainScope()

  private val _state = mutableStateOf<PairState?>(null)
  internal val state: State<PairState?>
    get() = _state

  private var bookId: BookId? = null

  override suspend fun items(bookId: BookId): List<BottomSheetItem> =
    if (bookId.isRemote) emptyList() else listOf(BottomSheetItem.PairEbook)

  override suspend fun onItemClick(
    bookId: BookId,
    item: BottomSheetItem,
  ) {
    if (item != BottomSheetItem.PairEbook) return
    val book = repo.get(bookId) ?: return
    val ebooks = ebooksStore.data.first()
    this.bookId = bookId
    _state.value =
      PairState(
        title = StringsR.string.book_pair_ebook,
        candidates = ebookCandidates(book, ebooks),
        paired = pairedEbook(book, ebooks),
      )
  }

  internal fun onPick(ebook: BookId?) {
    _state.value = null
    val bookId = bookId ?: return
    scope.launch {
      val book = repo.get(bookId) ?: return@launch
      ebooksStore.updateData { ebooks ->
        if (ebook == null) {
          unpairAudiobook(ebooks, book)
        } else {
          pairEditions(ebooks, ebook.toUri(), book)
        }
      }
    }
  }

  internal fun onDismiss() {
    _state.value = null
  }
}
