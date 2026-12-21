package voice.features.reader

import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.services.positions
import voice.core.common.DispatcherProvider
import voice.core.data.Ebook
import voice.core.data.EbookPosition
import voice.core.ebook.writePlainEpub

@RunWith(AndroidJUnit4::class)
class ReadAloudBookTest {

  @get:Rule val folder = TemporaryFolder()

  private val file by lazy {
    folder.newFile("book.epub").also { file ->
      file.outputStream().use { writePlainEpub(testBook(LAUNCH, RETURN), it) }
    }
  }

  private suspend fun open(ebook: Ebook): Pair<ReadAloudBook, Ebook> {
    val environment = ReaderEnvironment(listOf(ebook), DispatcherProvider())
    val books =
      ReadAloudBooks(
        environment.application,
        ReadiumBooks(environment.application, environment.store),
        DispatcherProvider(),
      )
    return assertNotNull(books.open(ebook)) to environment.stored(ebook.uri)
  }

  @Test
  fun `each chapter is a section with its title and paragraphs`() = runBlocking {
    val (book, _) = open(ebook(file))

    assertEquals(expected = 2, actual = book.sectionCount)
    val section = book.section(1)
    assertEquals(expected = "Chapter 2", actual = section.title)
    assertEquals(expected = RETURN.replace("\n\n", "\n"), actual = section.text)
    book.close()
  }

  @Test
  fun `the place of a passage is found again in the same sentence`() = runBlocking {
    val (book, ebook) = open(ebook(file))
    val section = book.section(1)
    val start = section.text.indexOf("Then it did not.")

    val saved = book.save(ebook, section, start until section.text.length)

    val locator = assertNotNull(saved.readiumLocator?.toLocator())
    assertEquals(expected = "Then it did not.", actual = locator.text.highlight)
    assertEquals(expected = "Chapter 2", actual = locator.title)
    assertTrue(saved.progress in 0.4F..1F)
    assertEquals(expected = EbookPosition(1, start), actual = book.place(saved, from = null))
    book.close()
  }

  @Test
  fun `the page on screen wins over the saved place`() = runBlocking {
    val (book, ebook) = open(ebook(file))
    val saved = book.save(ebook, book.section(0), 0..10)
    val publication =
      assertNotNull(openPublication(ApplicationProvider.getApplicationContext(), file.toUri()))
    val page = publication.positions().last { it.href.toString().endsWith("chapter2.xhtml") }

    val place = book.place(saved, from = page.copyWithLocations(progression = 0.0))

    assertEquals(expected = EbookPosition(1, 0), actual = place)
    publication.close()
    book.close()
  }

  @Test
  fun `a book from the old plain text reader starts at its place`() = runBlocking {
    val offset = RETURN.indexOf("Then it did not.")
    val (book, ebook) = open(ebook(file).copy(position = EbookPosition(1, offset), progress = 0.9F))

    val place = book.place(ebook, from = null)

    val words = book.section(place.section).text.substring(place.offset)
    assertEquals(expected = "Then it did not.", actual = words)
    book.close()
  }

  @Test
  fun `a damaged book is read from its text`() = runBlocking {
    val damaged = folder.newFile("damaged.epub")
    withoutContainer(damaged)

    val (book, _) = open(ebook(damaged))

    assertEquals(expected = LAUNCH, actual = book.section(0).text)
    book.close()
  }

  private fun withoutContainer(target: File) {
    ZipFile(file).use { zip ->
      ZipOutputStream(target.outputStream()).use { out ->
        zip
          .entries()
          .asSequence()
          .filter { it.name != "META-INF/container.xml" }
          .forEach { entry ->
            out.putNextEntry(ZipEntry(entry.name))
            val _ = zip.getInputStream(entry).use { it.copyTo(out) }
          }
      }
    }
  }

  private companion object {
    const val LAUNCH = "The station was quiet."
    const val RETURN = "The orbit held for a year.\n\nNobody had slept. Then it did not."
  }
}
