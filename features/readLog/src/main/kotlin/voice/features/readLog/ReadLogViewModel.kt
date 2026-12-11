package voice.features.readLog

import android.net.Uri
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
  openLibrary: OpenLibrary,
  covers: ReadLogCovers,
  dispatcherProvider: DispatcherProvider,
) {

  private val scope = MainScope(dispatcherProvider)
  private val coverChooser = CoverChooser(openLibrary, covers, scope)

  internal var shelf by mutableStateOf(Shelf.Finished)
    private set

  internal var filter by mutableStateOf(ReadLogFilter.All)
    private set

  internal var editor by mutableStateOf<LogBook?>(null)
    private set

  /** Null until the log is read. */
  @Composable
  internal fun viewState(): ReadLogViewState? {
    val log = remember { store.data }.collectAsState(initial = null).value ?: return null
    return readLogViewState(
      books = log.books,
      shelf = shelf,
      filter = filter,
      zone = ZoneId.systemDefault(),
      now = System.currentTimeMillis(),
    )
  }

  internal fun onShelfChange(shelf: Shelf) {
    this.shelf = shelf
  }

  internal fun onFilterChange(filter: ReadLogFilter) {
    this.filter = filter
  }

  internal fun onBookClick(id: String) {
    scope.launch { editor = store.data.first().books.firstOrNull { it.id == id } }
  }

  internal fun onEditorChange(book: LogBook) {
    editor = book
  }

  internal val coverChoices: CoverChoices?
    get() = coverChooser.choices

  internal fun onCoverClick() {
    editor?.let(coverChooser::open)
  }

  internal fun onCoverChoose(cover: String) {
    coverChooser.close()
    editor = editor?.copy(cover = cover)
  }

  internal fun onPhotoPicked(uri: Uri) {
    coverChooser.onPhotoPicked(uri) { cover -> editor = editor?.copy(cover = cover) }
  }

  internal fun onCoverDismiss() {
    coverChooser.close()
  }

  internal fun onEditorDismiss() {
    coverChooser.close()
    editor = null
  }

  internal fun onSave() {
    val book = editor ?: return
    if (book.title.isBlank()) return
    coverChooser.close()
    editor = null
    scope.launch { store.updateData { it.save(book.trimmed()) } }
  }

  internal fun onRemove() {
    val book = editor ?: return
    coverChooser.close()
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
  /** Only for the finished shelf. */
  val finishedThisYear: Int?,
  val sections: List<ReadLogSection>,
)

internal data class ReadLogSection(
  val title: SectionTitle?,
  val books: List<LogBook>,
)

internal sealed interface SectionTitle {
  data class Year(val year: Int) : SectionTitle

  data object NoDate : SectionTitle
}

internal fun readLogViewState(
  books: List<LogBook>,
  shelf: Shelf,
  filter: ReadLogFilter,
  zone: ZoneId,
  now: Long,
): ReadLogViewState {
  fun year(millis: Long?) = millis?.let { Instant.ofEpochMilli(it).atZone(zone).year }
  val onShelf = books.filter { it.shelf == shelf && filter.matches(it.format) }
  if (shelf != Shelf.Finished) {
    // the last added first
    val sections =
      listOf(ReadLogSection(null, onShelf.asReversed())).filter { it.books.isNotEmpty() }
    return ReadLogViewState(hasBooks = books.isNotEmpty(), finishedThisYear = null, sections)
  }
  val shown = onShelf.sortedByDescending { it.finishedAt }
  val thisYear = year(now)
  return ReadLogViewState(
    hasBooks = books.isNotEmpty(),
    finishedThisYear = shown.count { year(it.finishedAt) == thisYear },
    sections =
      shown
        .groupBy { year(it.finishedAt) }
        .map { (year, books) ->
          ReadLogSection(year?.let(SectionTitle::Year) ?: SectionTitle.NoDate, books)
        },
  )
}

internal fun LogBook.trimmed(): LogBook =
  copy(
    title = title.trim(),
    author = author?.trim()?.takeIf { it.isNotEmpty() },
    finishedAt = finishedAt.takeIf { shelf == Shelf.Finished },
  )
