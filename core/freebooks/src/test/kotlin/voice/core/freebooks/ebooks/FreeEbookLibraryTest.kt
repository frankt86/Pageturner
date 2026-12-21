package voice.core.freebooks.ebooks

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import voice.core.data.Ebook
import voice.core.data.EbookFormat
import voice.core.data.EbookPosition
import voice.core.data.store.EbooksStore
import voice.core.freebooks.MemoryDataStore

@RunWith(AndroidJUnit4::class)
class FreeEbookLibraryTest {

  @get:Rule val folder = TemporaryFolder()

  private val server = MockWebServer()
  private val store = EbooksStore(MemoryDataStore(emptyList()))
  private val removedStore = RemovedFreeEbooksStore(MemoryDataStore(emptyList()))
  private lateinit var books: File
  private lateinit var covers: File
  private lateinit var library: FreeEbookLibrary

  @Before
  fun setUp() {
    server.start()
    books = folder.newFolder("freeEbooks")
    covers = folder.newFolder("ebookCovers")
    library =
      FreeEbookLibrary(
        ebooksStore = store,
        removedStore = removedStore,
        okHttpClient = OkHttpClient(),
        bookFolder = books,
        coverFolder = covers,
      )
  }

  @After
  fun tearDown() {
    server.close()
  }

  private val frankenstein = FreeEbook("84", "Frankenstein", "Mary Wollstonecraft Shelley")

  private fun detail() =
    FreeEbookDetail(
      book = frankenstein,
      epubUrl = server.url("/ebooks/84.epub3.images").toString(),
      coverUrl = server.url("/cache/epub/84/pg84.cover.medium.jpg").toString(),
    )

  private fun epub() =
    MockResponse(headers = headersOf("Content-Type", "application/epub+zip"), body = "epub")

  private fun cover() =
    MockResponse(headers = headersOf("Content-Type", "image/jpeg"), body = "jpg")

  private suspend fun stored(): List<Ebook> = store.data.first()

  @Test
  fun `add, the EPUB and its cover download and the ebook is in the library`() = runTest {
    server.enqueue(epub())
    server.enqueue(cover())

    val uri = library.add(detail())

    val ebook = stored().single()
    assertEquals(expected = uri, actual = ebook.uri)
    assertEquals(expected = File(books, "84.epub").path, actual = uri.path)
    assertEquals(expected = "epub", actual = File(uri.path!!).readText())
    assertEquals(expected = "Frankenstein", actual = ebook.name)
    assertEquals(expected = "Mary Wollstonecraft Shelley", actual = ebook.author)
    assertEquals(expected = EbookFormat.Epub, actual = ebook.format)
    assertEquals(expected = "jpg", actual = File(ebook.cover!!).readText())
    assertEquals(expected = covers, actual = File(ebook.cover!!).parentFile)
    assertTrue(ebook.metadataRead)
    assertTrue(ebook.isFreeEbook)
    assertEquals(expected = "84", actual = ebook.opdsSource?.entryId)
    assertEquals(expected = setOf("84"), actual = library.ids.first())
    assertTrue(library.hasBooks.first())
    assertEquals(expected = listOf("84.epub"), actual = books.list()!!.toList())
  }

  @Test
  fun `a cover that doesn't load, the ebook comes without one and the scan reads it from the book`() =
    runTest {
      server.enqueue(epub())
      server.enqueue(MockResponse(code = 404))

      val _ = library.add(detail())

      val ebook = stored().single()
      assertNull(ebook.cover)
      assertFalse(ebook.metadataRead)
    }

  @Test
  fun `an error page in place of the book, nothing goes into the library`() = runTest {
    server.enqueue(MockResponse(headers = headersOf("Content-Type", "text/html"), body = "<html/>"))

    assertFailsWith<IOException> { library.add(detail()) }

    assertEquals(expected = emptyList(), actual = stored())
    assertEquals(expected = emptyList(), actual = books.list()!!.toList())
  }

  @Test
  fun `a server error, nothing goes into the library`() = runTest {
    server.enqueue(MockResponse(code = 500))

    assertFailsWith<IOException> { library.add(detail()) }

    assertEquals(expected = emptyList(), actual = stored())
  }

  @Test
  fun `an ebook in the library is not downloaded a second time`() = runTest {
    server.enqueue(epub())
    server.enqueue(cover())
    val first = library.add(detail())

    val second = library.add(detail())

    assertEquals(expected = first, actual = second)
    assertEquals(expected = 2, actual = server.requestCount)
    assertEquals(expected = 1, actual = stored().size)
  }

