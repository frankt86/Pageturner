package voice.features.bookOverview.ebookActions

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import java.io.File
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.core.data.BookCategory
import voice.core.data.BookId
import voice.core.data.Ebook
import voice.core.data.category
import voice.core.data.pairEditions
import voice.core.data.repo.BookRepository
import voice.core.data.store.EbooksStore
import voice.core.freebooks.ebooks.isFreeEbook
import voice.core.logging.api.Logger
import voice.core.playback.EbookPlayback
import voice.core.scanner.customEbookCoversFolder
import voice.core.strings.R as StringsR
import voice.features.bookOverview.bottomSheet.BookSource
import voice.features.bookOverview.bottomSheet.BottomSheetItem
import voice.features.bookOverview.deleteBook.BookDeleter
import voice.features.bookOverview.deleteBook.DeleteBookViewState
import voice.features.bookOverview.deleteBook.fileToDelete
import voice.features.bookOverview.editBook.EditBookState
import voice.features.bookOverview.editBook.seriesOfOtherBooks
import voice.features.bookOverview.freeBooks.EbookCatalogSources
import voice.features.bookOverview.freeBooks.LibraryFreeBooks
import voice.features.bookOverview.hideBook.BookHider
import voice.features.bookOverview.overview.BookOverviewItemViewState
import voice.features.bookOverview.overview.bookId
import voice.features.bookOverview.overview.toItemViewState
import voice.features.bookOverview.overview.withCategory
import voice.features.bookOverview.pair.PairState
import voice.features.bookOverview.pair.audiobookCandidates
import voice.features.bookOverview.pair.pairedAudiobook
import voice.features.bookOverview.select.BookSelectionRequests
import voice.navigation.Destination
import voice.navigation.Navigator

