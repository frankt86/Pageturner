package voice.features.bookOverview.overview

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.core.data.Book
import voice.core.data.BookCategory
import voice.core.data.BookId
import voice.core.data.Ebook
import voice.core.data.category
import voice.core.data.folders.AudiobookFolders
import voice.core.data.folders.FolderType
import voice.core.data.repo.BookRepository
import voice.core.data.store.CurrentBookStore
import voice.core.data.store.EbooksStore
import voice.core.documentfile.nameWithoutExtension
import voice.core.freebooks.FreeBookLibrary
import voice.core.freebooks.RssAddition
import voice.core.freebooks.RssAdditions
import voice.core.freebooks.ShowDiscoverStore
import voice.core.kioskmode.DemoAudiobook
import voice.core.kioskmode.KioskModeDemoData
import voice.core.kioskmode.KioskModeFeatureFlag
import voice.core.logging.api.Logger
import voice.core.playback.EbookPlayback
import voice.core.playback.LivePlaybackState
import voice.core.playback.PlayerController
import voice.core.playback.overlay
import voice.core.playback.playstate.PlayStateManager
import voice.core.scanner.DeviceHasStoragePermissionBug
import voice.core.scanner.MediaScanTrigger
import voice.core.ui.GridCount
import voice.core.ui.GridMode
import voice.core.ui.GridModeStore
import voice.features.bookOverview.deleteBook.BookDeleter
import voice.features.bookOverview.deleteBook.DeleteBookViewState
import voice.features.bookOverview.di.BookOverviewScope
import voice.features.bookOverview.editBook.toNameSuggestions
import voice.features.bookOverview.freeBooks.LibraryFreeBooks
import voice.features.bookOverview.freeBooks.RemovedFreeBook
import voice.features.bookOverview.hideBook.BookHider
import voice.features.bookOverview.hideBook.HiddenBooks
import voice.features.bookOverview.select.BookField
import voice.features.bookOverview.select.BookSelectionRequests
import voice.features.bookOverview.select.BooksEdited
import voice.features.bookOverview.select.SelectedBooksEditor
import voice.features.bookOverview.select.SelectionEditViewState
import voice.features.bookOverview.select.SelectionViewState
import voice.features.bookOverview.select.of
import voice.features.bookOverview.stats.WeekListening
import voice.navigation.Destination
import voice.navigation.Navigator
import voice.navigation.Origin

