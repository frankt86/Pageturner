package voice.features.freeBooks

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesTo
import java.io.IOException
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import voice.core.analytics.api.Analytics
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.core.data.BookId
import voice.core.freebooks.AudioSeriesCatalog
import voice.core.freebooks.FreeBook
import voice.core.freebooks.FreeBookCatalog
import voice.core.freebooks.FreeBookDetail
import voice.core.freebooks.FreeBookGenre
import voice.core.freebooks.FreeBookLanguage
import voice.core.freebooks.FreeBookLanguageStore
import voice.core.freebooks.FreeBookLibrary
import voice.core.freebooks.analyticsKind
import voice.core.freebooks.ebooks.FreeEbook
import voice.core.freebooks.ebooks.FreeEbookCatalog
import voice.core.freebooks.ebooks.FreeEbookDetail
import voice.core.freebooks.ebooks.FreeEbookLibrary
import voice.core.opds.OpdsCatalogStore
import voice.core.opds.isDefault
import voice.navigation.Destination
import voice.navigation.Navigator
import voice.navigation.Origin

@AssistedInject
class FreeBooksViewModel(
  private val catalog: FreeBookCatalog,
  private val seriesCatalog: AudioSeriesCatalog,
  private val library: FreeBookLibrary,
  private val ebookCatalog: FreeEbookCatalog,
  private val ebookLibrary: FreeEbookLibrary,
  private val languageStore: FreeBookLanguageStore,
  private val catalogStore: OpdsCatalogStore,
  private val navigator: Navigator,
  private val analytics: Analytics,
  private val samplePlayer: SamplePlayer,
  dispatcherProvider: DispatcherProvider,
  @Assisted private val destination: Destination.FreeBooks,
) {

  private val scope = MainScope(dispatcherProvider)

  val query = TextFieldState()

  // product: the screen opens on the audiobooks each time, Pageturner doesn't keep the tab
  private var tab by mutableStateOf(FreeBooksTab.Audiobooks)
  private val trackedTabs = mutableSetOf<FreeBooksTab>()
  private var genre by mutableStateOf<FreeBookGenre?>(null)
  private var shelf by mutableStateOf<Shelf>(Shelf.Loading)
  private var retries by mutableIntStateOf(0)
  private var loadingMore: Job? = null

  private var sheet by mutableStateOf<Sheet?>(null)
  private var loadingDetail: Job? = null
  private var adding = false

  private var searchTracked = false

  @Composable
  internal fun viewState(): FreeBooksViewState {
    val sources = if (destination.entry.withSources) sources() else null
    val language = remember { languageStore.data }.collectAsState(initial = null).value
    // order: a grid with only the header resets the scroll position
    if (language == null || (destination.entry.withSources && sources == null)) {
      return FreeBooksViewState(language = null, content = null, sheet = null, tab = tab)
    }
    val audioInLibrary = remember { library.ids }.collectAsState(initial = emptySet()).value
    val ebooksInLibrary = remember { ebookLibrary.ids }.collectAsState(initial = emptySet()).value
    val inLibrary = InLibrary(audioInLibrary, ebooksInLibrary)
    val sample = remember { samplePlayer.state }.collectAsState().value
    val search = search()
    val tab = tab
    // product: the series have no genres
    val genre = genre.takeIf { tab != FreeBooksTab.Series }
    val request = Request(language, search, genre, tab)
    LaunchedEffect(request, retries) {
      load(request)
    }
    // guard: for one frame after a new language, search or tab, the shelf still holds the old books
    val shown = shelf.takeUnless { it is Shelf.Loaded && it.request != request } ?: Shelf.Loading
    return FreeBooksViewState(
      language = language,
      genre = genre,
      tab = tab,
      sources = sources,
      content =
        when (shown) {
          Shelf.Loading -> FreeBooksContent.Loading
          Shelf.Error -> FreeBooksContent.Error
          is Shelf.Loaded ->
            if (shown.books.isEmpty()) {
              FreeBooksContent.Empty(shown.request.search, shown.request.genre)
            } else {
              FreeBooksContent.Books(
                books = shown.books.map { it.toViewState(inLibrary) },
                more = shown.more,
              )
            }
        },
      sheet =
        sheet?.let { sheet ->
          FreeBookSheetViewState(
            book = sheet.book.toViewState(inLibrary),
            detail =
              when (val detail = sheet.detail) {
                Sheet.Detail.Loading -> FreeBookSheetViewState.Detail.Loading
                Sheet.Detail.Error -> FreeBookSheetViewState.Detail.Error
                is Sheet.Detail.EbookLoaded ->
                  FreeBookSheetViewState.Detail.Ebook(
                    description = detail.detail.description,
                    size = detail.detail.size,
                    adding = detail.adding,
                  )
                is Sheet.Detail.Loaded ->
                  FreeBookSheetViewState.Detail.Loaded(
                    chapterCount = detail.detail.chapters.size,
                    duration = detail.detail.duration,
                    description = detail.detail.description,
                    sample = sample,
                    series = (sheet.book as? ShelfItem.Audio)?.book?.series != null,
                    explicit = detail.detail.explicit,
                  )
              },
            // product: one or two reviews say too little to show
            rating =
              (sheet.book as? ShelfItem.Audio)
                ?.book
                ?.rating
                ?.takeIf { it.reviews >= MIN_REVIEWS }
                ?.average,
          )
        },
    )
  }

  @Composable
  private fun sources(): FreeBookSources? {
    val feeds = library.savedFeeds.collectAsState(initial = null).value
    val catalogs = remember { catalogStore.data }.collectAsState(initial = null).value
    if (feeds == null || catalogs == null) return null
    return when (tab) {
      FreeBooksTab.Audiobooks -> FreeBookSources.None
      FreeBooksTab.Ebooks ->
        FreeBookSources.Catalogs(
          // product: the catalogs that come with the app are one tap further, here are the own ones
          catalogs
            .filterNot { it.isDefault }
            .map { FreeBookSources.Catalog(id = it.id, name = it.name) },
        )
      FreeBooksTab.Series -> FreeBookSources.Feeds(feeds)
    }
  }

  @OptIn(FlowPreview::class)
  @Composable
  private fun search(): String {
    fun typed() = query.text.toString().trim()
    return produceState(initialValue = typed()) {
        // perf: one request for a word, not one for each letter
        snapshotFlow { typed() }.debounce(SEARCH_DEBOUNCE).collect { value = it }
      }
      .value
  }

  private suspend fun load(request: Request) {
    // ux: a listener who comes back to the screen finds the books where they left them
    if ((shelf as? Shelf.Loaded)?.request == request) return
    loadingMore?.cancel()
    shelf = Shelf.Loading
    if (request.search.isNotEmpty() && !searchTracked) {
      searchTracked = true
      analytics.event("free_books_search")
    }
    val page = page(request, 1)
    shelf =
      // guard: a language without a book is a wrong answer, as each language in the list has books
      if (
        page == null || (page.books.isEmpty() && request.search.isEmpty() && request.genre == null)
      ) {
        Shelf.Error
      } else {
        Shelf.Loaded(
          request = request,
          books = page.books,
          page = 1,
          more = if (page.hasMore) FreeBooksContent.More.Available else FreeBooksContent.More.None,
        )
      }
  }

  internal fun onRetry() {
    shelf = Shelf.Loading
    retries++
  }

  internal fun onLoadMore() {
    val loaded = shelf as? Shelf.Loaded ?: return
    if (
      loaded.more != FreeBooksContent.More.Available && loaded.more != FreeBooksContent.More.Failed
    ) {
      return
    }
    shelf = loaded.copy(more = FreeBooksContent.More.Loading)
    loadingMore = scope.launch {
      val page = page(loaded.request, loaded.page + 1)
      shelf =
        if (page == null) {
          loaded.copy(more = FreeBooksContent.More.Failed)
        } else {
          loaded.copy(
            // product: a book that is already on the shelf doesn't come again with another
            // recording. This also drops a book that comes twice, as the order by downloads moves
            // between two requests.
            books = (loaded.books + page.books).distinctBy { it.identifier },
            page = loaded.page + 1,
            more =
              if (page.hasMore) FreeBooksContent.More.Available else FreeBooksContent.More.None,
          )
        }
    }
  }

  internal fun onLanguageSelect(language: FreeBookLanguage) {
    scope.launch {
      if (languageStore.data.first() == language) return@launch
      val _ = languageStore.updateData { language }
      analytics.event("free_books_language", mapOf("language" to language.code))
    }
  }

  private suspend fun page(
    request: Request,
    page: Int,
  ): Page? =
    when (request.tab) {
      FreeBooksTab.Series ->
        if (page > 1) {
          Page(emptyList(), hasMore = false)
        } else {
          seriesCatalog.series(request.language, request.search)?.let { series ->
            Page(series.map(ShelfItem::Audio), hasMore = false)
          }
        }
      FreeBooksTab.Audiobooks ->
        catalog.books(request.language, request.search, page, request.genre)?.let {
          Page(it.books.map(ShelfItem::Audio), it.hasMore)
        }
      FreeBooksTab.Ebooks ->
        ebookCatalog.books(request.language, request.search, page, request.genre)?.let {
          Page(it.books.map(ShelfItem::Text), it.hasMore)
        }
    }

  internal fun onTabSelect(tab: FreeBooksTab) {
    this.tab = tab
    if (tab != FreeBooksTab.Series && trackedTabs.add(tab)) {
      analytics.event("free_books_${tab.name.lowercase()}_tab")
    }
  }

  /** Brings back the tab when the listener returns from a feed or a catalog. */
  internal fun restoreTab(tab: FreeBooksTab) {
    this.tab = tab
  }

  /** Opens the saved feed, or the screen that adds one. */
  internal fun onFeedClick(sourceId: String?) {
    navigator.goTo(Destination.AddRssFeed(Origin.Default, sourceId = sourceId))
  }

  /** Opens the catalog, or the list of all catalogs. */
  internal fun onCatalogClick(catalogId: String?) {
    navigator.goTo(
      if (catalogId == null) Destination.OpdsCatalogs else Destination.OpdsFeed(catalogId),
    )
  }

  internal fun onGenreSelect(genre: FreeBookGenre?) {
    if (this.genre == genre) return
    this.genre = genre
    if (genre != null) {
      analytics.event("free_books_genre", mapOf("genre" to genre.analyticsName))
    }
  }

  internal fun onBookClick(identifier: String) {
    samplePlayer.stop()
    val book = (shelf as? Shelf.Loaded)?.books?.find { it.identifier == identifier } ?: return
    sheet = Sheet(book, Sheet.Detail.Loading)
    loadDetail(book)
  }

  internal fun onDetailRetry() {
    val sheet = sheet ?: return
    this.sheet = sheet.copy(detail = Sheet.Detail.Loading)
    loadDetail(sheet.book)
  }

  private fun loadDetail(item: ShelfItem) {
    loadingDetail?.cancel()
    loadingDetail = scope.launch {
      val detail =
        when (item) {
          is ShelfItem.Audio -> {
            val book = item.book
            val detail =
              if (book.series == null) catalog.detail(book.identifier)
              else seriesCatalog.detail(book)
            detail?.let(Sheet.Detail::Loaded)
          }
          is ShelfItem.Text -> ebookCatalog.detail(item.book)?.let { Sheet.Detail.EbookLoaded(it) }
        }
      sheet = Sheet(item, detail ?: Sheet.Detail.Error)
    }
  }

  internal fun onSheetDismiss() {
    loadingDetail?.cancel()
    samplePlayer.stop()
    sheet = null
  }

  internal fun onSampleClick() {
    val detail = (sheet?.detail as? Sheet.Detail.Loaded)?.detail ?: return
    if (samplePlayer.state.value != SampleState.Stopped) {
      samplePlayer.stop()
      return
    }
    val chapter = detail.chapters.firstOrNull() ?: return
    samplePlayer.play(chapter.url)
    analytics.event("free_book_sample", mapOf("kind" to detail.book.id.analyticsKind))
  }

  // platform: nothing keeps the app alive in the background while a sample plays
  internal fun onStop() {
    samplePlayer.stop()
  }

  internal fun onReadSample() {
    val book = (sheet?.book as? ShelfItem.Text)?.book ?: return
    navigator.goTo(Destination.Website(book.readOnlineUrl))
    analytics.event("free_book_sample", mapOf("kind" to EBOOK_KIND))
  }

  internal fun onAdd() {
    val current = sheet ?: return
    when (val detail = current.detail) {
      is Sheet.Detail.Loaded -> addAudio(detail.detail)
      is Sheet.Detail.EbookLoaded -> addEbook(current, detail)
      Sheet.Detail.Error,
      Sheet.Detail.Loading -> Unit
    }
  }

  private fun addEbook(
    current: Sheet,
    loaded: Sheet.Detail.EbookLoaded,
  ) {
    // guard: a second tap would download the book twice
    if (adding) return
    adding = true
    sheet = current.copy(detail = loaded.copy(adding = EbookAdding.Adding))
    scope.launch {
      val detail = loaded.detail
      val wasInLibrary = detail.book.id in ebookLibrary.ids.first()
      val added =
        try {
          val _ = ebookLibrary.add(detail)
          true
        } catch (_: IOException) {
          false
        }
      adding = false
      // ux: a listener who closed the sheet during the download stays on the free books
      val open = sheet?.book == current.book
      if (!added) {
        if (open) sheet = current.copy(detail = loaded.copy(adding = EbookAdding.Failed))
        return@launch
      }
      if (!wasInLibrary) {
        analytics.event(
          "free_book_add",
          mapOf("count" to ebookLibrary.ids.first().size.toString(), "kind" to EBOOK_KIND),
        )
      }
      if (open) {
        sheet = null
        leave()
      }
    }
  }

  private fun addAudio(detail: FreeBookDetail) {
    // guard: a second tap would count the book twice
    if (adding) return
    adding = true
    samplePlayer.stop()
    scope.launch {
      if (detail.book.id !in library.ids.first()) {
        val id = library.add(detail)
        analytics.event(
          "free_book_add",
          mapOf("count" to library.ids.first().size.toString(), "kind" to id.analyticsKind),
        )
      }
      sheet = null
      adding = false
      leave()
    }
  }

  private fun leave() {
    when (destination.origin) {
      Origin.Default -> navigator.setRoot(Destination.BookOverview)
      Origin.Onboarding -> navigator.goTo(Destination.OnboardingCompletion)
    }
  }

  internal fun onBack() {
    samplePlayer.stop()
    navigator.goBack()
  }

  @AssistedFactory
  interface Factory {
    fun create(destination: Destination.FreeBooks): FreeBooksViewModel

    @ContributesTo(AppScope::class)
    interface Provider {
      val freeBooksViewModelFactory: Factory
    }
  }
}

