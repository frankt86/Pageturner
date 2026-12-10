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

/** Puts every book that gets finished in the library into the log, audiobooks and ebooks alike. */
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
          finishedInLibrary(books, ebooks)
        }
        .distinctUntilChanged()
        .collect { finished -> store.updateData { it.withLibrary(finished) } }
    }
  }
}

internal fun finishedInLibrary(
  books: List<Book>,
  ebooks: List<Ebook>,
): List<FinishedBook> {
  val audiobooks =
    books
      .filter { it.category == BookCategory.FINISHED }
      .map { book ->
        val key = "audiobook:${book.id.value}"
        FinishedBook(
          id = key,
          title = book.name,
          author = book.author,
          cover = book.coverUrl,
          format = ReadFormat.Audiobook,
          finishedAt =
            (book.content.markedCompletedAt ?: book.content.lastPlayedAt).toEpochMilliseconds(),
          libraryKey = key,
        )
      }
  val finishedEbooks =
    ebooks
      .filter { it.progress >= 0.99F }
      .map { ebook ->
        val key = "ebook:${ebook.uri}"
        FinishedBook(
          id = key,
          title = ebook.title,
          author = ebook.shownAuthor,
          cover = ebook.shownCover?.let { File(it).toURI().toString() },
          format = ReadFormat.Ebook,
          finishedAt = ebook.lastOpened,
          libraryKey = key,
        )
      }
  return audiobooks + finishedEbooks
}

internal fun ReadLog.withLibrary(
  finished: List<FinishedBook>,
  now: Long = System.currentTimeMillis(),
): ReadLog {
  val known = books.mapNotNullTo(HashSet()) { it.libraryKey } + removedLibraryKeys
  val new =
    finished
      .filter { it.libraryKey !in known }
      // a book marked as finished without being opened has no time of its own
      .map { if (it.finishedAt <= 0) it.copy(finishedAt = now) else it }
  return if (new.isEmpty()) this else copy(books = books + new)
}