  @Test
  fun `remove, the ebook leaves the library and the file stays, undo brings it back with its place`() =
    runTest {
      server.enqueue(epub())
      server.enqueue(cover())
      val uri = library.add(detail())
      val place = EbookPosition(section = 4, offset = 99)
      store.updateData { ebooks -> ebooks.map { it.copy(position = place, progress = 0.3F) } }

      val removed = library.remove(uri)

      assertEquals(expected = uri, actual = removed?.uri)
      assertEquals(expected = emptyList(), actual = stored())
      assertEquals(expected = emptySet(), actual = library.ids.first())
      assertTrue(File(uri.path!!).exists())

      library.restore(uri)

      val back = stored().single()
      assertEquals(expected = place, actual = back.position)
      assertEquals(expected = 0.3F, actual = back.progress)
      assertEquals(expected = emptyList(), actual = removedStore.data.first())
    }

  @Test
  fun `a removed ebook, add it again from the free books, it comes back with its place and no download`() =
    runTest {
      server.enqueue(epub())
      server.enqueue(cover())
      val uri = library.add(detail())
      val place = EbookPosition(section = 7, offset = 1)
      store.updateData { ebooks -> ebooks.map { it.copy(position = place) } }
      val _ = library.remove(uri)

      val again = library.add(detail())

      assertEquals(expected = uri, actual = again)
      assertEquals(expected = place, actual = stored().single().position)
      assertEquals(expected = 2, actual = server.requestCount)
    }

  @Test
  fun `a removed ebook whose file is gone downloads again`() = runTest {
    server.enqueue(epub())
    server.enqueue(cover())
    val uri = library.add(detail())
    val _ = library.remove(uri)
    File(uri.path!!).delete()
    server.enqueue(epub())
    server.enqueue(cover())

    val _ = library.add(detail())

    assertEquals(expected = 4, actual = server.requestCount)
    assertEquals(expected = 1, actual = stored().size)
    assertEquals(expected = emptyList(), actual = removedStore.data.first())
  }

  @Test
  fun `a restore without the files, the ebook downloads again and keeps its place`() = runTest {
    server.enqueue(epub())
    server.enqueue(cover())
    val uri = library.add(detail())
    val place = EbookPosition(section = 7, offset = 1)
    store.updateData { ebooks -> ebooks.map { it.copy(position = place, available = false) } }
    File(uri.path!!).delete()
    server.enqueue(epub())

    assertTrue(library.downloadMissing())

    assertEquals(expected = "epub", actual = File(uri.path!!).readText())
    assertEquals(expected = place, actual = stored().single().position)
    assertTrue(stored().single().available)
    assertFalse(library.downloadMissing())
    assertEquals(expected = 3, actual = server.requestCount)
  }

  @Test
  fun `a restore while offline, the ebook stays and downloads on a later start`() = runTest {
    server.enqueue(epub())
    server.enqueue(cover())
    val uri = library.add(detail())
    File(uri.path!!).delete()
    server.enqueue(MockResponse(code = 500))
    server.enqueue(epub())

    assertFalse(library.downloadMissing())
    assertEquals(expected = 1, actual = stored().size)

    assertTrue(library.downloadMissing())
    assertTrue(File(uri.path!!).exists())
  }

  @Test
  fun `an ebook in the library whose file is gone downloads again from the free books`() = runTest {
    server.enqueue(epub())
    server.enqueue(cover())
    val uri = library.add(detail())
    File(uri.path!!).delete()
    server.enqueue(epub())

    assertEquals(expected = uri, actual = library.add(detail()))

    assertTrue(File(uri.path!!).exists())
    assertEquals(expected = 1, actual = stored().size)
  }

  @Test
  fun `a book of the listener is no free ebook and remove leaves it alone`() = runTest {
    val own =
      Ebook(uri = File(folder.root, "own.epub").toUri(), name = "Own", format = EbookFormat.Epub)
    store.updateData { listOf(own) }

    assertNull(library.remove(own.uri))

    assertEquals(expected = listOf(own), actual = stored())
    assertFalse(own.isFreeEbook)
    assertFalse(library.hasBooks.first())
  }
}

private fun File.toUri() = android.net.Uri.fromFile(this)