private val SEARCH_DEBOUNCE = 400.milliseconds
private const val MIN_REVIEWS = 3
private const val EBOOK_KIND = "ebook"

private data class Request(
  val language: FreeBookLanguage,
  val search: String,
  val genre: FreeBookGenre?,
  val tab: FreeBooksTab,
)

private class Page(
  val books: List<ShelfItem>,
  val hasMore: Boolean,
)

private sealed interface ShelfItem {

  val identifier: String

  data class Audio(val book: FreeBook) : ShelfItem {
    override val identifier: String
      get() = book.identifier
  }

  data class Text(val book: FreeEbook) : ShelfItem {
    override val identifier: String
      get() = book.id
  }
}

private class InLibrary(
  val audio: Set<BookId>,
  val ebooks: Set<String>,
)

private sealed interface Shelf {

  data object Loading : Shelf

  data object Error : Shelf

  data class Loaded(
    val request: Request,
    val books: List<ShelfItem>,
    val page: Int,
    val more: FreeBooksContent.More,
  ) : Shelf
}

private data class Sheet(
  val book: ShelfItem,
  val detail: Detail,
) {

  sealed interface Detail {

    data object Loading : Detail

    data object Error : Detail

    data class Loaded(val detail: FreeBookDetail) : Detail

    data class EbookLoaded(
      val detail: FreeEbookDetail,
      val adding: EbookAdding = EbookAdding.Idle,
    ) : Detail
  }
}

private fun ShelfItem.toViewState(inLibrary: InLibrary) =
  when (this) {
    is ShelfItem.Audio ->
      FreeBookViewState(
        identifier = identifier,
        title = book.title,
        author = book.author,
        cover = book.coverUrl,
        inLibrary = book.id in inLibrary.audio,
      )
    is ShelfItem.Text ->
      FreeBookViewState(
        identifier = identifier,
        title = book.title,
        author = book.author,
        cover = book.coverUrl,
        inLibrary = book.id in inLibrary.ebooks,
      )
  }
