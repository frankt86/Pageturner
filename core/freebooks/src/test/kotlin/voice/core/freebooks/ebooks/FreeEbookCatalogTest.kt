package voice.core.freebooks.ebooks

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import voice.core.freebooks.FreeBookGenre
import voice.core.freebooks.FreeBookLanguage

class FreeEbookCatalogTest {

  private val server = MockWebServer()
  private lateinit var catalog: FreeEbookCatalog

  @Before
  fun setUp() {
    server.start()
    catalog = FreeEbookCatalog(OkHttpClient(), server.url("/").toString().removeSuffix("/"))
  }

  @After
  fun tearDown() {
    server.close()
  }

  @Test
  fun `the ebooks of the language, the most downloaded first, with their authors`() = runTest {
    server.enqueue(atom(SEARCH_RESULT))

    val page = catalog.books(FreeBookLanguage.English)!!

    assertEquals(
      expected =
        listOf(
          FreeEbook("84", "Frankenstein; Or, The Modern Prometheus", "Mary Wollstonecraft Shelley"),
          FreeEbook("1342", "Pride and Prejudice", "Jane Austen"),
        ),
      actual = page.books,
    )
    assertTrue(page.hasMore)
    val request = server.takeRequest().url
    assertEquals(expected = "/ebooks/search.opds/", actual = request.encodedPath)
    assertEquals(expected = "l.en", actual = request.queryParameter("query"))
    assertEquals(expected = "downloads", actual = request.queryParameter("sort_order"))
    assertNull(request.queryParameter("start_index"))
  }

  @Test
  fun `a search in German with a genre asks Gutenberg for the language, the subject and the words`() =
    runTest {
      server.enqueue(atom(EMPTY_RESULT))

      val page = catalog.books(FreeBookLanguage.German, "faust", genre = FreeBookGenre.Horror)!!

      assertEquals(expected = emptyList(), actual = page.books)
      assertFalse(page.hasMore)
      assertEquals(
        expected = "l.de s.horror faust",
        actual = server.takeRequest().url.queryParameter("query"),
      )
    }

  @Test
  fun `the second page starts after the 25 books of the first`() = runTest {
    server.enqueue(atom(EMPTY_RESULT))

    val _ = catalog.books(FreeBookLanguage.English, page = 2)

    assertEquals(expected = "26", actual = server.takeRequest().url.queryParameter("start_index"))
  }

  @Test
  fun `each genre asks for words of the subjects of Gutenberg`() {
    assertEquals(
      expected =
        listOf(
          "l.en s.detective",
          "l.en s.adventure",
          "l.en s.love",
          "l.en s.juvenile",
          "l.en s.science s.fiction",
          "l.en s.horror",
          "l.en s.humorous",
        ),
      actual = FreeBookGenre.entries.map { gutenbergQuery(FreeBookLanguage.English, "", it) },
    )
  }

  @Test
  fun `offline or a server error, no books and no crash`() = runTest {
    server.enqueue(MockResponse(code = 503))
    assertNull(catalog.books(FreeBookLanguage.English))

    server.enqueue(MockResponse(body = "<html>maintenance</html>"))
    assertNull(catalog.books(FreeBookLanguage.English))
  }

  @Test
  fun `the detail has the EPUB with images, the cover, the size and the summary`() = runTest {
    server.enqueue(atom(BOOK_FEED))

    val detail = catalog.detail(FreeEbook("84", "Frankenstein", null))!!

    assertEquals(expected = "/ebooks/84.opds", actual = server.takeRequest().url.encodedPath)
    assertEquals(
      expected = server.url("/ebooks/84.epub3.images").toString(),
      actual = detail.epubUrl,
    )
    assertEquals(
      expected = server.url("/cache/epub/84/pg84.cover.medium.jpg").toString(),
      actual = detail.coverUrl,
    )
    assertEquals(expected = 520_000L, actual = detail.size)
    assertEquals(
      expected = "Frankenstein; Or, The Modern Prometheus",
      actual = detail.book.title,
    )
    assertEquals(expected = "Shelley, Mary Wollstonecraft", actual = detail.book.author)
    assertEquals(expected = "A scientist makes a creature.", actual = detail.description)
  }

  @Test
  fun `a book without an EPUB has no detail`() = runTest {
    server.enqueue(atom(BOOK_FEED.replace("application/epub+zip", "text/plain")))

    assertNull(catalog.detail(FreeEbook("84", "Frankenstein", null)))
  }

