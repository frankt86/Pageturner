package voice.core.data

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EditionsTest {

  @Test
  fun `an ebook and an audiobook of the same title and author are one book`() {
    val audiobook = book(name = "The Hobbit (Unabridged)").withAuthor("J.R.R. Tolkien")
    val other = book(name = "The Silmarillion").withAuthor("J.R.R. Tolkien")
    val ebook = ebook("Hobbit: or There and Back Again", author = "Tolkien, J. R. R.")

    assertEquals(audiobook, listOf(other, audiobook).audiobookOf(ebook))
    assertEquals(ebook, listOf(ebook(title = "Other"), ebook).ebookOf(audiobook))
  }

  @Test
  fun `another author makes another book when the names differ`() {
    val audiobook = book(name = "Persuasion (Unabridged)").withAuthor("Jane Austen")

    assertNull(listOf(audiobook).audiobookOf(ebook("Persuasion", author = "Robert Cialdini")))
  }

  @Test
  fun `the same title pairs even when the audiobook names its narrator as author`() {
    val audiobook = book(name = "Protocols").withAuthor("Read by Sam Narrator")

    assertEquals(
      audiobook,
      listOf(audiobook).audiobookOf(ebook("Protocols", author = "Jane Writer")),
    )
  }

  @Test
  fun `a title inside a longer name pairs`() {
    val folder = book(name = "Jane Writer - Protocols (Unabridged)").withAuthor(null)
    val subtitle = book(name = "Protocols - A Thriller").withAuthor("Jane Writer")
    val ebook = ebook("Protocols", author = "Writer, Jane")

    assertEquals(folder, listOf(folder).audiobookOf(ebook))
    assertEquals(subtitle, listOf(subtitle).audiobookOf(ebook))
    assertNull(listOf(book(name = "Dune Messiah").withAuthor(null)).audiobookOf(ebook("Dune")))
  }

  @Test
  fun `the series and part match when the names don't`() {
    val audiobook = book(name = "Book 2", series = "The Expanse", part = "2").withAuthor(null)
    val ebook = ebook("Caliban's War", series = "The Expanse", part = "2")

    assertEquals(audiobook, listOf(audiobook).audiobookOf(ebook))
  }

  @Test
  fun `hidden books don't count`() {
    val audiobook = book(name = "Emma", hidden = true).withAuthor(null)

    assertNull(listOf(audiobook).audiobookOf(ebook("Emma")))
  }

  @Test
  fun `a pair by hand wins over the names`() {
    val named = book(name = "Emma").withAuthor(null)
    val other = book(name = "Audio edition 12").withAuthor(null)
    val ebook = ebook("Emma")

    val paired = pairEditions(listOf(ebook), ebook.uri, other).single()

    assertEquals(other, listOf(named, other).audiobookOf(paired))
    assertEquals(paired, listOf(paired).ebookOf(other))
    assertNull(listOf(paired).ebookOf(named))
  }

  @Test
  fun `no pair keeps the names from pairing the books`() {
    val audiobook = book(name = "Emma").withAuthor(null)
    val ebook = ebook("Emma")

    val unpaired = pairEditions(listOf(ebook), ebook.uri, null).single()

    assertNull(listOf(audiobook).audiobookOf(unpaired))
    assertNull(listOf(unpaired).ebookOf(audiobook))
    assertNull(unpairAudiobook(listOf(ebook), audiobook).ebookOf(audiobook))
  }

  @Test
  fun `an audiobook has one ebook`() {
    val audiobook = book(name = "Emma").withAuthor(null)
    val byName = ebook("Emma")
    val chosen = ebook("Emma, annotated")

    val ebooks = pairEditions(listOf(byName, chosen), chosen.uri, audiobook)

    assertEquals(chosen.uri, ebooks.ebookOf(audiobook)?.uri)
    assertNull(listOf(audiobook).audiobookOf(ebooks.first { it.uri == byName.uri }))
  }

  @Test
  fun `chapters of the same title match`() {
    val place = EditionPlace(fraction = 0.5F, chapter = "Chapter 3: The Wedding", inChapter = 0.4F)
    val titles = listOf("Prologue", "1. Into the Woods", "2. The Storm", "3. The Wedding", "4")
    val starts = listOf(0F, 0.1F, 0.3F, 0.45F, 0.7F)

    assertEquals(3, place.chapterIn(titles, starts))
    assertEquals(3, place.copy(chapter = "The wedding").chapterIn(titles, starts))
    assertEquals(4, place.copy(chapter = "Chapter IV", fraction = 0.72F).chapterIn(titles, starts))
    assertNull(place.copy(chapter = "Epilogue").chapterIn(titles, starts))
  }

  @Test
  fun `a chapter of the same title far from the place is another one`() {
    val place = EditionPlace(fraction = 0.9F, chapter = "Chapter 1")

    assertNull(place.chapterIn(listOf("Chapter 1", "Chapter 2"), listOf(0F, 0.5F)))
  }

  @Test
  fun `the audiobook goes to the chapter of the same title`() {
    val intro = chapter(duration = 60_000).copy(name = "Opening Credits")
    val first = chapter(duration = 100_000).copy(name = "Chapter 1")
    val second = chapter(duration = 100_000).copy(name = "Chapter 2")
    val audiobook = book(chapters = listOf(intro, first, second))

    val place = EditionPlace(fraction = 0.5F, chapter = "2", inChapter = 0.25F)

    val (chapter, time) = audiobook.positionAt(place)
    assertEquals(second.id, chapter)
    assertEquals(25_000F, time.toFloat(), 10F)
    assertEquals(
      audiobook.positionAtFraction(0.5F),
      audiobook.positionAt(place.copy(chapter = "Afterword")),
    )
  }

  @Test
  fun `the place of an audiobook is its chapter and the part of it`() {
    val first = chapter(duration = 100_000).copy(name = "Chapter 1")
    val second = chapter(duration = 100_000).copy(name = "Chapter 2")
    val audiobook =
      book(chapters = listOf(first, second), currentChapter = second.id, time = 50_000)

    val place = audiobook.editionPlace()

    assertEquals("Chapter 2", place.chapter)
    assertEquals(0.5F, place.inChapter, 0.01F)
    assertEquals(0.75F, place.fraction, 0.01F)
  }

  @Test
  fun `a fraction of the book lands in its chapter`() {
    val first = chapter(duration = 10_000)
    val second = chapter(duration = 30_000)
    val audiobook = book(chapters = listOf(first, second))

    assertEquals(first.id to 5_000L, audiobook.positionAtFraction(0.125F))
    assertEquals(second.id to 20_000L, audiobook.positionAtFraction(0.75F))
    assertEquals(second.id to 30_000L, audiobook.positionAtFraction(1F))
  }

  private fun Book.withAuthor(author: String?) =
    copy(content = content.copy(metadata = content.metadata.copy(author = author)))

  private fun ebook(
    title: String,
    author: String? = null,
    series: String? = null,
    part: String? = null,
  ) =
    Ebook(
      uri = Uri.parse("content://books/${title.hashCode()}"),
      name = title,
      format = EbookFormat.Epub,
      author = author,
      series = series,
      seriesPart = part,
    )
}
