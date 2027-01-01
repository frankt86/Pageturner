package voice.features.bookOverview.views

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.runner.RunWith
import voice.core.data.BookId
import voice.core.ui.VoiceTheme
import voice.features.bookOverview.overview.BookOverviewViewState
import voice.features.bookOverview.select.SelectionViewState

@RunWith(AndroidJUnit4::class)
class LibraryActionsTest {

  @get:Rule val compose = createComposeRule()

  private var clicks = 0

  @Test
  fun `only the other tab opens Discover from the library`() {
    setContent(showDiscover = true)

    compose.onNodeWithText("Library").assertIsSelected().performClick()
    assertEquals(0, clicks)
    compose.onNodeWithText("Discover").performClick()
    assertEquals(1, clicks)
  }

  @Test
  fun `when Discover is hidden the entire bar disappears`() {
    setContent(showDiscover = false)

    compose.onNodeWithText("Library").assertDoesNotExist()
    compose.onNodeWithText("Discover").assertDoesNotExist()
    compose.onNodeWithContentDescription("Settings").assertExists()
  }

  @Test
  fun `the selection toolbar replaces bottom navigation`() {
    setContent(
      showDiscover = true,
      selection = SelectionViewState(setOf(BookId("one")), allSelected = true, allHidden = false),
    )

    compose.onNodeWithText("Library").assertDoesNotExist()
    compose.onNodeWithText("Discover").assertDoesNotExist()
  }

  private fun setContent(
    showDiscover: Boolean,
    selection: SelectionViewState? = null,
  ) {
    compose.setContent {
      VoiceTheme {
        BookOverview(
          viewState =
            BookOverviewViewState.Loading.copy(
              isLoading = false,
              showDiscover = showDiscover,
              selection = selection,
            ),
          onSettingsClick = {},
          onReadLogClick = {},
          onBookClick = {},
          onBookLongClick = {},
          onSeriesClick = {},
          onSeriesLongClick = {},
          onAuthorClick = {},
          onAuthorLongClick = {},
          onPlayButtonClick = {},
          onSearchClick = {},
          onPermissionBugCardClick = {},
          onListeningClick = {},
          onShowFoldersClick = {},
          onChooseFolderClick = {},
          onDiscoverClick = { clicks++ },
          onFindFreeBooksClick = {},
          onShowHiddenBooksChange = {},
          onGroupingChange = {},
          onSourceChange = { _, _ -> },
          onSelectionToggle = {},
          onSelectAll = {},
          onSelectionClose = {},
          onSelectionEdit = {},
          onSelectionHide = {},
          onSelectionShow = {},
          onSelectionDelete = {},
        )
      }
    }
  }
}
