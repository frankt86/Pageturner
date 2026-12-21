package voice.features.readLog

import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json

class ReadLogTest {

  @Test
  fun `a finished library book comes in once`() {
    val library = listOf(libraryBook("audiobook:1"))
    val log = ReadLog().withLibrary(library).withLibrary(library)
    assertEquals(listOf("audiobook:1"), log.books.map { it.id })
  }

  @Test
  fun `a removed library book does not come back`() {
    val library = listOf(libraryBook("ebook:a"))
    val log = ReadLog().withLibrary(library).remove("ebook:a").withLibrary(library)
    assertEquals(emptyList(), log.books)
    assertEquals(setOf("ebook:a"), log.removedLibraryKeys)
  }

  @Test
  fun `a book finished without a time gets the time it came in`() {
    val log = ReadLog().withLibrary(listOf(libraryBook("ebook:a", finishedAt = 0)), now = 42)
    assertEquals(42, log.books.single().finishedAt)
  }

  @Test
  fun `a book started in the library goes in progress and moves on once finished`() {
    val started = libraryBook("ebook:a", shelf = Shelf.InProgress, finishedAt = null)
    val inProgress = ReadLog().withLibrary(listOf(started))
    assertEquals(Shelf.InProgress, inProgress.books.single().shelf)
    assertNull(inProgress.books.single().finishedAt)

    val finished = inProgress.withLibrary(listOf(libraryBook("ebook:a", finishedAt = 7)))
    assertEquals(Shelf.Finished, finished.books.single().shelf)
    assertEquals(7, finished.books.single().finishedAt)
  }

  @Test
  fun `a book the listener put on another shelf stays there`() {
    val log =
      ReadLog(listOf(libraryBook("ebook:a", shelf = Shelf.ForLater, finishedAt = null)))
        .withLibrary(listOf(libraryBook("ebook:a", finishedAt = 7)))
    assertEquals(Shelf.ForLater, log.books.single().shelf)
  }

  @Test
  fun `the listener's changes survive the library`() {
    val log =
      ReadLog()
        .withLibrary(listOf(libraryBook("ebook:a")))
        .let {
          it.save(it.books.single().copy(rating = 4, cover = "file:/files/readLogCovers/mine.jpg"))
        }
        .withLibrary(listOf(libraryBook("ebook:a").copy(cover = "file:/files/ebookCovers/a")))
    assertEquals(4, log.books.single().rating)
    assertEquals("file:/files/readLogCovers/mine.jpg", log.books.single().cover)
  }

  @Test
  fun `a library cover with a new path moves along, and stays while the library has none`() {
    fun library(cover: String?) = listOf(libraryBook("ebook:a").copy(cover = cover))
    val log = ReadLog().withLibrary(library("file:/files/ebookCovers/a"))

    val moved = log.withLibrary(library("file:/files/customEbookCovers/a"))

    assertEquals("file:/files/customEbookCovers/a", moved.books.single().cover)
    assertEquals(moved, moved.withLibrary(library(cover = null)))
  }

  @Test
  fun `a list saved with book types still loads`() {
    val saved =
      """
      {"books":[{"id":"a","title":"Dune","format":"Audiobook","finishedAt":5}],
       "removedLibraryKeys":["ebook:x"]}
      """
    val log = Json.decodeFromString(ReadLog.serializer(), saved)
    assertEquals(listOf(LogBook(id = "a", title = "Dune", finishedAt = 5)), log.books)
    assertEquals(setOf("ebook:x"), log.removedLibraryKeys)
  }

  @Test
  fun `saving a book replaces the one with its id`() {
    val book = libraryBook("1")
    val log = ReadLog().save(book).save(book.copy(rating = 5))
    assertEquals(listOf(5), log.books.map { it.rating })
  }

  @Test
  fun `a book saved off the finished shelf loses its date`() {
    val book = libraryBook("1", finishedAt = 5).copy(shelf = Shelf.ForLater, title = " Dune ")
    assertNull(book.trimmed().finishedAt)
    assertEquals("Dune", book.trimmed().title)
    assertEquals(5, book.copy(shelf = Shelf.Finished).trimmed().finishedAt)
  }

  @Test
  fun `finished books group by year, newest first, books without a date last`() {
    val books =
      listOf(
        book("old", LocalDate.of(2025, 6, 1)),
        book("undated", date = null),
        book("audio", LocalDate.of(2026, 3, 1)),
        book("ebook", LocalDate.of(2026, 5, 1)),
        book("later", date = null, shelf = Shelf.ForLater),
      )

    val all = state(books, Shelf.Finished)
    assertEquals(
      listOf(SectionTitle.Year(2026), SectionTitle.Year(2025), SectionTitle.NoDate),
      all.sections.map { it.title },
    )
    assertEquals(listOf("ebook", "audio"), all.sections.first().books.map { it.id })
    assertEquals(listOf("undated"), all.sections.last().books.map { it.id })
    assertEquals(2, all.finishedThisYear)
  }

  @Test
  fun `the other shelves list their books, the last added first, without headings`() {
    val books =
      listOf(
        book("first", date = null, shelf = Shelf.ForLater),
        book("done", LocalDate.of(2026, 5, 1)),
        book("second", date = null, shelf = Shelf.ForLater),
      )

    val forLater = state(books, Shelf.ForLater)
    assertEquals(listOf(ReadLogSection(null, listOf(books[2], books[0]))), forLater.sections)
    assertNull(forLater.finishedThisYear)

    val inProgress = state(books, Shelf.InProgress)
    assertEquals(emptyList(), inProgress.sections)
    assertEquals(true, inProgress.hasBooks)
  }

  private fun state(
    books: List<LogBook>,
    shelf: Shelf,
  ) =
    readLogViewState(
      books = books,
      shelf = shelf,
      zone = ZoneOffset.UTC,
      now = millis(LocalDate.of(2026, 12, 10)),
    )

  private fun libraryBook(
    key: String,
    shelf: Shelf = Shelf.Finished,
    finishedAt: Long? = 1,
  ) =
    LogBook(
      id = key,
      title = key,
      shelf = shelf,
      finishedAt = finishedAt,
      libraryKey = key,
    )

  private fun book(
    id: String,
    date: LocalDate?,
    shelf: Shelf = Shelf.Finished,
  ) =
    LogBook(
      id = id,
      title = id,
      shelf = shelf,
      finishedAt = date?.let(::millis),
    )

  private fun millis(date: LocalDate) = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
}
