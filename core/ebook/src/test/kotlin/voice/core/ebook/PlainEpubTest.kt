package voice.core.ebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlainEpubTest {

  @Test
  fun `the text comes back from the plain book as it was`() {
    val book =
      EpubBook(
        title = "Salt & <Pepper>",
        author = "Mara Quill",
        chapters =
          listOf(
            EpubChapter("Launch", "First & last.\n\nSecond <line>.", path = "one.xhtml"),
            EpubChapter(null, "Third line.", path = "two.xhtml"),
          ),
        cover = null,
      )
    val output = ByteArrayOutputStream()
    writePlainEpub(book, output)

    val read = parseEpub(output.toByteArray().inputStream())

    assertEquals("Salt & <Pepper>", read.title)
    assertEquals("Mara Quill", read.author)
    assertEquals(book.chapters.map { it.text }, read.chapters.map { it.text })
    assertEquals(listOf("Launch", null), read.chapters.map { it.title })
    assertEquals(
      listOf("OEBPS/chapter1.xhtml", "OEBPS/chapter2.xhtml"),
      read.chapters.map { it.path },
    )
  }
}
