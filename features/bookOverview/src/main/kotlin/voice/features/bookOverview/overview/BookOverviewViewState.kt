package voice.features.bookOverview.overview

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import kotlin.time.Duration
import voice.core.data.BookCategory
import voice.core.data.BookId
import voice.features.bookOverview.deleteBook.DeleteBookViewState
import voice.features.bookOverview.select.SelectionEditViewState
import voice.features.bookOverview.select.SelectionViewState

@Immutable
data class BookOverviewViewState(
  val sections: Map<BookCategory, List<LibraryItem>>,
  val hero: State<BookOverviewItemViewState>?,
  val inProgressCount: Int,
  val currentBookId: BookId?,
  val layoutMode: BookOverviewLayoutMode,
  val playButtonState: PlayButtonState?,
  val readAloud: ReadAloudViewState? = null,
  val showEmptyLibrary: Boolean,
  val showFreeBooksStart: Boolean = false,
  val showFindMoreFreeBooks: Boolean = false,
  val showSearchIcon: Boolean,
  val isLoading: Boolean,
  val showStoragePermissionBugCard: Boolean,
  val showFolderAccessBadge: Boolean,
  val hiddenBookCount: Int = 0,
  val showHiddenBooks: Boolean = false,
  val sources: List<LibrarySourceViewState> = emptyList(),
  val grouping: LibraryGrouping = LibraryGrouping.Series,
  val showFilterIcon: Boolean = false,
  val selection: SelectionViewState? = null,
  val selectionEdit: SelectionEditViewState? = null,
  val selectionDelete: DeleteBookViewState? = null,
  /**
   * The book in the Continue card: the current audiobook, an ebook read since it was played, or the
   * next book of a series once one of them is completed.
   */
  val heroBookId: BookId? = currentBookId,
  val upNext: Boolean = false,
  val listenedThisWeek: Duration? = null,
) {

  // product: a switch only shows once it has something to filter, so a library without it stays as
  // it was
  val showHiddenBooksSwitch: Boolean
    get() = hiddenBookCount > 0 || showHiddenBooks

  companion object {
    val Loading =
      BookOverviewViewState(
        sections = mapOf(),
        hero = null,
        inProgressCount = 0,
        currentBookId = null,
        layoutMode = BookOverviewLayoutMode.List,
        playButtonState = null,
        showEmptyLibrary = false,
        showSearchIcon = false,
        isLoading = true,
        showStoragePermissionBugCard = false,
        showFolderAccessBadge = false,
      )
  }

  enum class PlayButtonState {
    Playing,
    Paused,
  }
}

@Immutable
data class ReadAloudViewState(
  val id: BookId,
  val playing: Boolean,
)

@Immutable
data class LibrarySourceViewState(
  val source: LibrarySource,
  val name: String,
  val shown: Boolean,
)

@Immutable
sealed interface LibraryItem {

  val key: String

  @Immutable
  data class Book(
    val id: BookId,
    val state: State<BookOverviewItemViewState>,
  ) : LibraryItem {
    override val key: String
      get() = id.value
  }

  @Immutable
  data class Series(val series: SeriesStackViewState) : LibraryItem {
    // guard: a book id is a URI or starts with abs:, so this never clashes with one
    override val key: String
      get() = "series:${series.key}"
  }

  @Immutable
  data class Author(val author: AuthorEntryViewState) : LibraryItem {
    // guard: an author can be in two sections
    override val key: String
      get() = "author:${author.category}:${author.key.orEmpty()}"
  }
}

@Immutable
data class SeriesStackViewState(
  val key: String,
  val name: String,
  val author: String?,
  val covers: List<String?>,
  val bookCount: Int,
  val finishedCount: Int,
  val progress: List<Float>,
  val category: BookCategory,
  val hidden: Boolean = false,
  val bookIds: List<BookId> = emptyList(),
)

internal fun Series.toStackViewState() =
  SeriesStackViewState(
    key = key,
    name = name,
    author = author,
    covers = covers,
    bookCount = bookCount,
    finishedCount = finishedCount,
    progress = progress,
    category = category,
    hidden = hidden,
    bookIds = books.map { it.id },
  )

@Immutable
data class AuthorEntryViewState(
  val key: String?,
  val name: String?,
  val covers: List<String?>,
  val seriesCount: Int,
  val bookCount: Int,
  val category: BookCategory,
  val hidden: Boolean = false,
  val bookIds: List<BookId> = emptyList(),
)

internal fun AuthorGroup.toEntryViewState(category: BookCategory) =
  AuthorEntryViewState(
    key = key,
    name = name,
    covers = covers,
    seriesCount = seriesCount,
    bookCount = books.size,
    category = category,
    hidden = hidden,
    bookIds = books.map { it.id },
  )
