package voice.features.readLog

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonIgnoreUnknownKeys
import voice.core.store.Store
import voice.core.store.StoreFactory

@Serializable
internal enum class Shelf {
  Finished,
  InProgress,
  ForLater,
}

// books saved before the type was dropped still have a format
@OptIn(ExperimentalSerializationApi::class)
@JsonIgnoreUnknownKeys
@Serializable
internal data class LogBook(
  val id: String,
  val title: String,
  val author: String? = null,
  /** A web address from Open Library, or the file of a cover in the library. */
  val cover: String? = null,
  val shelf: Shelf = Shelf.Finished,
  /** Epoch milliseconds. Null when the listener doesn't remember, or the book isn't finished. */
  val finishedAt: Long? = null,
  /** 1 to 5 stars, 0 without a rating. */
  val rating: Int = 0,
  /** The work on Open Library, like "/works/OL45804W". */
  val openLibraryKey: String? = null,
  val year: Int? = null,
  val pages: Int? = null,
  /** Set for a book that came from the library, so it comes in only once. */
  val libraryKey: String? = null,
)

@Serializable
internal data class ReadLog(
  val books: List<LogBook> = emptyList(),
  /** Library books that the listener removed from the log. They don't come back. */
  val removedLibraryKeys: Set<String> = emptySet(),
) {

  fun save(book: LogBook): ReadLog =
    if (books.any { it.id == book.id }) {
      copy(books = books.map { if (it.id == book.id) book else it })
    } else {
      copy(books = books + book)
    }

  fun remove(id: String): ReadLog {
    val book = books.firstOrNull { it.id == id } ?: return this
    return copy(
      books = books - book,
      removedLibraryKeys = removedLibraryKeys + listOfNotNull(book.libraryKey),
    )
  }
}

@BindingContainer
@ContributesTo(AppScope::class)
object ReadLogStoreModule {
  @Provides @IntoSet private fun store(store: ReadLogStore): Store<*> = store
}

@SingleIn(AppScope::class)
internal class ReadLogStore(store: Store<ReadLog>) : Store<ReadLog> by store {

  @Inject
  constructor(
    factory: StoreFactory,
  ) : this(
    factory.create(
      serializer = ReadLog.serializer(),
      defaultValue = ReadLog(),
      fileName = "readLog",
    ),
  )
}
