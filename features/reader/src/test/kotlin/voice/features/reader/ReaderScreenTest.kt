package voice.features.reader

import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import voice.core.common.DispatcherProvider
import voice.core.common.rootGraph
import voice.core.data.Ebook
import voice.core.data.EbookFormat
import voice.core.data.EbookPosition
import voice.core.data.EditionPlace
import voice.core.ebook.PdfOpenException
import voice.core.ebook.PdfProblem
import voice.core.ebook.openPdf
import voice.core.ui.VoiceTheme

/** The reader with its real view model and a PDF, as Readium's pages need a browser. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h1600dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReaderScreenTest {

  @get:Rule(order = 0) val folder = TemporaryFolder()
  @get:Rule(order = 1) val compose = createComposeRule()

  private val pdf by lazy { ebook(folder.newFile("book.pdf"), EbookFormat.Pdf) }

  @AfterTest
  fun tearDown() {
    unmockkAll()
  }

  private fun setContent(
    uri: Uri,
    vararg ebooks: Ebook,
    voices: List<NaturalVoice>? = null,
  ): ReaderEnvironment {
    val environment = ReaderEnvironment(ebooks.toList(), DispatcherProvider())
    if (voices != null) environment.voiceCatalog.voices = voices
    rootGraph =
      object : ReaderGraph {
        override val readerViewModelFactory =
          object : ReaderViewModel.Factory {
            override fun create(
              uri: Uri,
              start: EditionPlace?,
            ): ReaderViewModel = environment.viewModel(uri, start)
          }
      }
    compose.setContent {
      VoiceTheme {
        ReaderScreen(uri = uri, start = null)
      }
    }
    return environment
  }

  private fun waitForDescription(description: String) {
    compose.waitUntil(10_000) {
      compose.onAllNodes(hasContentDescription(description)).fetchSemanticsNodes().isNotEmpty()
    }
  }

  private fun waitForText(text: String) {
    compose.waitUntil(10_000) {
      compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
    }
  }

  private fun showPdf(voices: List<NaturalVoice>? = null): ReaderEnvironment {
    mockkStatic("voice.core.ebook.PdfPagesKt")
    every { openPdf(any(), any(), any()) } returns pdfPages()
    return setContent(pdf.uri, pdf, voices = voices).also { waitForDescription("Display") }
  }

  @Test
  fun `the book can't be opened, the message and only back`() {
    val environment = setContent("file:///gone.epub".toUri())

    waitForText("This book couldn't be opened")
    compose.onNodeWithContentDescription("Display").assertDoesNotExist()
    compose.onNodeWithContentDescription("Back").performClick()

    compose.runOnIdle { verify { environment.navigator.goBack() } }
  }

  @Test
  fun `a locked PDF, type a wrong password and then the right one, the book opens`() {
    mockkStatic("voice.core.ebook.PdfPagesKt")
    every { openPdf(any(), any(), any()) } answers
      {
        when (thirdArg<String?>()) {
          "orbit" -> pdfPages()
          null -> throw PdfOpenException(PdfProblem.Password, IOException())
          else -> throw PdfOpenException(PdfProblem.WrongPassword, IOException())
        }
      }
    val _ = setContent(pdf.uri, pdf)

    waitForText("This PDF is protected with a password")
    compose.onNodeWithText("Open").assertIsNotEnabled()
    compose.onNodeWithText("Password").performTextInput("wrong")
    compose.onNodeWithText("Open").assertIsEnabled().performClick()
    waitForText("That password isn't right")
    compose.onNodeWithText("Password").performTextReplacement("orbit")
    compose.onNodeWithText("Open").performClick()

    waitForDescription("Display")
    compose.onNodeWithText("The Quiet Orbit").assertIsDisplayed()
  }

  @Test
  fun `another device moves the book, tap undo, the page from before is back`() {
    val environment = showPdf()
    runBlocking {
      environment.store.updateData { ebooks ->
        ebooks.map {
          it.copy(position = EbookPosition(5), progress = 0.5F, positionModified = 2_000)
        }
      }
    }
    waitForText("Moved to your place from another device")

    compose.onNodeWithText("Undo").performClick()

    compose.waitUntil(10_000) { environment.stored(pdf.uri).position == EbookPosition(0) }
    assertTrue(environment.stored(pdf.uri).positionModified > 2_000)
  }

  @Test
  fun `bookmark the page, find it in the contents and delete it there`() {
    val environment = showPdf()

    compose.onNodeWithContentDescription("Bookmark this page").performClick()
    waitForDescription("Remove bookmark")
    assertEquals(
      expected = listOf(EbookPosition()),
      actual = environment.stored(pdf.uri).bookmarks,
    )

    compose.onNodeWithContentDescription("Contents").performClick()
    compose.onNodeWithContentDescription("Delete bookmark").performClick()

    waitForText("No bookmarks yet. Tap the bookmark at the top to keep a page.")
    assertEquals(expected = emptyList(), actual = environment.stored(pdf.uri).bookmarks)

    waitForText("Bookmark deleted")
    compose.onNodeWithText("Undo").performClick()

    waitForDescription("Delete bookmark")
    assertEquals(
      expected = listOf(EbookPosition()),
      actual = environment.stored(pdf.uri).bookmarks,
    )
  }

  @Test
  fun `download the voice first, then start reading aloud`() {
    val environment = showPdf()

    compose.onNodeWithContentDescription("Read aloud").performClick()
    compose.onNodeWithText("Sounds like a person reading. Downloads once.").assertExists()
    compose.onNodeWithText("Start reading").assertDoesNotExist()
    compose.onNodeWithText("Download").performScrollTo().performClick()

    waitForText("Start reading")
    compose.onNodeWithText("Start reading").performScrollTo().performClick()
    waitForDescription("Pause")
    compose.waitUntil(10_000) { environment.speechPlayer.played.isNotEmpty() }
  }

  @Test
  fun `a phone without a natural voice says so`() {
    val environment = showPdf(voices = emptyList())

    compose.onNodeWithContentDescription("Read aloud").performClick()

    compose.onNodeWithText("Reading aloud isn't available on this device").assertExists()
    compose.onNodeWithText("Start reading").assertDoesNotExist()
    assertEquals(expected = emptyList(), actual = environment.speechPlayer.played)
  }

  @Test
  fun `the controls of a book read aloud pause it, play it and close it`() {
    val environment = showPdf()
    compose.onNodeWithContentDescription("Stop reading aloud").assertDoesNotExist()

    environment.readAloud.start(pdf.uri)
    waitForDescription("Pause")
    compose.onNodeWithContentDescription("Pause").performClick()
    waitForDescription("Play")
    assertEquals(expected = false, actual = environment.readAloud.state.value?.playing)
    compose.onNodeWithContentDescription("Play").performClick()
    waitForDescription("Pause")

    compose.runOnIdle { environment.readAloud.stop() }
    compose.waitForIdle()
    compose.onNodeWithContentDescription("Pause").assertDoesNotExist()
  }

  @Test
  fun `the button to listen shows only with an audiobook of the book`() {
    val _ = showPdf()

    compose.onNodeWithContentDescription("Listen to the audiobook").assertDoesNotExist()
  }

  @Test
  fun `open the display settings and then the controls`() {
    val _ = showPdf()

    compose.onNodeWithContentDescription("Display").performClick()
    compose.onNodeWithText("Controls").performScrollTo().performClick()

    compose.onNodeWithText("Tap on the left").assertExists()
    assertEquals(
      expected = 1,
      actual = compose.onAllNodesWithText("Double tap").fetchSemanticsNodes().size,
    )
  }
}
