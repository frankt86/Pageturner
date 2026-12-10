package voice.features.bookOverview.pair

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import voice.core.data.BookId

class PairCandidateTest {

  private val candidate =
    PairCandidate(id = BookId("a"), name = "The Hobbit", author = "J.R.R. Tolkien", cover = null)

  @Test
  fun `each word is in the name or the author`() {
    assertTrue(candidate.matches(""))
    assertTrue(candidate.matches("hobbit tolkien"))
    assertFalse(candidate.matches("hobbit lewis"))
  }
}
