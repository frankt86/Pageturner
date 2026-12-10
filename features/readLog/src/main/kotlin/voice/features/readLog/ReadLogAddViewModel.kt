package voice.features.readLog

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import kotlin.time.Duration.Companion.milliseconds
import kotlin.uuid.Uuid
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.navigation.Navigator

@Inject
class ReadLogAddViewModel
internal constructor(
  private val openLibrary: OpenLibrary,
  private val store: ReadLogStore,
  private val navigator: Navigator,
  dispatcherProvider: DispatcherProvider,
) {

  private val scope = MainScope(dispatcherProvider)
  private var searchJob: Job? = null

  internal var query by mutableStateOf("")
    private set

  internal var search by mutableStateOf<BookSearch>(BookSearch.Idle)
    private set

  internal var editor by mutableStateOf<FinishedBook?>(null)
    private set

  internal fun onQueryChange(query: String) {
    this.query = query
    searchJob?.cancel()
    if (query.isBlank()) {
      search = BookSearch.Idle
      return
    }
    searchJob = scope.launch {
      // waits for a pause in typing, so Open Library gets one request and not one per letter
      delay(SEARCH_DELAY)
      runSearch(query)
    }
  }

  internal fun onSearch() {
    if (query.isBlank()) return
    searchJob?.cancel()
    searchJob = scope.launch { runSearch(query) }
  }

  private suspend fun runSearch(query: String) {
    search = BookSearch.Loading
    search = openLibrary.search(query.trim())?.let(BookSearch::Results) ?: BookSearch.Error
  }

  internal fun onResultClick(result: OpenLibraryBook) {
    editor =
      newBook(title = result.title)
        .copy(
          author = result.author,
          cover = result.cover,
          openLibraryKey = result.key,
          year = result.year,
          pages = result.pages,
        )
  }

  internal fun onAddOwn() {
    editor = newBook(title = query.trim())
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
    scope.launch {
      store.updateData { it.save(book.trimmed()) }
      navigator.goBack()
    }
  }

  internal fun onBack() {
    navigator.goBack()
  }
}

private val SEARCH_DELAY = 400.milliseconds

// books from the library come in by themselves, so one added here is most likely on paper
private fun newBook(title: String) =
  FinishedBook(
    id = Uuid.random().toString(),
    title = title,
    format = ReadFormat.Print,
    finishedAt = System.currentTimeMillis(),
  )

internal sealed interface BookSearch {
  data object Idle : BookSearch

  data object Loading : BookSearch

  data object Error : BookSearch

  data class Results(val books: List<OpenLibraryBook>) : BookSearch
}
