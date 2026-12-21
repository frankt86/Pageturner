package voice.features.readLog

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import voice.core.data.Book
import voice.core.data.BookCategory
import voice.core.data.Ebook
import voice.core.data.category
import voice.core.data.repo.BookRepository
import voice.core.data.store.EbooksStore
import voice.core.initializer.AppInitializer

/** Keeps the books started and finished in the library in the log, audiobooks and ebooks alike. */
@ContributesIntoSet(AppScope::class)
@Inject
class LibraryReadLog
internal constructor(
  private val store: ReadLogStore,
  private val bookRepository: BookRepository,
  private val ebooksStore: EbooksStore,
) : AppInitializer {

  override fun onAppStart(application: Application) {
    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
      combine(bookRepository.flow(), ebooksStore.data) { books, ebooks ->
          inLibrary(books, ebooks)
        }
        .distinctUntilChanged()
        .collect { library -> store.updateData { it.withLibrary(library) } }
    }
  }
}

internal fun inLibrary(
  books: List<Book>,
  ebooks: List<Ebook>,
): List<LogBook> {
  val audiobooks = books.mapNotNull { book ->
    val key = "audiobook:${book.id.value}"
    val finished = book.category == BookCategory.FINISHED
    if (!finished && book.category != BookCategory.CURRENT) return@mapNotNull null
    LogBook(
      id = key,
      title = book.name,
      author = book.author,
      cover = book.coverUrl,
      shelf = if (finished) Shelf.Finished else Shelf.InProgress,
      finishedAt =
        if (finished) {
          (book.content.markedCompletedAt ?: book.content.lastPlayedAt).toEpochMilliseconds()
        } else {
          null
        },
      libraryKey = key,
    )
  }
  val inLibraryEbooks = ebooks.mapNotNull { ebook ->
    val key = "ebook:${ebook.uri}"
    val finished = ebook.progress >= 0.99F
    if (!finished && ebook.lastOpened == 0L) return@mapNotNull null
    LogBook(
      id = key,
      title = ebook.title,
      author = ebook.shownAuthor,
      cover = ebook.shownCover?.let { File(it).toURI().toString() },
      shelf = if (finished) Shelf.Finished else Shelf.InProgress,
      finishedAt = if (finished) ebook.lastOpened else null,
      libraryKey = key,
    )
  }
  return audiobooks + inLibraryEbooks
}

/**
 * Adds the books started or finished in the library, and moves a book that was in progress to the
 * finished ones once it is finished there. A cover file that came from the library follows the
 * library, where a move or a restore gives it a new path.
 */
internal fun ReadLog.withLibrary(
  library: List<LogBook>,
  now: Long = System.currentTimeMillis(),
): ReadLog {
  // a book marked as finished without being opened has no time of its own
  fun LogBook.dated() =
    if (shelf == Shelf.Finished && (finishedAt ?: 0) <= 0) copy(finishedAt = now) else this
  val byKey = library.associateBy { it.libraryKey }
  val updated = books.map { book ->
    val there = book.libraryKey?.let(byKey::get)
    val current =
      if (there?.cover != null && book.hasLibraryCover()) book.copy(cover = there.cover) else book
    if (book.shelf == Shelf.InProgress && there?.shelf == Shelf.Finished) {
      current.copy(shelf = Shelf.Finished, finishedAt = there.dated().finishedAt)
    } else {
      current
    }
  }
  val known = books.mapNotNullTo(HashSet()) { it.libraryKey } + removedLibraryKeys
  val new = library.filter { it.libraryKey !in known }.map { it.dated() }
  return if (updated == books && new.isEmpty()) this else copy(books = updated + new)
}

private fun LogBook.hasLibraryCover(): Boolean =
  cover?.startsWith("file:") == true && "/$READ_LOG_COVERS/" !in cover
