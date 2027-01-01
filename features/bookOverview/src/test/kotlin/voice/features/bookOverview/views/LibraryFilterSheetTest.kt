package voice.features.bookOverview.views

import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.Test
import org.junit.Rule
import org.junit.runner.RunWith
import voice.core.ui.VoiceTheme
import voice.features.bookOverview.overview.BookOverviewViewState
import voice.features.bookOverview.overview.LibrarySource
import voice.features.bookOverview.overview.LibrarySourceViewState

@RunWith(AndroidJUnit4::class)
class LibraryFilterSheetTest {

  @get:Rule val compose = createComposeRule()

  @Test
  fun `a folder chip that is on is selected`() {
    setContent(folderShown = true)

    compose.onNodeWithText("Audiobooks").assertIsSelected()
  }

  @Test
  fun `a feed chip shows the feed name and announces the source`() {
    setContent(folderShown = true)

    compose
      .onNode(hasText("Babylon Berlin") and hasContentDescription("Babylon Berlin, RSS feed"))
      .assertIsSelected()
  }

  @Test
  fun `a folder chip that is off is not selected`() {
    setContent(folderShown = false)

    compose.onNodeWithText("Audiobooks").assertIsNotSelected()
  }

  private fun setContent(folderShown: Boolean) {
    compose.setContent {
      VoiceTheme {
        LibraryFilterContent(
          viewState =
            BookOverviewViewState.Loading.copy(
              sources =
                listOf(
                  LibrarySourceViewState(
                    LibrarySource.Folder("content://audiobooks"),
                    name = "Audiobooks",
                    shown = folderShown,
                  ),
                  LibrarySourceViewState(
                    LibrarySource.RssFeed("berlin"),
                    name = "Babylon Berlin",
                    shown = true,
                  ),
                ),
            ),
          onGroupingChange = {},
          showHiddenBooksSwitch = false,
          onShowHiddenBooksChange = {},
          onSourceChange = { _, _ -> },
        )
      }
    }
  }
}
