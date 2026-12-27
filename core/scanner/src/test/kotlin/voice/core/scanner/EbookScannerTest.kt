package voice.core.scanner

import android.app.Application
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import voice.core.data.BookId
import voice.core.data.Ebook
import voice.core.data.EbookFormat
import voice.core.data.EbookPosition
import voice.core.data.OpdsSource
import voice.core.data.repo.ListeningStatsRepo
import voice.core.data.store.EbooksStore
import voice.core.documentfile.FileBasedDocumentFile
import voice.core.playback.EbookPlayback
import voice.core.playback.EbookPlaybackState
import voice.core.store.Store

@RunWith(AndroidJUnit4::class)
class EbookScannerTest {

  private val context = ApplicationProvider.getApplicationContext<Application>()
  private val coverBytes = byteArrayOf(1, 2, 3)
  private val coverFolder = File(context.filesDir, "ebookCovers")
  private val customCoverFolder = File(context.filesDir, "customEbookCovers")
  private val epubFile = File(context.cacheDir, "orbit.epub").apply { writeBytes(epub()) }
  private val store =
    EbooksStore(
      Store(
        listOf(
          Ebook(
            uri = epubFile.toUri(),
            name = "The Quiet Orbit",
            format = EbookFormat.Epub,
            opdsSource = OpdsSource(catalogId = "c", entryId = "e", acquisitionUrl = "u"),
          ),
        ),
      ),
    )
  private val stats = mockk<ListeningStatsRepo>(relaxUnitFun = true)
  private val readAloud = MutableStateFlow<EbookPlaybackState?>(null)
  private val ebookPlayback = mockk<EbookPlayback> { every { state } returns readAloud }
  private val scanner = EbookScanner(store, context, stats, ebookPlayback)
  private val moved = File(context.cacheDir, "moved/orbit.epub")

  @AfterTest
  fun tearDown() {
    coverFolder.deleteRecursively()
    customCoverFolder.deleteRecursively()
    epubFile.delete()
    moved.parentFile!!.deleteRecursively()
  }

  @Test
  fun `a book whose file moved keeps its place, marks, name and reading time`() = runTest {
    readInLibrary()
    val before = store.data.first().single()
    moveFile()

    scanner.scan(listOf(FileBasedDocumentFile(moved)))

    assertEquals(
      expected = before.copy(uri = moved.toUri()),
      actual = store.data.first().single(),
    )
    coVerify(exactly = 1) {
      stats.moveEbook(from = BookId(epubFile.toUri()), to = BookId(moved.toUri()))
    }
  }

  @Test
  fun `a copy of a book that is still there starts fresh`() = runTest {
    readInLibrary()
    epubFile.copyTo(moved)

    scanner.scan(listOf(FileBasedDocumentFile(epubFile), FileBasedDocumentFile(moved)))

    val progress = store.data.first().associate { it.uri to it.progress }
    assertEquals(
      expected = mapOf(epubFile.toUri() to 0.4F, moved.toUri() to 0F),
      actual = progress,
    )
    coVerify(exactly = 0) { stats.moveEbook(any(), any()) }
  }

  @Test
  fun `another file with the same name doesn't take the place of a missing book`() = runTest {
    readInLibrary()
    moveFile()
    moved.appendBytes(byteArrayOf(0))

    scanner.scan(listOf(FileBasedDocumentFile(moved)))

    val books = store.data.first().associateBy { it.uri }
    assertEquals(expected = 0F, actual = books.getValue(moved.toUri()).progress)
    assertEquals(expected = 0.4F, actual = books.getValue(epubFile.toUri()).progress)
    assertFalse(books.getValue(epubFile.toUri()).available)
  }

  @Test
  fun `a book that is read aloud moves with a later scan`() = runTest {
    readInLibrary()
    moveFile()
    readAloud.value = mockk { every { book } returns epubFile.toUri() }
    scanner.scan(listOf(FileBasedDocumentFile(moved)))
    assertEquals(expected = epubFile.toUri(), actual = store.data.first().single().uri)

    readAloud.value = null
    scanner.scan(listOf(FileBasedDocumentFile(moved)))

    val book = store.data.first().single()
    assertEquals(expected = moved.toUri(), actual = book.uri)
    assertEquals(expected = 0.4F, actual = book.progress)
    assertTrue(book.available)
  }

  private suspend fun readInLibrary() {
    store.updateData { ebooks -> ebooks.map { it.copy(opdsSource = null) } }
    scanner.scan(listOf(FileBasedDocumentFile(epubFile)))
    store.updateData { ebooks ->
      ebooks.map {
        it.copy(
          position = EbookPosition(section = 2, offset = 7),
          progress = 0.4F,
          lastOpened = 1_000,
          positionModified = 1_000,
          customName = "Mine",
          bookmarks = listOf(EbookPosition(section = 1)),
        )
      }
    }
  }

