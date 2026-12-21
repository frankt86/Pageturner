package voice.core.opds.download

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.runner.RunWith
import voice.core.data.Ebook
import voice.core.data.EbookFormat
import voice.core.data.EbookPosition
import voice.core.data.Highlight
import voice.core.data.OpdsSource
import voice.core.data.ReadiumHighlight

@RunWith(AndroidJUnit4::class)
class DownloadedAgainTest {

  private val source = OpdsSource(catalogId = "c", entryId = "e", acquisitionUrl = "u")

  @Test
  fun `a book downloaded again keeps its place, marks and names, also if a scan found it first`() {
    val read =
      Ebook(
        uri = Uri.parse("file:///files/opds/book.epub"),
        name = "Old",
        format = EbookFormat.Epub,
        available = false,
        position = EbookPosition(section = 4, offset = 20),
        progress = 0.5F,
        positionModified = 9,
        lastOpened = 10,
        bookmarks = listOf(EbookPosition(1, 2)),
        highlights = listOf(Highlight(section = 1, start = 2, end = 3)),
        readiumLocator = "here",
        readiumBookmarks = listOf("there"),
        readiumHighlights = listOf(ReadiumHighlight("marked")),
        customName = "Mine",
        opdsSource = source.copy(syncedPosition = 8),
      )
    val uri = Uri.parse("content://books/book.epub")
    val scanned = Ebook(uri = uri, name = "book", format = EbookFormat.Epub)
    val downloaded = scanned.copy(name = "New", opdsSource = source)

    val added = downloaded.keepingWhatTheListenerDid(listOf(scanned, read))

    assertEquals(
      read.copy(uri = uri, name = "New", available = true),
      added,
    )
  }
}
