package voice.features.bookOverview.overview

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.res.stringResource
import java.io.File
import java.text.NumberFormat
import voice.core.data.Book
import voice.core.data.BookCategory
import voice.core.data.BookId
import voice.core.data.Ebook
import voice.core.data.category
import voice.core.data.seriesLine
import voice.core.logging.api.Logger
import voice.core.strings.R
import voice.core.ui.formatTime

@Immutable
data class BookOverviewItemViewState(
  val name: String,
  val author: String?,
  val cover: String?,
  val progress: Float,
  val id: BookId,
  val time: BookTime,
  val series: String? = null,
  val hidden: Boolean = false,
  val isEbook: Boolean = false,
)

@Immutable
sealed interface BookTime {
  data class Duration(val text: String) : BookTime

  data class Remaining(val text: String) : BookTime

  /** The format and how much is read, like "EPUB · 40%". */
  data class Ebook(val text: String) : BookTime

  val label: String
    @Composable
    get() =
      when (this) {
        is Duration -> text
        is Remaining -> stringResource(R.string.playback_book_progress_remaining, text)
        is Ebook -> text
      }
}

internal fun Book.toItemViewState() =
  BookOverviewItemViewState(
    name = name,
    author = author,
    cover = coverUrl,
    id = id,
    progress = progress(),
    time =
      if (category == BookCategory.NOT_STARTED) BookTime.Duration(formatTime(duration))
      else BookTime.Remaining(formatTime(duration - position)),
    series = seriesLine,
    hidden = custom.hidden,
  )

// ebooks share the library with audiobooks, so they need an id of the same kind
internal val Ebook.bookId: BookId
  get() = BookId(uri.toString())

internal fun Ebook.toItemViewState(): BookOverviewItemViewState {
  // ux: like an audiobook, a finished book shows its end
  val progress = if (category == BookCategory.FINISHED) 1F else progress
  return BookOverviewItemViewState(
    name = title,
    author = shownAuthor,
    cover = shownCover?.let { File(it).toURI().toString() },
    id = bookId,
    progress = progress,
    time =
      BookTime.Ebook(
        "${format.name.uppercase()} · ${NumberFormat.getPercentInstance().format(progress)}",
      ),
    series = seriesLine,
    hidden = hidden,
    isEbook = true,
  )
}

internal fun LibraryBook.toItemViewState() =
  when (this) {
    is LibraryBook.Audiobook -> book.toItemViewState()
    is LibraryBook.Ebook -> ebook.toItemViewState()
  }

internal fun Book.progress(): Float {
  val globalPosition = position
  val totalDuration = duration
  if (totalDuration == 0L) return 0F
  val progress = globalPosition.toFloat() / totalDuration.toFloat()
  if (progress < 0F) {
    Logger.w("Negative progress: position=$globalPosition, duration=$totalDuration")
  }
  return progress.coerceIn(0F, 1F)
}
