package voice.features.folderPicker.addcontent

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.runner.RunWith
import voice.core.ui.VoiceTheme

@RunWith(AndroidJUnit4::class)
class FolderHelpCardTest {

  @get:Rule val compose = createComposeRule()

  @Test
  fun `the help card, no audiobooks yet, the LibriVox tip and the button find free books`() {
    var opened = 0
    compose.setContent {
      VoiceTheme {
        FolderHelpCard(
          help = FolderHelp.PickerClosed,
          answer = FolderHelpAnswer.NoFiles,
          onAnswer = {},
          onLibriVox = {},
          onFindFreeBooks = { opened++ },
        )
      }
    }

    compose
      .onNodeWithText(
        "Pageturner plays audiobook files from your phone. LibriVox has thousands of free ones " +
          "to download.",
      )
      .assertExists()
    compose.onNodeWithText("Find free books").performClick()

    assertEquals(expected = 1, actual = opened)
  }
}