@SingleIn(BookOverviewScope::class)
@Inject
class BookOverviewViewModel(
  private val repo: BookRepository,
  private val mediaScanner: MediaScanTrigger,
  private val playStateManager: PlayStateManager,
  private val playerController: PlayerController,
  private val ebookPlayback: EbookPlayback,
  private val currentBookStoreDataStore: CurrentBookStore,
  private val gridModeStore: GridModeStore,
  private val ebooksStore: EbooksStore,
  private val gridCount: GridCount,
  private val navigator: Navigator,
  private val deviceHasStoragePermissionBug: DeviceHasStoragePermissionBug,
  private val kioskModeFeatureFlag: KioskModeFeatureFlag,
  private val dispatcherProvider: DispatcherProvider,
  private val audiobookFolders: AudiobookFolders,
  private val emptyLibraryTracker: EmptyLibraryTracker,
  private val showHiddenBooksStore: ShowHiddenBooksStore,
  private val libraryGroupingStore: LibraryGroupingStore,
  private val hiddenSourcesStore: HiddenSourcesStore,
  private val bookHider: BookHider,
  private val bookSelectionRequests: BookSelectionRequests,
  private val selectedBooksEditor: SelectedBooksEditor,
  private val bookDeleter: BookDeleter,
  private val weekListening: WeekListening,
  private val freeBooks: LibraryFreeBooks,
  private val freeBookLibrary: FreeBookLibrary,
  rssAdditions: RssAdditions,
  private val showDiscoverStore: ShowDiscoverStore,
) {

  private val scope = MainScope(dispatcherProvider)
  private var selection by mutableStateOf<Set<BookId>?>(null)
  private var selectionEdit by mutableStateOf<SelectionEditViewState?>(null)
  private var selectionDelete by mutableStateOf<DeleteBookViewState?>(null)

  private var shownBookIds: Set<BookId> = emptySet()

  internal val hiddenBooks: Flow<HiddenBooks>
    get() = bookHider.hidden

  internal val removedFreeBooks: Flow<RemovedFreeBook>
    get() = freeBooks.removed

  internal val addedBooks = rssAdditions.additions

  internal val selectionRequests: Flow<List<BookId>>
    get() = bookSelectionRequests.requests

  internal val booksEdited: SharedFlow<BooksEdited>
    field = MutableSharedFlow<BooksEdited>(extraBufferCapacity = 1)

  fun attach() {
    mediaScanner.scan()
  }

  @Composable
  internal fun state(): BookOverviewViewState {
    val kioskMode = remember { kioskModeFeatureFlag.get() }
    if (kioskMode) return kioskModeState()

    val playState = remember {
      playStateManager.playStateFlow
    }
      .collectAsState(initial = PlayStateManager.PlayState.Paused)
      .value
    val hasStoragePermissionBug = remember {
      deviceHasStoragePermissionBug.hasBug
    }
      .collectAsState()
      .value
    // ux: Everything shown on the first frame stays loading until known, so the library never shows
    // a half loaded state (e.g. no hero card, or top bar icons that disappear again).
    val library = remember { library() }.collectAsStateWithLifecycle(initialValue = null).value
    val currentBook = remember {
      currentBookStoreDataStore.data.map(::CurrentBook)
    }
      .collectAsState(initial = null)
      .value
    val scannerActive = remember {
      mediaScanner.scannerActive
    }
      .collectAsState(initial = false)
      .value
    val gridMode = remember { gridModeStore.data }.collectAsState(initial = null).value
    val hasFolders = remember {
      audiobookFolders.all().map { folders -> folders.values.any { it.isNotEmpty() } }
    }
      .collectAsState(initial = null)
      .value
    val showDiscover = remember { showDiscoverStore.data }.collectAsState(initial = null).value
    val hasFoldersWithoutAccess = remember {
      audiobookFolders.withoutAccess().map { folders -> folders.values.any { it.isNotEmpty() } }
    }
      .collectAsState(initial = null)
      .value
    val showHiddenBooks = remember {
      showHiddenBooksStore.data
    }
      .collectAsState(initial = null)
      .value
    val grouping = remember { libraryGroupingStore.data }.collectAsState(initial = null).value
    // ux: not loaded yet shows like no time, so the library doesn't wait for it
    val listenedThisWeek = remember {
      weekListening.listened()
    }
      .collectAsState(initial = null)
      .value
    val readAloud = remember {
      ebookPlayback.state
        .map { state -> state?.let { ReadAloudViewState(BookId(it.book), it.playing) } }
        .distinctUntilChanged()
    }
      .collectAsState(initial = null)
      .value
    if (
      library == null ||
        currentBook == null ||
        gridMode == null ||
        hasFolders == null ||
        showDiscover == null ||
        hasFoldersWithoutAccess == null ||
        showHiddenBooks == null ||
        grouping == null
    ) {
      return BookOverviewViewState.Loading
    }
    val hiddenBookCount =
      library.shownBooks.count { it.custom.hidden } + library.shownEbooks.count { it.hidden }
    val books =
      remember(library, showHiddenBooks) {
        library.shownBooks.filter { showHiddenBooks || !it.custom.hidden }
      }
    val ebooks =
      remember(library, showHiddenBooks) {
        library.shownEbooks.filter { showHiddenBooks || !it.hidden }
      }
    // guard: a deleted book can stay the current one
    val currentBookId = currentBook.id?.takeIf { id -> books.any { it.id == id } }
    val heroBookId = heroBookId(books, ebooks, currentBookId)
    val bookIds = remember(books, ebooks) { books.map { it.id }.toSet() + ebooks.map { it.bookId } }
    SideEffect { shownBookIds = bookIds }
    // product: books that leave the library, like hidden ones, leave the selection too, so they
    // don't come back selected
    val selected = selection?.intersect(bookIds)?.takeIf { it.isNotEmpty() }
    LaunchedEffect(bookIds, selection) {
      selection = selection?.intersect(bookIds)?.takeIf { it.isNotEmpty() }
    }

    // with every book hidden, the folders still have books, so there's nothing to add
    val showEmptyLibrary =
      !hasStoragePermissionBug &&
        !scannerActive &&
        library.books.isEmpty() &&
        library.ebooks.isEmpty()
    LaunchedEffect(showEmptyLibrary) {
      if (showEmptyLibrary) emptyLibraryTracker.track()
    }
    // product: with a folder, the listener has books of their own to look for first
    val showFreeBooksStart = showEmptyLibrary && !hasFolders

    val layoutMode =
      when (gridMode) {
        GridMode.LIST -> BookOverviewLayoutMode.List
        GridMode.GRID -> BookOverviewLayoutMode.Grid
        GridMode.FOLLOW_DEVICE ->
          if (gridCount.useGridAsDefault()) {
            BookOverviewLayoutMode.Grid
          } else {
            BookOverviewLayoutMode.List
          }
      }

    val livePlaybackState: State<LivePlaybackState?> =
      if (currentBookId != null) {
        remember(currentBookId) {
            playerController.livePlaybackStateFlow(currentBookId)
          }
          .collectAsStateWithLifecycle(null)
      } else {
        remember { mutableStateOf(null) }
      }

    @Composable
    fun Book.itemState() =
      itemViewState(
        currentBookId = currentBookId,
        livePlaybackState = { livePlaybackState.value },
      )

    // from all books, so the library offers the same book as the player, also once the completed
    // book is hidden
    val upNext =
      remember(library, currentBook.id, playState) {
        upNext(library.books, library.ebooks, currentBook.id, playState)
      }
    val heroId = upNext?.id ?: heroBookId
    val entries =
      remember(books, ebooks, library.books, library.ebooks, heroId) {
        // the Continue card shows it
        libraryEntries(books, ebooks, library.books, library.ebooks).mapValues { (_, entries) ->
          entries.filterNot { it is LibraryEntry.Single && it.book.id == heroId }
        }
      }
    val authors =
      remember(entries, grouping) {
        if (grouping == LibraryGrouping.Author) entries.groupedByAuthor() else emptyMap()
      }
    val ebookStates =
      remember(ebooks) { ebooks.associate { it.bookId to mutableStateOf(it.toItemViewState()) } }

    @Composable
    fun LibraryEntry.item(): LibraryItem =
      when (this) {
        is LibraryEntry.Single ->
          when (val libraryBook = book) {
            is LibraryBook.Audiobook ->
              LibraryItem.Book(libraryBook.id, libraryBook.book.itemState())
            is LibraryBook.Ebook ->
              LibraryItem.Book(libraryBook.id, ebookStates.getValue(libraryBook.id))
          }
        is LibraryEntry.Stack -> LibraryItem.Series(series.toStackViewState())
      }

    val inProgressCount =
      remember(books, ebooks) {
        books.count { it.category == BookCategory.CURRENT } +
          ebooks.count { it.category == BookCategory.CURRENT }
      }
    return BookOverviewViewState(
      layoutMode = layoutMode,
      sections =
        entries
          .mapValues { (category, entries) ->
            val authorGroups = authors[category]
            authorGroups?.map { LibraryItem.Author(it.toEntryViewState(category)) }
              ?: entries.map { it.item() }
          }
          .filterValues { it.isNotEmpty() },
      hero =
        when (upNext) {
          is LibraryBook.Audiobook -> upNext.book.itemState()
          is LibraryBook.Ebook ->
            ebookStates[upNext.id] ?: rememberUpdatedState(upNext.ebook.toItemViewState())
          null ->
            when (heroBookId) {
              null -> null
              currentBookId -> books.find { it.id == heroBookId }?.itemState()
              else -> ebookStates[heroBookId]
            }
        },
      upNext = upNext != null,
      inProgressCount = inProgressCount,
      currentBookId = currentBookId,
      playButtonState =
        if (playState is PlayStateManager.PlayState.Playing) {
            BookOverviewViewState.PlayButtonState.Playing
          } else {
            BookOverviewViewState.PlayButtonState.Paused
          }
          .takeIf { currentBookId != null || upNext is LibraryBook.Audiobook },
      readAloud = readAloud,
      showEmptyLibrary = showEmptyLibrary,
      showFreeBooksStart = showFreeBooksStart,
      showSearchIcon = library.books.isNotEmpty() || library.ebooks.isNotEmpty(),
      showFilterIcon = library.books.isNotEmpty() || library.ebooks.isNotEmpty(),
      isLoading = scannerActive,
      showStoragePermissionBugCard = hasStoragePermissionBug,
      showFolderAccessBadge = hasFoldersWithoutAccess,
      hiddenBookCount = hiddenBookCount,
      showHiddenBooks = showHiddenBooks,
      sources = library.sources,
      grouping = grouping,
      selection =
        selected?.let { ids ->
          SelectionViewState(
            ids = ids,
            allSelected = ids.size == bookIds.size,
            allHidden =
              books.all { it.id !in ids || it.custom.hidden } &&
                ebooks.all { it.bookId !in ids || it.hidden },
          )
        },
      selectionEdit = selectionEdit,
      selectionDelete = selectionDelete,
      heroBookId = heroId,
      listenedThisWeek = listenedThisWeek,
      showDiscover = showDiscover,
    )
  }

  private fun library(): Flow<SourcedLibrary> {
    return combine(
        repo.flow(),
        ebooksStore.data.map { ebooks -> ebooks.filter { it.available } },
        sources(),
        hiddenSourcesStore.data,
      ) { books, ebooks, sources, storedHidden ->
        if (sources.size < 2) {
          return@combine SourcedLibrary(books, books, ebooks, ebooks, emptyList())
        }
        val folders = sources.mapNotNull { (source) ->
          (source as? LibrarySource.Folder)?.uri?.toUri()
        }
        val sourceOf = books.associate { it.id to it.source(folders) }
        // product: a book whose source has no chip, like one from a removed library, always shows
        val hidden =
          sources.map { (source) -> source }.filterTo(mutableSetOf()) { it in storedHidden }
        SourcedLibrary(
          books = books,
          shownBooks = books.filter { sourceOf[it.id] !in hidden },
          ebooks = ebooks,
          // an ebook from a catalog that lives in the app's storage has no folder, so it shows
          shownEbooks = ebooks.filter { it.source(folders) !in hidden },
          sources =
            sources.map { (source, name) ->
              LibrarySourceViewState(
                source = source,
                name = name,
                shown = source !in hidden,
              )
            },
        )
      }
      .flowOn(dispatcherProvider.io)
  }

  private fun sources(): Flow<List<Pair<LibrarySource, String>>> {
    return combine(audiobookFolders.all(), freeBookLibrary.rssSources) { folders, feeds ->
      // a book that is a folder or a file of its own can be hidden on its own
      val sourceFolders =
        listOf(FolderType.Root, FolderType.Author, FolderType.Auto).flatMap {
          folders[it].orEmpty()
        }
      sourceFolders
        .map { LibrarySource.Folder(it.uri.toString()) to it.documentFile.nameWithoutExtension() }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.second }) +
        feeds.map { (id, name) -> LibrarySource.RssFeed(id) to name }
    }
  }

  private fun kioskModeState(): BookOverviewViewState {
    return BookOverviewViewState(
      layoutMode = BookOverviewLayoutMode.List,
      sections =
        mapOf(
          BookCategory.CURRENT to
            KioskModeDemoData.demoAudiobooks
              .filter { it.id != KioskModeDemoData.currentlyPlaying.id }
              .map { book -> LibraryItem.Book(book.id, mutableStateOf(book.toItemViewState())) },
        ),
      hero = mutableStateOf(KioskModeDemoData.currentlyPlaying.toItemViewState()),
      inProgressCount = KioskModeDemoData.demoAudiobooks.size,
      currentBookId = KioskModeDemoData.currentlyPlaying.id,
      playButtonState = BookOverviewViewState.PlayButtonState.Paused,
      showEmptyLibrary = false,
      showSearchIcon = true,
      isLoading = false,
      showStoragePermissionBugCard = false,
      showFolderAccessBadge = false,
    )
  }

  fun onSettingsClick() {
    navigator.goTo(Destination.Settings)
  }

  fun onReadLogClick() {
    navigator.goTo(Destination.ReadLog)
  }

  fun onListeningClick() {
    navigator.goTo(Destination.ListeningStats)
  }

  fun onSearchClick() {
    navigator.goTo(Destination.LibrarySearch)
  }

  fun onBookClick(id: BookId) {
    scope.launch {
      val ebook = ebooksStore.data.first().firstOrNull { it.bookId == id }
      navigator.goTo(if (ebook != null) Destination.Reader(ebook.uri) else Destination.Playback(id))
    }
  }

  internal fun onOpenAddition(added: RssAddition) {
    val series = added.series
    if (series != null) onSeriesClick(series) else onBookClick(added.bookId)
  }

  fun onBookLongClick(id: BookId) {
    scope.launch {
      val ebook = ebooksStore.data.first().firstOrNull { it.bookId == id }
      navigator.goTo(
        if (ebook != null) Destination.EbookActions(ebook.uri) else Destination.BookActions(id),
      )
    }
  }

  fun onSeriesClick(name: String) {
    navigator.goTo(Destination.Series(name))
  }

  fun onSeriesLongClick(name: String) {
    navigator.goTo(Destination.SeriesActions(name))
  }

  fun onAuthorClick(name: String?) {
    navigator.goTo(Destination.Author(name))
  }

  fun onAuthorLongClick(author: AuthorEntryViewState) {
    navigator.goTo(Destination.AuthorActions(author.name, author.bookIds))
  }

  fun onGroupingChange(grouping: LibraryGrouping) {
    scope.launch {
      libraryGroupingStore.updateData { grouping }
    }
  }

  fun onShowHiddenBooksChange(show: Boolean) {
    scope.launch {
      showHiddenBooksStore.updateData { show }
    }
  }

  fun onSourceChange(
    source: LibrarySource,
    show: Boolean,
  ) {
    scope.launch {
      hiddenSourcesStore.updateData { hidden -> if (show) hidden - source else hidden + source }
    }
  }

  internal fun onUndoHide(ids: List<BookId>) {
    scope.launch {
      bookHider.show(ids)
    }
  }

  internal fun onSelectionStart(ids: List<BookId>) {
    selection = ids.toSet()
  }

  internal fun onSelectionToggle(ids: List<BookId>) {
    val selected = selectedIds()
    val toggled = if (selected.containsAll(ids)) selected - ids.toSet() else selected + ids
    selection = toggled.takeIf { it.isNotEmpty() }
  }

  internal fun onSelectAll() {
    // guard: the top bar still takes taps while it fades out
    if (selection != null) selection = shownBookIds
  }

  internal fun onSelectionClose() {
    selection = null
  }

  internal fun onSelectionHide() {
    val ids = selectedIds().toList()
    selection = null
    scope.launch {
      bookHider.hide(ids)
    }
  }

  internal fun onSelectionShow() {
    val ids = selectedIds().toList()
    selection = null
    scope.launch {
      bookHider.show(ids)
    }
  }

  internal fun onSelectionDelete() {
    val ids = selectedIds().toList()
    if (ids.isEmpty()) return
    selectionDelete =
      DeleteBookViewState(
        ids = ids,
        name = null,
        cover = null,
        fileCount = null,
        deleteCheckBoxChecked = false,
        fileToDelete = null,
        bookCount = ids.size,
      )
  }

  internal fun onSelectionDeleteCheckBoxCheck(checked: Boolean) {
    selectionDelete = selectionDelete?.copy(deleteCheckBoxChecked = checked)
  }

  internal fun onSelectionDeleteDismiss() {
    selectionDelete = null
  }

  internal fun onSelectionDeleteConfirm() {
    val delete = selectionDelete ?: return
    selectionDelete = null
    if (!delete.confirmButtonEnabled) return
    selection = null
    scope.launch { bookDeleter.delete(delete.ids) }
  }

  internal fun onSelectionEdit(field: BookField) {
    scope.launch {
      val books = allLibraryBooks(repo, ebooksStore)
      // while the books load, a second tap or an action that ends selecting can come in
      val ids = selectedIds()
      if (ids.isEmpty() || selectionEdit != null) return@launch
      val selectedBooks = books.filter { it.id in ids }
      selectionEdit =
        SelectionEditViewState(
          field = field,
          ids = selectedBooks.mapTo(mutableSetOf()) { it.id },
          // product: a value all of them share is likely what the listener wants to fix
          value = selectedBooks.map { field.of(it) }.distinct().singleOrNull().orEmpty(),
          suggestions = books.map { field.of(it) }.toNameSuggestions(),
        )
    }
  }

  internal fun onSelectionEditSave(value: String) {
    val edit = selectionEdit?.takeUnless { it.saving || it.saved } ?: return
    selectionEdit = edit.copy(saving = true)
    scope.launch {
      val edited = selectedBooksEditor.set(edit.field, edit.ids, value)
      selection = null
      selectionEdit = selectionEdit?.copy(saving = false, saved = true)
      Logger.d("Set the ${edit.field} of ${edited.count} books")
      booksEdited.emit(edited)
    }
  }

  internal fun onSelectionEditDismiss() {
    selectionEdit = null
  }

  internal fun onUndoEdit(edited: BooksEdited) {
    scope.launch {
      val _ = selectedBooksEditor.undo(edited)
    }
  }

  private fun selectedIds(): Set<BookId> = selection.orEmpty() intersect shownBookIds

  internal fun onPlayClick(id: BookId) {
    val ebook = ebookPlayback.state.value
    if (ebook != null && BookId(ebook.book) == id) {
      if (ebook.playing) ebookPlayback.pause() else ebookPlayback.play()
      return
    }
    playerController.playPause(id)
  }

  fun onShowFoldersClick() {
    navigator.goTo(Destination.FolderPicker)
  }

  fun onChooseFolderClick() {
    navigator.goTo(Destination.AddContent(Origin.Default))
  }

  fun onDiscoverClick() {
    if (showDiscoverStore.value) {
      navigator.goTo(Destination.FreeBooks(Origin.Default, Destination.FreeBooks.Entry.Tab))
    }
  }

  fun onFindFreeBooksClick() {
    freeBooks.open()
  }

  internal fun onUndoRemove(id: BookId) {
    scope.launch {
      freeBooks.restore(id)
    }
  }

  fun onPermissionBugCardClick() {
    if (Build.VERSION.SDK_INT >= 30) {
      navigator.goTo(
        Destination.Activity(
          Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
            .setData("package:com.android.externalstorage".toUri()),
        ),
      )
    }
  }
}

