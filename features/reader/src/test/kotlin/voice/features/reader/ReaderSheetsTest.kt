package voice.features.reader

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.annotation.Config
import voice.core.data.HighlightColor
import voice.core.data.ReaderSettings
import voice.core.ui.VoiceTheme

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h1600dp")
class ReaderSheetsTest {

  @get:Rule val compose = createComposeRule()

  private val heart = NaturalSpeaker(3, "Heart", "en-us")
  private val bella = NaturalSpeaker(2, "Bella", "en-us")
  private val voice =
    VoiceState(
      natural = true,
      naturalReady = true,
      downloadProgress = null,
      downloadFailed = false,
      speechRate = 1.2F,
      speakers = listOf(heart, bella),
      speaker = heart,
    )

  private val highlight =
    LocatedHighlight(
      locator =
        Locator(
          href = Url("two.xhtml")!!,
          mediaType = MediaType.XHTML,
          text = Locator.Text(highlight = "The harbor"),
        ),
      color = HighlightColor.Yellow,
      note = null,
    )

  private fun setContent(content: @Composable () -> Unit) {
    compose.setContent { VoiceTheme { content() } }
  }

  private fun setReadAloudSheet(
    voice: VoiceState,
    onSpeakerSelect: (NaturalSpeaker) -> Unit = {},
    onSleepTimerSelect: (ReadAloudTimer?) -> Unit = {},
    onVoiceSelect: (Boolean) -> Unit = {},
    onStartClick: () -> Unit = {},
  ) = setContent {
    ReadAloudSheet(
      scale = 1F,
      voice = voice,
      onVoiceSelect = onVoiceSelect,
      onSpeakerSelect = onSpeakerSelect,
      onSpeechRateChange = {},
      onSleepTimerSelect = onSleepTimerSelect,
      onStartClick = onStartClick,
      onDismiss = {},
    )
  }

  @Test
  fun `the natural voice is ready, pick a speaker and a sleep timer`() {
    val speakers = mutableListOf<NaturalSpeaker>()
    val timers = mutableListOf<ReadAloudTimer?>()
    setReadAloudSheet(
      voice.copy(sleepTimer = ReadAloudTimer.Minutes(15)),
      onSpeakerSelect = { speakers += it },
      onSleepTimerSelect = { timers += it },
    )

    compose.onNodeWithText("Heart").assertIsSelected()
    compose.onNodeWithText("Bella").performClick()
    compose.onNodeWithText("End of Chapter").performScrollTo().performClick()
    compose.onNodeWithText("15 minutes").performScrollTo().assertIsSelected().performClick()
    compose.onNodeWithText("1.2×").assertExists()
    compose.onNodeWithText("Start reading").assertIsEnabled()

    assertEquals(expected = listOf(bella), actual = speakers)
    assertEquals(
      expected = listOf<ReadAloudTimer?>(ReadAloudTimer.EndOfChapter, null),
      actual = timers,
    )
  }

  @Test
  fun `the natural voice downloads, the sheet shows how far and can't start yet`() {
    setReadAloudSheet(voice.copy(naturalReady = false, downloadProgress = 0.42F))

    compose.onNodeWithText("Downloading the voice… 42%").assertExists()
    compose.onNodeWithText("Heart").assertDoesNotExist()
    compose.onNodeWithText("Start reading").assertIsNotEnabled()
  }

  @Test
  fun `the natural voice didn't download, tap to try again`() {
    var tries = 0
    setReadAloudSheet(
      voice.copy(naturalReady = false, downloadFailed = true),
      onVoiceSelect = { if (it) tries++ },
    )

    compose.onNodeWithText("The voice couldn't be downloaded. Tap to try again.").performClick()

    assertEquals(expected = 1, actual = tries)
  }

  @Test
  fun `search in the book, tap the result, and other words find nothing`() {
    val clicked = mutableListOf<String>()
    setContent {
      SearchSheet(
        scale = 1F,
        search = { query -> listOf("harbor").filter { it == query } },
        resultTitle = { "Return" },
        resultSnippet = { SearchSnippet("The harbor was quiet.", matchStart = 4, matchEnd = 10) },
        onResultClick = { clicked += it },
        onDismiss = {},
      )
    }

    compose.onNodeWithText("Search in book").performTextInput("harbor")
    compose.mainClock.advanceTimeBy(400)
    compose.onNodeWithText("Return").assertExists()
    compose.onNodeWithText("The harbor was quiet.").performClick()
    assertEquals(expected = listOf("harbor"), actual = clicked)

    compose.onNodeWithText("harbor").performTextInput("x")
    compose.mainClock.advanceTimeBy(400)
    compose.onNodeWithText("No matches").assertExists()
    compose.onNodeWithText("Return").assertDoesNotExist()
  }

  @Test
  fun `change the color of a highlight and add a note, done keeps both`() {
    val done = mutableListOf<Pair<HighlightColor, String?>>()
    setContent {
      HighlightSheet(
        scale = 1F,
        highlight = highlight,
        highlightNames = mapOf(HighlightColor.Blue to "Places"),
        highlightOpacity = 0.4F,
        onDone = { color, note -> done += color to note },
        onDelete = {},
      )
    }

    compose.onNodeWithText("The harbor").assertExists()
    compose.onNodeWithContentDescription("Yellow").assertExists()
    compose.onNodeWithContentDescription("Places").performClick()
    compose.onNodeWithText("Note").performTextInput(" Look this up ")
    compose.onNodeWithText("Done").performClick()

    assertEquals(
      expected = listOf<Pair<HighlightColor, String?>>(HighlightColor.Blue to "Look this up"),
      actual = done,
    )
  }

  @Test
  fun `the controls, switch the volume keys off`() {
    val changes = mutableListOf<ReaderSettings>()
    setContent {
      ControlsSheet(
        scale = 1F,
        settings = ReaderSettings(),
        onSettingsChange = { changes += it },
        onDismiss = {},
      )
    }

    compose.onNodeWithText("Turn pages with the volume keys").performScrollTo().performClick()

    assertEquals(
      expected = listOf(ReaderSettings(volumeKeysTurnPages = false)),
      actual = changes,
    )
  }

  @Test
  @Config(qualifiers = "w800dp-h360dp-land")
  fun `a phone on its side, scroll to start reading aloud`() {
    var starts = 0
    setReadAloudSheet(voice, onStartClick = { starts++ })

    compose.onNodeWithText("Start reading").performScrollTo().assertIsDisplayed().performClick()

    assertEquals(expected = 1, actual = starts)
  }

  @Test
  @Config(qualifiers = "w800dp-h360dp-land")
  fun `a phone on its side, scroll to delete the highlight`() {
    var deletions = 0
    setContent {
      HighlightSheet(
        scale = 1F,
        highlight = highlight,
        highlightNames = emptyMap(),
        highlightOpacity = 0.4F,
        onDone = { _, _ -> },
        onDelete = { deletions++ },
      )
    }

    compose.onNodeWithText("Delete highlight").performScrollTo().assertIsDisplayed().performClick()

    assertEquals(expected = 1, actual = deletions)
  }
}
