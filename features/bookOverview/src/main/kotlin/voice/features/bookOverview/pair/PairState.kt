package voice.features.bookOverview.pair

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import voice.core.data.Book
import voice.core.data.BookId
import voice.core.data.Ebook
import voice.core.data.audiobookOf
import voice.core.data.ebookOf
import voice.core.data.sameEditionByName
import voice.features.bookOverview.overview.bookId
import voice.features.bookOverview.overview.toItemViewState

/** The list to pick the ebook of an audiobook, or the audiobook of an ebook. */
@Immutable
internal data class PairState(
  @StringRes val title: Int,
  val candidates: List<PairCandidate>,
  /** The candidate that is the same book now, by the listener's pair or by its name. */
  val paired: BookId?,
)

@Immutable
internal data class PairCandidate(
  val id: BookId,
  val name: String,
  val author: String?,
  val cover: String?,
)

/** Books with the same name come first, as they are most likely the one. */
internal fun ebookCandidates(
  book: Book,
  ebooks: List<Ebook>,
): List<PairCandidate> =
  ebooks
    .filter { it.available && !it.hidden }
    .sortedWith(
      compareByDescending<Ebook> { sameEditionByName(book, it) }
        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title },
    )
    .map { it.toItemViewState() }
    .map { PairCandidate(it.id, it.name, it.author, it.cover) }

internal fun audiobookCandidates(
  ebook: Ebook,
  books: List<Book>,
): List<PairCandidate> =
  books
    .filter { !it.custom.hidden }
    .sortedWith(
      compareByDescending<Book> { sameEditionByName(it, ebook) }
        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
    )
    .map { PairCandidate(it.id, it.name, it.author, it.coverUrl) }

internal fun pairedEbook(
  book: Book,
  ebooks: List<Ebook>,
): BookId? = ebooks.ebookOf(book)?.bookId

internal fun pairedAudiobook(
  ebook: Ebook,
  books: List<Book>,
): BookId? = books.audiobookOf(ebook)?.id

/** Whether [query] is in the name or the author of the candidate, case ignored. */
internal fun PairCandidate.matches(query: String): Boolean =
  query.isBlank() ||
    query.trim().split(Regex("\\s+")).all { word ->
      name.contains(word, ignoreCase = true) || author?.contains(word, ignoreCase = true) == true
    }
