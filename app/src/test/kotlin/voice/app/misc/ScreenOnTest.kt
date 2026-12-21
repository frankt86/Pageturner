package voice.app.misc

import android.app.Activity
import android.view.WindowManager
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import voice.core.playback.EbookPlayback
import voice.core.playback.EbookPlaybackState

@RunWith(AndroidJUnit4::class)
class ScreenOnTest {

  private val window = Robolectric.buildActivity(Activity::class.java).setup().get().window
  private val state = MutableStateFlow<EbookPlaybackState?>(null)
  private val playback =
    mockk<EbookPlayback> { every { this@mockk.state } returns this@ScreenOnTest.state }

  @Test
  fun `the screen stays on while a book is read aloud, not when it's paused or closed`() = runTest {
    backgroundScope.launch { window.stayOnWhileReadingAloud(playback) }

    fun staysOn(newState: EbookPlaybackState?): Boolean {
      state.value = newState
      runCurrent()
      return window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0
    }

    assertEquals(expected = false, actual = staysOn(null))
    assertEquals(expected = true, actual = staysOn(book(playing = true)))
    assertEquals(expected = false, actual = staysOn(book(playing = false)))
    assertEquals(expected = true, actual = staysOn(book(playing = true)))
    assertEquals(expected = false, actual = staysOn(null))
  }

  private fun book(playing: Boolean) =
    EbookPlaybackState(
      book = "content://books/emma.epub".toUri(),
      title = "Emma",
      author = null,
      cover = null,
      section = 0,
      chapter = null,
      playing = playing,
      position = 1.minutes,
      duration = 10.minutes,
    )
}
