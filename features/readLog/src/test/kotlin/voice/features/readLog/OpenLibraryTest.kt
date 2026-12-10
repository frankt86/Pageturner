package voice.features.readLog

import kotlin.test.Test
import kotlin.test.assertEquals

class OpenLibraryTest {

  @Test
  fun `search results turn into books`() {
    val body =
      """
      {
        "numFound": 2,
        "docs": [
          {
            "key": "/works/OL45804W",
            "title": "Fantastic Mr Fox",
            "author_name": ["Roald Dahl", "Quentin Blake"],
            "cover_i": 6498519,
            "first_publish_year": 1970,
            "number_of_pages_median": 96,
            "other": "ignored"
          },
          { "key": "/works/OL1W" },
          { "key": "/works/OL2W", "title": "No Author" }
        ]
      }
      """
    assertEquals(
      listOf(
        OpenLibraryBook(
          key = "/works/OL45804W",
          title = "Fantastic Mr Fox",
          author = "Roald Dahl, Quentin Blake",
          cover = "https://covers.openlibrary.org/b/id/6498519-M.jpg",
          year = 1970,
          pages = 96,
        ),
        OpenLibraryBook(
          key = "/works/OL2W",
          title = "No Author",
          author = null,
          cover = null,
          year = null,
          pages = null,
        ),
      ),
      parseSearch(body),
    )
  }
}
