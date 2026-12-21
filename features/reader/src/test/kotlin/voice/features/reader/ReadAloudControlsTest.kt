package voice.features.reader

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.runner.RunWith
import voice.core.strings.R as StringsR
import voice.core.ui.VoiceTheme

@RunWith(AndroidJUnit4::class)
class ReadAloudControlsTest {

  @get:Rule val compose = createComposeRule()

  @Test
  fun `the buttons skip, pause, play and close`() {
    val clicks = mutableListOf<String>()
    var playing by mutableStateOf(true)
    compose.setContent {
      VoiceTheme {
        ReadAloudControls(
          playing = playing,
          onPlayPauseClick = {
            clicks += if (playing) "pause" else "play"
            playing = !playing
          },
          onSkipClick = { forward -> clicks += if (forward) "forward" else "back" },
          onCloseClick = { clicks += "close" },
        )
      }
    }

    click(StringsR.string.playback_action_rewind)
    click(StringsR.string.playback_action_pause)
    click(StringsR.string.playback_action_play)
    click(StringsR.string.playback_action_fast_forward)
    click(StringsR.string.reader_stop_reading_aloud)

    assertEquals(
      expected = listOf("back", "pause", "play", "forward", "close"),
      actual = clicks,
    )
  }

  private fun click(@StringRes description: Int) {
    val text = ApplicationProvider.getApplicationContext<Context>().getString(description)
    compose.onNodeWithContentDescription(text).performClick()
    compose.waitForIdle()
  }
}