@Composable
private fun Book.itemViewState(
  currentBookId: BookId?,
  livePlaybackState: () -> LivePlaybackState?,
): State<BookOverviewItemViewState> {
  if (id != currentBookId) {
    return rememberUpdatedState(toItemViewState())
  }
  val currentPlaybackState by rememberUpdatedState(livePlaybackState)
  return remember(this, currentBookId) {
    derivedStateOf {
      val livePlayback = currentPlaybackState()
      if (livePlayback != null) {
          overlay(livePlayback)
        } else {
          this
        }
        .toItemViewState()
    }
  }
}

private fun heroBookId(
  books: List<Book>,
  ebooks: List<Ebook>,
  currentBookId: BookId?,
): BookId? {
  val ebook =
    ebooks.filter { it.category == BookCategory.CURRENT }.maxByOrNull { it.lastOpened }
      ?: return currentBookId
  val playedAt =
    books.firstOrNull { it.id == currentBookId }?.content?.lastPlayedAt?.toEpochMilliseconds() ?: 0L
  return if (ebook.lastOpened > playedAt) ebook.bookId else currentBookId
}

// the next book of a series, audiobook or ebook, once the book last listened to or read is
// completed
private fun upNext(
  books: List<Book>,
  ebooks: List<Ebook>,
  currentBookId: BookId?,
  playState: PlayStateManager.PlayState,
): LibraryBook? {
  val audiobook = books.find { it.id == currentBookId }
  val ebook = ebooks.filter { it.lastOpened != 0L }.maxByOrNull { it.lastOpened }
  val playedAt = audiobook?.content?.lastPlayedAt?.toEpochMilliseconds() ?: 0L
  val last =
    if (ebook != null && ebook.lastOpened > playedAt) {
      LibraryBook.Ebook(ebook)
    } else {
      audiobook?.let(LibraryBook::Audiobook) ?: return null
    }
  // a book counts as completed in its last seconds, and a pause there would rewind it
  if (
    last.category != BookCategory.FINISHED ||
      playState == PlayStateManager.PlayState.Playing(last.id)
  ) {
    return null
  }
  return (books.map(LibraryBook::Audiobook) + ebooks.map(LibraryBook::Ebook)).nextInSeries(last)
}

private fun DemoAudiobook.toItemViewState() =
  BookOverviewItemViewState(
    name = title,
    author = author,
    cover = coverUrl,
    progress = progress / 100F,
    id = id,
    time = BookTime.Remaining(remaining),
  )

private class SourcedLibrary(
  val books: List<Book>,
  val shownBooks: List<Book>,
  val ebooks: List<Ebook>,
  val shownEbooks: List<Ebook>,
  val sources: List<LibrarySourceViewState>,
)

/** guard: Distinguishes "no current book" from "not loaded yet". */
internal data class CurrentBook(val id: BookId?)