  private fun moveFile() {
    epubFile.copyTo(moved)
    epubFile.delete()
  }

  @Test
  fun `a cover that can't be saved is skipped, and a later scan saves it`() = runTest {
    // a file where the cover folder belongs makes saving a cover fail, like a full phone
    coverFolder.deleteRecursively()
    coverFolder.writeText("")

    scanner.scan(emptyList())

    val skipped = store.data.first().single()
    assertNull(skipped.cover)
    assertEquals(expected = "Mara Quill", actual = skipped.author)
    assertFalse(skipped.metadataRead)

    coverFolder.delete()
    scanner.scan(emptyList())

    val saved = store.data.first().single()
    assertTrue(saved.metadataRead)
    assertContentEquals(expected = coverBytes, actual = File(saved.cover!!).readBytes())
  }

  @Test
  fun `the size of a known book is filled in and follows the file`() = runTest {
    val file = FileBasedDocumentFile(epubFile)
    assertEquals(expected = 0, actual = store.data.first().single().fileSize)
    store.updateData { ebooks -> ebooks.map { it.copy(opdsSource = null, progress = 0.5F) } }

    scanner.scan(listOf(file))
    val scanned = store.data.first().single()
    assertEquals(expected = epubFile.length(), actual = scanned.fileSize)
    assertEquals(expected = 0.5F, actual = scanned.progress)

    epubFile.appendBytes(byteArrayOf(0))
    scanner.scan(listOf(FileBasedDocumentFile(epubFile)))
    assertEquals(expected = epubFile.length(), actual = store.data.first().single().fileSize)
  }

  @Test
  fun `a cover gone after a restore is read from the book again, and the place stays`() = runTest {
    scanner.scan(emptyList())
    val place = EbookPosition(section = 2, offset = 7)
    store.updateData { ebooks -> ebooks.map { it.copy(position = place, progress = 0.4F) } }
    val before = store.data.first().single()
    coverFolder.deleteRecursively()

    scanner.scan(emptyList())

    val after = store.data.first().single()
    assertContentEquals(expected = coverBytes, actual = File(after.cover!!).readBytes())
    assertEquals(expected = before.copy(cover = after.cover), actual = after)
  }

  @Test
  fun `a cover that is there is not read again`() = runTest {
    scanner.scan(emptyList())
    val before = store.data.first().single()

    scanner.scan(emptyList())

    assertEquals(expected = before, actual = store.data.first().single())
    assertEquals(expected = 1, actual = coverFolder.list()!!.size)
  }

  @Test
  fun `a picked cover moves to the folder that is backed up`() = runTest {
    val picked = coverFolder.apply { mkdirs() }.resolve("picked").apply { writeText("picked") }
    store.updateData { ebooks -> ebooks.map { it.copy(customCover = picked.absolutePath) } }

    scanner.scan(emptyList())
    scanner.scan(emptyList())

    val moved = File(store.data.first().single().customCover!!)
    assertEquals(expected = customCoverFolder, actual = moved.parentFile)
    assertEquals(expected = "picked", actual = moved.readText())
    assertFalse(picked.exists())
  }

  @Test
  fun `a picked cover that is gone gives way to the one in the book`() = runTest {
    store.updateData { ebooks ->
      ebooks.map { it.copy(customCover = File(coverFolder, "gone").absolutePath) }
    }

    scanner.scan(emptyList())

    val saved = store.data.first().single()
    assertNull(saved.customCover)
    assertContentEquals(expected = coverBytes, actual = File(saved.shownCover!!).readBytes())
  }

  private fun epub(): ByteArray {
    val files =
      mapOf(
        "META-INF/container.xml" to
          """<container><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>""",
        "OEBPS/content.opf" to
          """
          <package xmlns="http://www.idpf.org/2007/opf">
            <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
              <dc:title>The Quiet Orbit</dc:title>
              <dc:creator>Mara Quill</dc:creator>
              <meta name="cover" content="cover"/>
            </metadata>
            <manifest>
              <item id="cover" href="images/cover.jpg" media-type="image/jpeg"/>
              <item id="one" href="text/one.xhtml" media-type="application/xhtml+xml"/>
            </manifest>
            <spine><itemref idref="one"/></spine>
          </package>
          """
            .trimIndent(),
        "OEBPS/text/one.xhtml" to "<html><body><p>First line.</p></body></html>",
      )
    val bytes = ByteArrayOutputStream()
    ZipOutputStream(bytes).use { zip ->
      files.forEach { (name, content) ->
        zip.putNextEntry(ZipEntry(name))
        zip.write(content.toByteArray())
      }
      zip.putNextEntry(ZipEntry("OEBPS/images/cover.jpg"))
      zip.write(coverBytes)
    }
    return bytes.toByteArray()
  }
}
