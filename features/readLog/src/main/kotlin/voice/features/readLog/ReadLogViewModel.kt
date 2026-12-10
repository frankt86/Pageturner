package voice.features.readLog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.navigation.Destination
import voice.navigation.Navigator

@Inject
class ReadLogViewModel
internal constructor(
  private val store: ReadLogStore,
  private val navigator: Navigator,
  dispatcherProvider: DispatcherProvider,
) {

  private val scope = MainScope(dispatcherProvider)

  internal var filter by mutableStateOf(ReadLogFilter.All)
    private set

  internal var editor by mutableStateOf<FinishedBook?>(null)
    private set

  /** Null until the log is read. */
  @Composable
  internal fun viewState(): ReadLogViewState? {
    val log = remember { store.data }.collectAsState(initial = null).value ?: return null
    return readLogViewState(
      books = log.books,
      filter = filter,
      zone = ZoneId.systemDefault(),
      now = System.currentTimeMillis(),
    )
  }

  internal fun onFilterChange(filter: ReadLogFilter) {
    this.filter = filter
  }

  internal fun onBookClick(id: String) {
    scope.launch { editor = store.data.first().books.firstOrNull { it.id == id } }
  }

  internal fun onEditorChange(book: FinishedBook) {
    editor = book
  }

  internal fun onEditorDismiss() {
    editor = null
  }

  internal fun onSave() {
    val book = editor ?: return
    if (book.title.isBlank()) return
    editor = null
    scope.launch { store.updateData { it.save(book.trimmed()) } }
  }

  internal fun onRemove() {
    val book = editor ?: return
    editor = null
    scope.launch { store.updateData { it.remove(book.id) } }
  }

  internal fun onAdd() {
    navigator.goTo(Destination.ReadLogAdd)
  }

  internal fun onBack() {
    navigator.goBack()
  }
}

internal enum class ReadLogFilter {
  All,
  Read,
  Listened;

  fun matches(format: ReadFormat): Boolean =
    when (this) {
      All -> true
      Read -> format != ReadFormat.Audiobook
      Listened -> format == ReadFormat.Audiobook
    }
}

internal data class ReadLogViewState(
  val hasBooks: Boolean,
  val finishedThisYear: Int,
  val years: List<ReadLogYear>,
)

internal data class ReadLogYear(
  val year: Int,
  val books: List<FinishedBook>,
)

internal fun readLogViewState(
  books: List<FinishedBook>,
  filter: ReadLogFilter,
  zone: ZoneId,
  now: Long,
): ReadLogViewState {
  fun year(millis: Long) = Instant.ofEpochMilli(millis).atZone(zone).year
  val shown = books.filter { filter.matches(it.format) }.sortedByDescending { it.finishedAt }
  val thisYear = year(now)
  return ReadLogViewState(
    hasBooks = books.isNotEmpty(),
    finishedThisYear = shown.count { year(it.finishedAt) == thisYear },
    years = shown.groupBy { year(it.finishedAt) }.map { (year, books) -> ReadLogYear(year, books) },
  )
}

internal fun FinishedBook.trimmed(): FinishedBook =
  copy(title = title.trim(), author = author?.trim()?.takeIf { it.isNotEmpty() })
