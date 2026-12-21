package voice.features.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReadAloudPassagesTest {

  @Test
  fun `a sentence ends at its full stop`() {
    val text = "It was a dark night. The rain fell."
    assertEquals("It was a dark night.", text.substring(nextSentence(text, 0)!!))
    assertEquals("The rain fell.", text.substring(nextSentence(text, 20)!!))
  }

  @Test
  fun `a closing quote stays with its sentence`() {
    val text = "She said, \"Come in now!\" He came."
    assertEquals("She said, \"Come in now!\"", text.substring(nextSentence(text, 0)!!))
  }

  @Test
  fun `a short sentence stays with the next one`() {
    val text = "Mr. Smith came home late."
    assertEquals(text, text.substring(nextSentence(text, 0)!!))
  }

  @Test
  fun `a sentence doesn't go past its paragraph`() {
    val text = "A paragraph with no end\nThe next one."
    assertEquals("A paragraph with no end", text.substring(nextSentence(text, 0)!!))
  }

  @Test
  fun `a long sentence is cut like a chunk`() {
    val text = "word ".repeat(100)
    assertEquals(nextChunk(text, 0), nextSentence(text, 0))
  }

  @Test
  fun `a full stop inside a word doesn't end a sentence`() {
    val text = "The file is called notes.txt and it is long."
    assertEquals(text, text.substring(nextSentence(text, 0)!!))
  }

  @Test
  fun `a long sentence is cut after a comma`() {
    val text =
      "Alice was beginning to get very tired of sitting by her sister on the bank, and of having " +
        "nothing to do."
    val first = nextSentence(text, 0)!!
    assertEquals(
      "Alice was beginning to get very tired of sitting by her sister on the bank,",
      text.substring(first),
    )
    assertEquals(
      "and of having nothing to do.",
      text.substring(nextSentence(text, first.last + 1)!!),
    )
  }

  @Test
  fun `a long sentence without a comma stays whole`() {
    val text = "word ".repeat(30).trim() + ". Next."
    assertEquals("word ".repeat(30).trim() + ".", text.substring(nextSentence(text, 0)!!))
  }

  @Test
  fun `nothing is left after the last sentence`() {
    assertNull(nextSentence("All done.  ", 9))
  }

  @Test
  fun `a place in a sentence starts it over`() {
    val text = "The first sentence. The second sentence.\nA new paragraph."
    assertEquals(0, sentenceStart(text, 5))
    assertEquals(20, sentenceStart(text, 30))
    assertEquals(41, sentenceStart(text, 45))
  }

  @Test
  fun `without text the place is the start`() {
    assertEquals(0, sentenceStart("", 10))
  }
}
