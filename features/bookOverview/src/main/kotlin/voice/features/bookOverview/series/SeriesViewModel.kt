package voice.features.bookOverview.series

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesTo
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.core.data.BookCategory
import voice.core.data.BookId
import voice.core.data.Ebook
import voice.core.data.category
import voice.core.data.repo.BookRepository
import voice.core.data.rssFeedId
import voice.core.data.store.CurrentBookStore
import voice.core.data.store.EbooksStore
import voice.core.freebooks.FreeBookLibrary
import voice.core.playback.PlayerController
import voice.core.playback.playstate.PlayStateManager
import voice.features.bookOverview.freeBooks.EbookCatalogSources
import voice.features.bookOverview.overview.CurrentBook
import voice.features.bookOverview.overview.LibraryBook
import voice.features.bookOverview.overview.Series
import voice.features.bookOverview.overview.bookId
import voice.features.bookOverview.overview.inSeries
import voice.features.bookOverview.overview.liveBook
import voice.features.bookOverview.overview.series
import voice.features.bookOverview.overview.toItemViewState
import voice.navigation.Destination
import voice.navigation.Navigator

@AssistedInject
class SeriesViewModel(
  private val repo: BookRepository,
  private val ebooksStore: EbooksStore,
  private val navigator: Navigator,
  private val playerController: PlayerController,
  private val currentBookStore: CurrentBookStore,
  private val playStateManager: PlayStateManager,
  private val freeBookLibrary: FreeBookLibrary,
  private val ebookCatalogs: EbookCatalogSources,
  dispatcherProvider: DispatcherProvider,
  @Assisted private val name: String,
) {

  private val scope = MainScope(dispatcherProvider)

  @Composable
  internal fun viewState(): SeriesViewState? {
    val books = remember { repo.flow() }.collectAsState(initial = null).value
    // hidden ones too, like the audiobooks
    val ebooks = remember {
      ebooksStore.data.map { ebooks -> ebooks.filter { it.available } }
    }
      .collectAsState(initial = null)
      .value
    if (books == null || ebooks == null) return null
    // the button would say Continue for a moment before it says Pause
    val currentBookId =
      (remember { currentBookStore.data.map(::CurrentBook) }.collectAsState(initial = null).value
          ?: return null)
        .id
    val playState = remember { playStateManager.playStateFlow }.collectAsState().value
    val series =
      remember(books, ebooks) {
        (books.map(LibraryBook::Audiobook) + ebooks.map(LibraryBook::Ebook))
          .inSeries(name)
          .series()
          .singleOrNull()
      }
    LaunchedEffect(series == null) {
      if (series == null) {
        navigator.remove(Destination.Series(name))
      }
    }
    if (series == null) return null
    val feeds =
      remember { freeBookLibrary.rssSources }.collectAsState(initial = null).value ?: return null
    val catalogs =
      remember { ebookCatalogs.sources }.collectAsState(initial = null).value ?: return null
    val feed = remember(series, feeds, catalogs) { series.feed(feeds, catalogs) }
    val live =
      series.books.liveBook(currentBookId, playerController) {
        (it as? LibraryBook.Audiobook)?.book
      }
    // perf: only a change of category affects the covers, finished count or action
    val header =
      remember(series, live?.index, live?.book?.category) {
        if (live == null || live.book.category == series.books[live.index].category) series
        else
          Series(
            series.key,
            series.name,
            live.replaceIn(series.books, LibraryBook.Audiobook(live.book)),
          )
      }
    val playingId = (playState as? PlayStateManager.PlayState.Playing)?.bookId
    val action =
      remember(header, playingId) {
        val playingBook = header.books.find { it.id == playingId }
        (playingBook ?: header.inProgress ?: header.firstUnfinished)?.let { book ->
          SeriesViewState.Action(
            bookId = book.id,
            part = book.seriesPart,
            continues = book.category == BookCategory.CURRENT,
            playing = book.id == playingId,
            ebook = book is LibraryBook.Ebook,
          )
        }
      }
    fun LibraryBook.row() =
      SeriesViewState.Book(
        // ux: the header names the author already
        book =
          toItemViewState().let {
            if (it.author == series.author) it.copy(author = null) else it
          },
        part = seriesPart,
        finished = category == BookCategory.FINISHED,
        current = id == currentBookId,
        playing = id == playingId,
      )
    val stored =
      remember(series, currentBookId, playingId) {
        series.books.map { it.row() }
      }
    return SeriesViewState(
      key = series.key,
      name = series.name,
      author = series.author,
      feed = feed,
      covers = header.covers,
      bookCount = series.books.size,
      finishedCount = header.finishedCount,
      action = action,
      books = live?.replaceIn(stored, LibraryBook.Audiobook(live.book).row()) ?: stored,
    )
  }

  internal fun onActionClick(id: BookId) {
    scope.launch {
      val ebook = ebook(id)
      if (ebook != null) {
        navigator.goTo(Destination.Reader(ebook.uri))
      } else {
        playerController.playPause(id)
      }
    }
  }

  internal fun onBookClick(id: BookId) {
    scope.launch {
      val ebook = ebook(id)
      navigator.goTo(if (ebook != null) Destination.Reader(ebook.uri) else Destination.Playback(id))
    }
  }

  internal fun onBookLongClick(id: BookId) {
    scope.launch {
      val ebook = ebook(id)
      navigator.goTo(
        if (ebook != null) Destination.EbookActions(ebook.uri) else Destination.BookActions(id),
      )
    }
  }

  private suspend fun ebook(id: BookId): Ebook? =
    ebooksStore.data.first().firstOrNull { it.bookId == id }

  internal fun onAuthorClick(author: String) {
    navigator.goTo(Destination.Author(author))
  }

  internal fun onMoreClick() {
    navigator.goTo(Destination.SeriesActions(name))
  }

  internal fun onFeedClick(feedId: String) {
    scope.launch { navigator.goTo(ebookCatalogs.destination(feedId)) }
  }

  internal fun onCloseClick() {
    navigator.goBack()
  }

  @AssistedFactory
  interface Factory {
    fun create(name: String): SeriesViewModel

    @ContributesTo(AppScope::class)
    interface Provider {
      val seriesViewModelFactory: Factory
    }
  }
}

// product: only when all books of the series come from one feed or catalog, as it can have more
private fun Series.feed(
  feeds: Map<String, String>,
  catalogs: Map<String, String>,
): SeriesViewState.Feed? {
  val id =
    books
      .map { book ->
        when (book) {
          is LibraryBook.Audiobook -> book.id.rssFeedId
          is LibraryBook.Ebook -> book.ebook.opdsSource?.catalogId
        }
      }
      .distinct()
      .singleOrNull() ?: return null
  feeds[id]?.let {
    return SeriesViewState.Feed(id, it)
  }
  return catalogs[id]?.let { SeriesViewState.Feed(id, it, catalog = true) }
}
