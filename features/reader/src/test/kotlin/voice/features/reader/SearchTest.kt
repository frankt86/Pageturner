package voice.features.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

class SearchTest {

  private val pages = listOf("The cat sat.\nA Cat ran.", "No pets here.")

  @Test
  fun `search finds every match on the pages of a PDF ignoring case`() = runTest {
    val results = searchPdf(pages.size, "cat") { pages[it] }
    assertEquals(listOf(0 to 4, 0 to 15), results.map { it.page to it.matchStart })
    val snippet = results[1].snippet
    assertEquals("Cat", snippet.text.substring(snippet.matchStart, snippet.matchEnd))
  }

  @Test
  fun `search stops at the limit`() = runTest {
    assertEquals(1, searchPdf(pages.size, "cat", limit = 1) { pages[it] }.size)
  }
}
