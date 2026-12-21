package voice.features.reader

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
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

  private val first = NaturalVoice("star02", NaturalVoice.Gender.Female)
  private val second = NaturalVoice("star04", NaturalVoice.Gender.Male)
  private val choice =
    VoiceChoice(voices = listOf(first, second), selected = first, status = VoiceStatus.Ready)
  private val voice = VoiceState(choice = choice, speechRate = 1.2F)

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
    onVoiceSelect: (NaturalVoice) -> Unit = {},
    onVoiceDownloadClick: () -> Unit = {},
    onSpeechServiceUpdateClick: () -> Unit = {},
    onSleepTimerSelect: (ReadAloudTimer?) -> Unit = {},
    onStartClick: () -> Unit = {},
  ) = setContent {
    ReadAloudSheet(
      scale = 1F,
      voice = voice,
      onVoiceSelect = onVoiceSelect,
      onVoiceDownloadClick = onVoiceDownloadClick,
      onSpeechServiceUpdateClick = onSpeechServiceUpdateClick,
      onSpeechRateChange = {},
      onSleepTimerSelect = onSleepTimerSelect,
      onStartClick = onStartClick,
      onDismiss = {},
    )
  }

  @Test
  fun `the voice is ready, pick another one and a sleep timer, and start`() {
    val voices = mutableListOf<NaturalVoice>()
    val timers = mutableListOf<ReadAloudTimer?>()
    var starts = 0
    setReadAloudSheet(
      voice.copy(sleepTimer = ReadAloudTimer.Minutes(15)),
      onVoiceSelect = { voices += it },
      onSleepTimerSelect = { timers += it },
      onStartClick = { starts++ },
    )

    compose.onNodeWithText("Female").assertExists()
    compose.onNodeWithText("Male").assertExists()
    compose.onNodeWithText("Voice 1").assertIsSelected()
    compose.onNodeWithText("Voice 2").performClick()
    compose.onNodeWithText("End of Chapter").performScrollTo().performClick()
    compose.onNodeWithText("15 minutes").performScrollTo().assertIsSelected().performClick()
    compose.onNodeWithText("1.2×").assertExists()
    compose.onNodeWithText("Start reading").performScrollTo().performClick()

    assertEquals(expected = listOf(second), actual = voices)
    assertEquals(
      expected = listOf<ReadAloudTimer?>(ReadAloudTimer.EndOfChapter, null),
      actual = timers,
    )
    assertEquals(expected = 1, actual = starts)
  }

  @Test
  fun `the voice downloads, the sheet shows how far and can't start yet`() {
    val status = VoiceStatus.Downloading(0.42F)
    setReadAloudSheet(voice.copy(choice = choice.copy(status = status)))

    compose.onNodeWithText("Downloading the voice… 42%").assertExists()
    compose.onNodeWithText("Start reading").assertIsNotEnabled()
  }

  @Test
  fun `the voice downloads and its size isn't known yet`() {
    val status = VoiceStatus.Downloading(progress = null)
    setReadAloudSheet(voice.copy(choice = choice.copy(status = status)))

    compose.onNodeWithText("Downloading…").assertExists()
    compose.onNodeWithText("Start reading").assertIsNotEnabled()
  }

  @Test
  fun `the voice didn't download, try again`() {
    var tries = 0
    setReadAloudSheet(
      voice.copy(choice = choice.copy(status = VoiceStatus.DownloadFailed("No space"))),
      onVoiceDownloadClick = { tries++ },
    )

    compose.onNodeWithText("The voice couldn't be downloaded. Tap to try again.").assertExists()
    compose.onNodeWithText("No space").assertExists()
    compose.onNodeWithText("Try again").performScrollTo().performClick()

    assertEquals(expected = 1, actual = tries)
  }

  private fun unavailable(cause: VoiceProblem.Cause) =
    voice.copy(
      choice = VoiceChoice(status = VoiceStatus.Unavailable(VoiceProblem(cause, "Reason 0"))),
    )

  @Test
  fun `the phone has no voice, the sheet says why and tries again`() {
    var tries = 0
    setReadAloudSheet(
      unavailable(VoiceProblem.Cause.Unsupported),
      onVoiceDownloadClick = { tries++ },
    )

    compose.onNodeWithText("Reading aloud isn't available on this device").assertExists()
    compose.onNodeWithText("Reason 0").assertExists()
    compose.onNodeWithText("Try again").performScrollTo().performClick()

    assertEquals(expected = 1, actual = tries)
  }

  @Test
  fun `the speech service is too old, update it`() {
    var updates = 0
    setReadAloudSheet(
      unavailable(VoiceProblem.Cause.SpeechServiceTooOld),
      onSpeechServiceUpdateClick = { updates++ },
    )

    compose
      .onNodeWithText("Reading aloud needs the newest version of Google's speech app.")
      .assertExists()
    compose.onNodeWithText("Update").performScrollTo().performClick()

    assertEquals(expected = 1, actual = updates)
  }

  @Test
  fun `the voice couldn't speak, the sheet says why and starts again`() {
    var starts = 0
    setReadAloudSheet(
      voice.copy(choice = choice.copy(status = VoiceStatus.SpeechFailed("No answer"))),
      onStartClick = { starts++ },
    )

    compose.onNodeWithText("The natural voice couldn't start.").assertExists()
    compose.onNodeWithText("No answer").assertExists()
    compose.onNodeWithText("Start reading").performScrollTo().performClick()

    assertEquals(expected = 1, actual = starts)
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
