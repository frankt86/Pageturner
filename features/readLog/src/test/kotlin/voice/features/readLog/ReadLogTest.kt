package voice.features.readLog

import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

class ReadLogTest {

  @Test
  fun `a finished library book comes in once`() {
    val finished = listOf(libraryBook("audiobook:1"))
    val log = ReadLog().withLibrary(finished).withLibrary(finished)
    assertEquals(listOf("audiobook:1"), log.books.map { it.id })
  }

  @Test
  fun `a removed library book does not come back`() {
    val finished = listOf(libraryBook("ebook:a"))
    val log = ReadLog().withLibrary(finished).remove("ebook:a").withLibrary(finished)
    assertEquals(emptyList(), log.books)
    assertEquals(setOf("ebook:a"), log.removedLibraryKeys)
  }

  @Test
  fun `a book finished without a time gets the time it came in`() {
    val log = ReadLog().withLibrary(listOf(libraryBook("ebook:a", finishedAt = 0)), now = 42)
    assertEquals(42, log.books.single().finishedAt)
  }

  @Test
  fun `saving a book replaces the one with its id`() {
    val book = libraryBook("1")
    val log = ReadLog().save(book).save(book.copy(rating = 5))
    assertEquals(listOf(5), log.books.map { it.rating })
  }

  @Test
  fun `books group by year, newest first, and the filter splits read from listened`() {
    val books =
      listOf(
        book("old", ReadFormat.Print, LocalDate.of(2025, 6, 1)),
        book("audio", ReadFormat.Audiobook, LocalDate.of(2026, 3, 1)),
        book("ebook", ReadFormat.Ebook, LocalDate.of(2026, 5, 1)),
      )
    val now = millis(LocalDate.of(2026, 12, 10))

    val all = readLogViewState(books, ReadLogFilter.All, ZoneOffset.UTC, now)
    assertEquals(listOf(2026, 2025), all.years.map { it.year })
    assertEquals(listOf("ebook", "audio"), all.years.first().books.map { it.id })
    assertEquals(2, all.finishedThisYear)

    val read = readLogViewState(books, ReadLogFilter.Read, ZoneOffset.UTC, now)
    assertEquals(listOf("ebook", "old"), read.years.flatMap { year -> year.books.map { it.id } })
    assertEquals(1, read.finishedThisYear)

    val listened = readLogViewState(books, ReadLogFilter.Listened, ZoneOffset.UTC, now)
    assertEquals(listOf("audio"), listened.years.flatMap { year -> year.books.map { it.id } })
  }

  private fun libraryBook(
    key: String,
    finishedAt: Long = 1,
  ) =
    FinishedBook(
      id = key,
      title = key,
      format = ReadFormat.Ebook,
      finishedAt = finishedAt,
      libraryKey = key,
    )

  private fun book(
    id: String,
    format: ReadFormat,
    date: LocalDate,
  ) = FinishedBook(id = id, title = id, format = format, finishedAt = millis(date))

  private fun millis(date: LocalDate) = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
}
