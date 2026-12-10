package voice.features.widget

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.runner.RunWith
import voice.core.data.Ebook
import voice.core.data.EbookFormat

@RunWith(AndroidJUnit4::class)
class NowPlayingEbookTest {

  @Test
  fun `the ebook read after the audiobook played shows`() {
    val older = ebook("older", lastOpened = 1_000)
    val newer = ebook("newer", lastOpened = 2_000)

    assertEquals(newer, readingEbook(listOf(older, newer), audiobookLastPlayed = 1_500, false))
  }

  @Test
  fun `moving in the book counts as reading`() {
    val reading = ebook("reading", lastOpened = 1_000).copy(positionModified = 3_000)

    assertEquals(reading, readingEbook(listOf(reading), audiobookLastPlayed = 2_000, false))
  }

  @Test
  fun `the audiobook shows when it played last or plays now`() {
    val reading = ebook("reading", lastOpened = 2_000)

    assertNull(readingEbook(listOf(reading), audiobookLastPlayed = 3_000, playing = false))
    assertNull(readingEbook(listOf(reading), audiobookLastPlayed = 0, playing = true))
  }

  @Test
  fun `finished, hidden, missing and unopened ebooks don't show`() {
    val ebooks =
      listOf(
        ebook("finished", lastOpened = 1_000).copy(progress = 1F),
        ebook("hidden", lastOpened = 1_000).copy(hidden = true),
        ebook("missing", lastOpened = 1_000).copy(available = false),
        ebook("unopened", lastOpened = 0),
      )

    assertNull(readingEbook(ebooks, audiobookLastPlayed = 0, playing = false))
  }

  @Test
  fun `the widget shows the chapter and how much is read`() {
    val reading =
      ebook("reading", lastOpened = 1_000)
        .copy(
          progress = 0.426F,
          readiumLocator =
            """{"href":"ch3.xhtml","type":"application/xhtml+xml","title":"Loomings"}""",
        )

    val book = nowPlayingEbook(reading)

    assertEquals("Loomings", book.chapterName)
    assertEquals(0.43F, book.progress)
    assertEquals(reading.uri.toString(), book.ebook)
    assertEquals(false, book.playing)
  }

  @Test
  fun `a place without a title shows no chapter`() {
    assertNull(nowPlayingEbook(ebook("a", 1).copy(readiumLocator = "{}")).chapterName)
    assertNull(nowPlayingEbook(ebook("b", 1).copy(readiumLocator = "not json")).chapterName)
  }

  private fun ebook(
    name: String,
    lastOpened: Long,
  ) =
    Ebook(
      uri = Uri.parse("content://books/$name.epub"),
      name = name,
      format = EbookFormat.Epub,
      lastOpened = lastOpened,
      progress = 0.2F,
    )
}
