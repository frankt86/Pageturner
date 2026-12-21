package voice.features.reader

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.positions
import voice.core.data.Ebook
import voice.core.data.EbookFormat
import voice.core.data.EbookPosition
import voice.core.data.Highlight
import voice.core.data.HighlightColor
import voice.core.data.ReadiumHighlight
import voice.core.ebook.EpubBook
import voice.core.ebook.EpubChapter
import voice.core.ebook.parseEpub
import voice.core.ebook.writePlainEpub

@RunWith(AndroidJUnit4::class)
class OldPlacesTest {

  @get:Rule val folder = TemporaryFolder()

  private val first = "The station was quiet.\n\nNobody had slept."
  private val second = "x ".repeat(3_000).trim() + "\n\nThe orbit held.\n\nThen it did not."
  private lateinit var file: File
  private lateinit var publication: Publication
  private lateinit var positions: List<Locator>
  private lateinit var text: BookText

  @BeforeTest
  fun openBook() = runBlocking {
    file = folder.newFile("book.epub")
    file.outputStream().use { writePlainEpub(testBook(first, second), it) }
    publication =
      assertNotNull(
        openPublication(ApplicationProvider.getApplicationContext(), Uri.fromFile(file)),
      )
    positions = publication.positions()
    val epub = parseEpub(file.inputStream())
    text =
      BookText(
        title = epub.title,
        chapters = epub.chapters.map { it.text },
        chapterTitles = epub.chapters.map { it.title },
        paths = epub.chapters.map { it.path },
      )
  }

  @AfterTest
  fun closeBook() {
    publication.close()
  }

  private val ebook: Ebook
    get() =
      Ebook(
        uri = Uri.fromFile(file),
        name = "Book",
        format = EbookFormat.Epub,
        positionModified = 77,
      )

  @Test
  fun `a highlight finds its text in the book`() {
    val start = second.indexOf("The orbit")
    val old =
      ebook.copy(
        highlights =
          listOf(Highlight(1, start, start + 15, HighlightColor.Green, note = "Remember")),
      )
    assertTrue(old.hasOldPlaces)

    val converted = old.withoutOldPlaces(text, positions)

    assertFalse(converted.hasOldPlaces)
    val highlight = converted.readiumHighlights.single()
    assertEquals(HighlightColor.Green, highlight.color)
    assertEquals("Remember", highlight.note)
    val locator = highlight.locator.toLocator()!!
    assertEquals("The orbit held.", locator.text.highlight)
    assertEquals(publication.readingOrder[1].url(), locator.href)
    assertTrue(locator.text.before!!.endsWith("x\n"))
    assertEquals("\nThen it did not.", locator.text.after)
    assertTrue(locator.locations.progression!! > 0.9)
    assertTrue(locator.locations.totalProgression!! > 0.9)
    assertEquals(positions.size, locator.locations.position)
  }

  @Test
  fun `the place and the bookmarks go to the start of their page`() {
    val start = first.indexOf("Nobody")
    val converted =
      ebook
        .copy(position = EbookPosition(0, start), bookmarks = listOf(EbookPosition(1, 0)))
        .withoutOldPlaces(text, positions)

    assertEquals("Nobody had slept.", converted.readiumLocator!!.toLocator()!!.text.highlight)
    val bookmark = converted.readiumBookmarks.single().toLocator()!!
    assertEquals(publication.readingOrder[1].url(), bookmark.href)
    assertEquals(0.0, bookmark.locations.progression)
    assertEquals(60, bookmark.text.highlight!!.length)
    assertEquals(EbookPosition(), converted.position)
    assertEquals(77, converted.positionModified)
  }

  @Test
  fun `the newer of the two places wins`() {
    val saved =
      positions.first().copyWithLocations(progression = 0.5, totalProgression = 0.25).toJsonString()
    val old = ebook.copy(position = EbookPosition(1, 0), readiumLocator = saved)

    val readLast = old.copy(progress = 0.25F).withoutOldPlaces(text, positions)
    assertEquals(saved, readLast.readiumLocator)

    val readBefore = old.copy(progress = 0.6F).withoutOldPlaces(text, positions)
    assertEquals(
      publication.readingOrder[1].url(),
      readBefore.readiumLocator!!.toLocator()!!.href,
    )
  }

  @Test
  fun `the marks join the ones there in the order of the book and only once`() {
    val old =
      ebook.copy(
        bookmarks = listOf(EbookPosition(1, 0), EbookPosition(0, 0)),
        highlights = listOf(Highlight(0, 0, 11, HighlightColor.Blue)),
      )
    val converted = old.withoutOldPlaces(text, positions)
    assertEquals(
      publication.readingOrder.map { it.url() },
      converted.readiumBookmarks.map { it.toLocator()!!.href },
    )

    // another phone already moved the same marks and sent them here
    val again =
      old
        .copy(
          readiumBookmarks = converted.readiumBookmarks,
          readiumHighlights = converted.readiumHighlights,
        )
        .withoutOldPlaces(text, positions)
    assertEquals(converted, again)
  }

  @Test
  fun `a mark in a chapter that's gone stays as it was`() {
    val lost = EbookPosition(9, 5)
    val highlight = Highlight(9, 0, 4, HighlightColor.Pink)
    val kept = ReadiumHighlight(positions.first().toJsonString(), HighlightColor.Yellow)
    val converted =
      ebook
        .copy(
          bookmarks = listOf(lost),
          highlights = listOf(highlight),
          readiumHighlights = listOf(kept),
        )
        .withoutOldPlaces(text, positions)
    assertEquals(listOf(lost), converted.bookmarks)
    assertEquals(listOf(highlight), converted.highlights)
    assertEquals(listOf(kept), converted.readiumHighlights)
  }

  @Test
  fun `a PDF keeps its places`() {
    assertFalse(
      ebook.copy(format = EbookFormat.Pdf, position = EbookPosition(3)).hasOldPlaces,
    )
  }
}

internal fun testBook(vararg chapters: String): EpubBook =
  EpubBook(
    title = "The Quiet Orbit",
    author = "Mara Quill",
    chapters =
      chapters.mapIndexed { index, text ->
        EpubChapter(title = "Chapter ${index + 1}", text = text, path = "")
      },
    cover = null,
  )
