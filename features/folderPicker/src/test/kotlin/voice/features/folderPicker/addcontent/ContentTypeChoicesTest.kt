package voice.features.folderPicker.addcontent

import androidx.compose.foundation.layout.Column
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
class ContentTypeChoicesTest {

  @get:Rule val compose = createComposeRule()

  private val clicked = mutableListOf<String>()

  @Test
  fun `add books offers ebook catalogs, RSS feeds and free books`() {
    setContent(onOpenCatalogs = { clicked += "catalogs" })

    compose.onNodeWithText("Download from a catalog").performClick()
    compose.onNodeWithText("Add RSS feed").performClick()
    compose.onNodeWithText("Find free books").performClick()

    assertEquals(expected = listOf("catalogs", "rss", "free"), actual = clicked)
  }

  @Test
  fun `the onboarding offers RSS feeds and free books without the catalogs`() {
    setContent(onOpenCatalogs = null)

    compose.onNodeWithText("Download from a catalog").assertDoesNotExist()
    compose.onNodeWithText("Add RSS feed").assertExists()
    compose.onNodeWithText("Find free books").assertExists()
  }

  private fun setContent(onOpenCatalogs: (() -> Unit)?) {
    compose.setContent {
      VoiceTheme {
        Column {
          ContentTypeChoices(
            onAdd = { _, _ -> },
            onFolderPickerCancel = {},
            onNoPicker = {},
            onOpenCatalogs = onOpenCatalogs,
            onFindFreeBooks = { clicked += "free" },
            onAddRssFeed = { clicked += "rss" },
          )
        }
      }
    }
  }
}
