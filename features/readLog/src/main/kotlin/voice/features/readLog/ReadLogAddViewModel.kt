package voice.features.readLog

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.time.Duration.Companion.milliseconds
import kotlin.uuid.Uuid
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.core.common.PickedCovers
import voice.navigation.Destination
import voice.navigation.Navigator

// product: one for the app, so the new book stays while the cover search shows
@SingleIn(AppScope::class)
@Inject
class ReadLogAddViewModel
internal constructor(
  private val openLibrary: OpenLibrary,
  private val store: ReadLogStore,
  covers: ReadLogCovers,
  private val navigator: Navigator,
  private val pickedCovers: PickedCovers,
  dispatcherProvider: DispatcherProvider,
) {

  private val scope = MainScope(dispatcherProvider)
  private val coverChooser = CoverChooser(openLibrary, covers, scope)

  private var searchJob: Job? = null

  internal var query by mutableStateOf("")
    private set

  internal var search by mutableStateOf<BookSearch>(BookSearch.Idle)
    private set

  internal var editor by mutableStateOf<LogBook?>(null)
    private set

  private var visit: String? = null

  internal fun onVisit(visit: String) {
    if (this.visit == visit) return
    this.visit = visit
    searchJob?.cancel()
    coverChooser.close()
    query = ""
    search = BookSearch.Idle
    editor = null
  }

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

  /** Takes the cover that the cover search picked for the open book, while the screen shows. */
  internal suspend fun receivePickedCovers() {
    pickedCovers.latest.filterNotNull().collect { picked ->
      if (editor?.id != picked.key) return@collect
      pickedCovers.take(picked)
      coverChooser.onPhotoPicked(picked.file) { cover ->
        if (editor?.id == picked.key) editor = editor?.copy(cover = cover)
      }
    }
  }

  internal fun onCoverSearchClick() {
    val book = editor ?: return
    coverChooser.close()
    navigator.goTo(
      Destination.LogBookCoverFromInternet(
        key = book.id,
        query = listOfNotNull(book.title, book.author).joinToString(" ").trim(),
      ),
    )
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

private fun newBook(title: String) =
  LogBook(
    id = Uuid.random().toString(),
    title = title,
    finishedAt = System.currentTimeMillis(),
  )

internal sealed interface BookSearch {
  data object Idle : BookSearch

  data object Loading : BookSearch

  data object Error : BookSearch

  data class Results(val books: List<OpenLibraryBook>) : BookSearch
}
