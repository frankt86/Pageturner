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
  fun `another author makes another book`() {
    val audiobook = book(name = "Persuasion").withAuthor("Jane Austen")

    assertNull(listOf(audiobook).audiobookOf(ebook("Persuasion", author = "Robert Cialdini")))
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