@AssistedInject
class EbookActionsViewModel(
  private val store: EbooksStore,
  private val repo: BookRepository,
  private val application: Application,
  private val navigator: Navigator,
  private val dispatcherProvider: DispatcherProvider,
  private val bookHider: BookHider,
  private val bookSelectionRequests: BookSelectionRequests,
  private val bookDeleter: BookDeleter,
  private val freeBooks: LibraryFreeBooks,
  private val ebookPlayback: EbookPlayback,
  private val catalogs: EbookCatalogSources,
  @Assisted private val uri: Uri,
) {

  private val scope = MainScope(dispatcherProvider)

  internal var editState by mutableStateOf<EditBookState?>(null)
    private set

  internal var deleteState by mutableStateOf<DeleteBookViewState?>(null)
    private set

  internal var pairState by mutableStateOf<PairState?>(null)
    private set

  /** Null until the book is loaded. */
  @Composable
  internal fun state(): EbookActionsState? {
    val ebook = remember { ebook() }.collectAsState(initial = null).value ?: return null
    val canSelect =
      remember { bookSelectionRequests.canSelect }.collectAsState(null).value ?: return null
    val catalogId = ebook.opdsSource?.catalogId
    // ux: the row would push the others down if it came later
    val catalog =
      if (catalogId == null || ebook.isFreeEbook) {
        null
      } else {
        val loaded =
          remember(catalogId) { catalogs.name(catalogId).map { LoadedCatalog(it) } }
            .collectAsState(initial = null)
            .value ?: return null
        loaded.name
      }
    return EbookActionsState(
      book = ebook.toItemViewState(),
      category = ebook.category,
      source =
        if (ebook.isFreeEbook) BookSource.Gutenberg else catalog?.let { BookSource.Catalog(it) },
      catalog = catalog,
      items =
        listOfNotNull(
          BottomSheetItem.MoreFromCatalog.takeIf { catalog != null },
          BottomSheetItem.Select.takeIf { canSelect },
          BottomSheetItem.Edit,
          BottomSheetItem.InternetCover,
          BottomSheetItem.FileCover,
          BottomSheetItem.PairAudiobook,
          if (ebook.hidden) BottomSheetItem.Show else BottomSheetItem.Hide,
          // product: a free ebook leaves the library with undo, like a free audiobook
          if (ebook.isFreeEbook) BottomSheetItem.RemoveFromLibrary else BottomSheetItem.DeleteBook,
        ),
    )
  }

  private fun ebook(): Flow<Ebook> {
    return store.data
      .map { ebooks -> ebooks.firstOrNull { it.uri == uri } }
      .onEach { ebook ->
        // with no book there is no menu to show, and an invisible one would swallow the next back
        // press
        if (ebook == null) onClose()
      }
      .filterNotNull()
  }

  internal suspend fun onEdit() {
    val ebook = ebook().first()
    val book = ebook.toItemViewState()
    editState =
      EditBookState(
        title = book.name,
        author = book.author.orEmpty(),
        bookId = book.id,
        cover = book.cover,
        series = ebook.shownSeries.orEmpty(),
        part = ebook.shownPart.orEmpty(),
        allSeries = seriesOfOtherBooks(repo, store, book.id),
      )
  }

  internal fun onEditTitleChange(title: String) {
    editState = editState?.copy(title = title)
  }

  internal fun onEditAuthorChange(author: String) {
    editState = editState?.copy(author = author)
  }

  internal fun onEditSeriesChange(series: String) {
    editState = editState?.copy(series = series)
  }

  internal fun onEditPartChange(part: String) {
    editState = editState?.copy(part = part)
  }

  internal fun onEditDismiss() {
    editState = null
  }

  internal fun onEditConfirm() {
    val state = editState ?: return
    editState = null
    if (!state.confirmButtonEnabled) return
    // only what the listener changed, so the other name keeps following the file
    update { ebook ->
      var edited = ebook
      if (state.title != state.initialTitle) {
        edited = edited.copy(customName = state.title.trim().takeIf { it != ebook.name })
      }
      if (state.author != state.initialAuthor) {
        edited =
          edited.copy(
            customAuthor = state.author.trim().takeIf { it.isNotEmpty() && it != ebook.author },
          )
      }
      if (state.series != state.initialSeries) {
        edited =
          edited.copy(
            customSeries = state.series.trim().takeIf { it.isNotEmpty() && it != ebook.series },
          )
      }
      if (state.part != state.initialPart) {
        edited =
          edited.copy(
            customPart = state.part.trim().takeIf { it.isNotEmpty() && it != ebook.seriesPart },
          )
      }
      edited
    }
  }

  internal fun onStatusChange(category: BookCategory) {
    ebookPlayback.pauseForMark(uri, category)
    val now = System.currentTimeMillis()
    update { it.withCategory(category, now) }
  }

  internal fun onCoverPicked(image: Uri) {
    scope.launch {
      val coversDir = customEbookCoversFolder(application)
      val cover =
        withContext(dispatcherProvider.io) {
          try {
            val file = coversDir.apply { mkdirs() }.resolve(Uuid.random().toString())
            application.contentResolver.openInputStream(image)?.use { input ->
              file.outputStream().use { input.copyTo(it) }
              file
            }
          } catch (e: Exception) {
            Logger.w(e, "Could not save the picked cover")
            null
          }
        } ?: return@launch
      val previous = ebook().first().customCover
      store.updateData { ebooks ->
        ebooks.map { if (it.uri == uri) it.copy(customCover = cover.absolutePath) else it }
      }
      withContext(dispatcherProvider.io) {
        previous?.let(::File)?.takeIf { it.parentFile == coversDir }?.delete()
      }
    }
  }

  internal suspend fun onPair() {
    val ebook = ebook().first()
    val books = repo.all()
    pairState =
      PairState(
        title = StringsR.string.book_pair_audiobook,
        candidates = audiobookCandidates(ebook, books),
        paired = pairedAudiobook(ebook, books),
      )
  }

  internal fun onPairPick(audiobook: BookId?) {
    pairState = null
    scope.launch {
      val book = audiobook?.let { repo.get(it) }
      store.updateData { ebooks -> pairEditions(ebooks, uri, book) }
    }
  }

  internal fun onPairDismiss() {
    pairState = null
  }

  internal suspend fun onMoreFromCatalog() {
    val catalogId = ebook().first().opdsSource?.catalogId ?: return
    navigator.goTo(Destination.OpdsFeed(catalogId))
  }

  internal fun onInternetCover() {
    navigator.goTo(Destination.EbookCoverFromInternet(uri))
  }

  internal fun onHide() {
    scope.launch { bookHider.hide(listOf(ebook().first().bookId)) }
  }

  internal fun onShow() {
    scope.launch { bookHider.show(listOf(ebook().first().bookId)) }
  }

  internal suspend fun onSelect() {
    bookSelectionRequests.select(listOf(ebook().first().bookId))
  }

  internal suspend fun onDelete() {
    val ebook = ebook().first()
    deleteState =
      DeleteBookViewState(
        ids = listOf(ebook.bookId),
        name = ebook.title,
        cover = ebook.toItemViewState().cover,
        fileCount = null,
        deleteCheckBoxChecked = false,
        fileToDelete = fileToDelete(ebook.bookId),
      )
  }

  internal fun onRemoveFromLibrary() {
    scope.launch { freeBooks.removeEbook(uri) }
  }

  internal fun onDeleteCheckBoxCheck(checked: Boolean) {
    deleteState = deleteState?.copy(deleteCheckBoxChecked = checked)
  }

  internal fun onDeleteDismiss() {
    deleteState = null
  }

  internal fun onDeleteConfirm() {
    val state = deleteState ?: return
    deleteState = null
    if (!state.confirmButtonEnabled) return
    scope.launch { bookDeleter.delete(state.ids) }
  }

  internal fun onClose() {
    navigator.remove(Destination.EbookActions(uri))
  }

  private fun update(transform: (Ebook) -> Ebook) {
    scope.launch {
      store.updateData { ebooks ->
        ebooks.map { if (it.uri == uri) transform(it) else it }
      }
    }
  }

  @AssistedFactory
  interface Factory {
    fun create(uri: Uri): EbookActionsViewModel
  }
}

private class LoadedCatalog(val name: String?)

internal data class EbookActionsState(
  val book: BookOverviewItemViewState,
  val category: BookCategory,
  val items: List<BottomSheetItem>,
  val source: BookSource? = null,
  /** The name of the catalog the book came from, while the listener still has it. */
  val catalog: String? = null,
)
