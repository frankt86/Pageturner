package voice.features.widget

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import org.junit.runner.RunWith
import voice.core.data.Ebook
import voice.core.data.EbookFormat

@RunWith(AndroidJUnit4::class)
class ShelfEbooksTest {

  @Test
  fun `ebooks in progress sit between the audiobooks by when they were last read`() {
    val listened =
      book(positionInChapter = 1_000, lastPlayedAt = Instant.fromEpochMilliseconds(2_000))
    val older = book(positionInChapter = 1_000, lastPlayedAt = Instant.fromEpochMilliseconds(500))
    val reading = ebook("reading", lastOpened = 1_000, progress = 0.4F)
    val unopened = ebook("unopened", lastOpened = 0, progress = 0F)
    val finished = ebook("finished", lastOpened = 3_000, progress = 1F)
    val hidden = ebook("hidden", lastOpened = 3_000, progress = 0.2F).copy(hidden = true)

    val shelf =
      shelfBooks(
        listOf(listened, older),
        listOf(reading, unopened, finished, hidden),
        currentBookId = null,
        playing = false,
      )

    assertEquals(
      listOf(
        ShelfTarget.Audiobook(listened.id),
        ShelfTarget.Ebook(reading.uri.toString()),
        ShelfTarget.Audiobook(older.id),
      ),
      shelf.map { it.target },
    )
    assertEquals(0.4F, shelf[1].progress)
  }

  private fun ebook(
    name: String,
    lastOpened: Long,
    progress: Float,
  ) =
    Ebook(
      uri = Uri.parse("content://books/$name.epub"),
      name = name,
      format = EbookFormat.Epub,
      lastOpened = lastOpened,
      progress = progress,
    )
}
