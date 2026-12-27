package voice.features.readLog

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import voice.core.common.DispatcherProvider
import voice.core.common.PickedCover
import voice.core.common.PickedCovers
import voice.core.store.Store
import voice.core.ui.VoiceTheme
import voice.navigation.Destination
import voice.navigation.Navigator

// platform: the cover search is a screen of its own, so the shelves leave the composition
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoverSearchRoundTripTest {

  @get:Rule val compose = createComposeRule()

  private val dune = LogBook(id = "dune", title = "Dune", author = "Frank Herbert")
  private val store = ReadLogStore(Store(ReadLog(listOf(dune))))
  private val navigator = mockk<Navigator>(relaxUnitFun = true)
  private val pickedCovers = PickedCovers()
  private val openLibrary = mockk<OpenLibrary> { coEvery { search(any()) } returns emptyList() }
  private val downloaded = Uri.parse("file:///cache/coverDownload/web")
  private val covers =
    mockk<ReadLogCovers> {
      coEvery { copy(downloaded) } returns "file:/files/readLogCovers/web.jpg"
    }
  private val dispatchers =
    DispatcherProvider(Dispatchers.Unconfined, Dispatchers.Unconfined, Dispatchers.Unconfined)

  private var shown by mutableStateOf(true)
  private var visit by mutableStateOf("first visit")

  private fun shelvesViewModel() =
    ReadLogViewModel(store, navigator, openLibrary, covers, pickedCovers, dispatchers)

  private fun saved() = runBlocking { store.data.first().books }

  private fun setShelves(viewModel: ReadLogViewModel) {
    compose.setContent {
      VoiceTheme {
        // mirror: NavDisplay keeps the saved state of a screen under another one
        val holder = rememberSaveableStateHolder()
        if (shown) holder.SaveableStateProvider(visit) { ReadLogScreen(viewModel) }
      }
    }
  }

  private fun searchTheWebForACover() {
    compose.onNodeWithContentDescription("Change cover").performClick()
    compose.onNodeWithText("Cover from the Internet").performClick()
  }

  private fun pickOnTheCoverSearch(key: String) {
    shown = false
    compose.waitForIdle()
    pickedCovers.pick(PickedCover(key = key, file = downloaded))
    shown = true
    compose.waitForIdle()
  }

  @Test
  fun `a book of the shelves gets the cover that the cover search picked, and saves it`() {
    val viewModel = shelvesViewModel()
    setShelves(viewModel)
    compose.onNodeWithText("Dune").performClick()
    searchTheWebForACover()
    verify {
      navigator.goTo(
        Destination.LogBookCoverFromInternet(key = "dune", query = "Dune Frank Herbert"),
      )
    }

    pickOnTheCoverSearch("dune")

    assertEquals("file:/files/readLogCovers/web.jpg", viewModel.editor?.cover)
    compose.onNodeWithText("Save").performClick()
    compose.waitForIdle()
    assertEquals("file:/files/readLogCovers/web.jpg", saved().single().cover)
    assertNull(pickedCovers.latest.value)
  }

  @Test
  fun `open the shelves again later, the book of the last visit is closed`() {
    val viewModel = shelvesViewModel()
    setShelves(viewModel)
    compose.onNodeWithText("Dune").performClick()
    compose.onNodeWithText("Save").assertIsDisplayed()

    shown = false
    compose.waitForIdle()
    visit = "second visit"
    shown = true
    compose.waitForIdle()

    assertNull(viewModel.editor)
    compose.onNodeWithText("Save").assertDoesNotExist()
  }

  @Test
  fun `a new book gets the cover that the cover search picked, and saves it`() {
    val viewModel =
      ReadLogAddViewModel(openLibrary, store, covers, navigator, pickedCovers, dispatchers)
    compose.setContent {
      VoiceTheme {
        val holder = rememberSaveableStateHolder()
        if (shown) holder.SaveableStateProvider(visit) { ReadLogAddScreen(viewModel) }
      }
    }
    compose.runOnIdle {
      viewModel.onQueryChange("Children of Time")
      viewModel.onAddOwn()
    }
    searchTheWebForACover()
    val key = checkNotNull(viewModel.editor).id

    pickOnTheCoverSearch(key)

    assertEquals("file:/files/readLogCovers/web.jpg", viewModel.editor?.cover)
    compose.onNodeWithText("Save").performClick()
    compose.waitForIdle()
    val book = saved().single { it.title == "Children of Time" }
    assertEquals("file:/files/readLogCovers/web.jpg", book.cover)
  }
}