  @Test
  fun `the cover and the book online come from the number of the book`() {
    val book = FreeEbook("84", "Frankenstein", null)

    assertEquals(
      expected = "https://www.gutenberg.org/cache/epub/84/pg84.cover.medium.jpg",
      actual = book.coverUrl,
    )
    assertEquals(
      expected = "https://www.gutenberg.org/ebooks/84.html.images",
      actual = book.readOnlineUrl,
    )
  }

  private fun atom(body: String) =
    MockResponse(
      headers = headersOf("Content-Type", "application/atom+xml;profile=opds-catalog"),
      body = body,
    )
}

private const val SEARCH_RESULT =
  """<?xml version="1.0" encoding="utf-8"?>
<feed xmlns="http://www.w3.org/2005/Atom" xmlns:opds="http://opds-spec.org/">
  <id>https://www.gutenberg.org/ebooks/search.opds/?query=l.en</id>
  <title>Books: l.en (sorted by popularity)</title>
  <link rel="next" type="application/atom+xml;profile=opds-catalog" href="/ebooks/search.opds/?query=l.en&amp;sort_order=downloads&amp;start_index=26"/>
  <entry>
    <title>Sort Alphabetically by Title</title>
    <id>https://www.gutenberg.org/ebooks/search.opds/?sort_order=title</id>
    <link type="application/atom+xml;profile=opds-catalog" rel="http://opds-spec.org/sort/new" href="/ebooks/search.opds/?query=l.en&amp;sort_order=title"/>
  </entry>
  <entry>
    <title>Frankenstein; Or, The Modern Prometheus</title>
    <content type="text">Mary Wollstonecraft Shelley</content>
    <id>https://www.gutenberg.org/ebooks/84.opds</id>
    <link type="application/atom+xml;profile=opds-catalog" rel="subsection" href="/ebooks/84.opds"/>
    <link type="image/jpeg" rel="http://opds-spec.org/image/thumbnail" href="/cache/epub/84/pg84.cover.small.jpg"/>
  </entry>
  <entry>
    <title>Pride and Prejudice</title>
    <content type="text">Jane Austen</content>
    <id>https://www.gutenberg.org/ebooks/1342.opds</id>
    <link type="application/atom+xml;profile=opds-catalog" rel="subsection" href="/ebooks/1342.opds"/>
  </entry>
</feed>"""

private const val EMPTY_RESULT =
  """<?xml version="1.0" encoding="utf-8"?>
<feed xmlns="http://www.w3.org/2005/Atom">
  <id>https://www.gutenberg.org/ebooks/search.opds/</id>
  <title>No books found</title>
</feed>"""

private const val BOOK_FEED =
  """<?xml version="1.0" encoding="utf-8"?>
<feed xmlns="http://www.w3.org/2005/Atom" xmlns:opds="http://opds-spec.org/">
  <id>https://www.gutenberg.org/ebooks/84.opds</id>
  <title>Frankenstein</title>
  <entry>
    <title>Frankenstein; Or, The Modern Prometheus</title>
    <id>urn:gutenberg:84:2</id>
    <author><name>Shelley, Mary Wollstonecraft</name></author>
    <summary type="text">A scientist makes a creature.</summary>
    <link type="application/epub+zip" rel="http://opds-spec.org/acquisition" title="EPUB3 (E-readers incl. Send-to-Kindle)" length="520000" href="/ebooks/84.epub3.images"/>
    <link type="application/epub+zip" rel="http://opds-spec.org/acquisition" title="EPUB (no images, older E-readers)" href="/ebooks/84.epub.noimages"/>
    <link type="text/html" rel="http://opds-spec.org/acquisition" title="Read online (web)" href="/ebooks/84.html.images"/>
    <link type="image/jpeg" rel="http://opds-spec.org/image" href="/cache/epub/84/pg84.cover.medium.jpg"/>
    <link type="image/jpeg" rel="http://opds-spec.org/image/thumbnail" href="/cache/epub/84/pg84.cover.small.jpg"/>
  </entry>
  <entry>
    <title>By Shelley, Mary Wollstonecraft</title>
    <id>https://www.gutenberg.org/ebooks/author/61.opds</id>
    <link type="application/atom+xml;profile=opds-catalog" rel="related" href="/ebooks/author/61.opds"/>
  </entry>
</feed>"""
