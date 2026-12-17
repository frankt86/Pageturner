package voice.features.reader

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReadAloudMetadataTest {

  private val now =
    ReadAloudNow(
      book = Uri.parse("content://books/quiet-orbit.epub"),
      title = "The Quiet Orbit",
      author = "Mara Quill",
      cover = null,
      playing = true,
    )

  @Test
  fun `the notification shows the chapter read aloud like an audiobook chapter`() {
    val metadata = now.copy(chapter = "The Long Night").metadata()

    assertEquals("The Quiet Orbit", metadata.title)
    assertEquals("The Long Night", metadata.artist)
    assertEquals("Mara Quill", metadata.albumTitle)
    assertEquals("The Long Night", metadata.displayTitle)
    assertEquals("Mara Quill", metadata.subtitle)
  }

  @Test
  fun `without a chapter the notification shows the author`() {
    val metadata = now.metadata()

    assertEquals("The Quiet Orbit", metadata.title)
    assertEquals("Mara Quill", metadata.artist)
    assertNull(metadata.albumTitle)
    assertNull(metadata.displayTitle)
    assertNull(metadata.subtitle)
  }
}
