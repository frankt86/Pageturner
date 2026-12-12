package voice.features.bookOverview.views

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.Test
import org.junit.Rule
import org.junit.runner.RunWith
import voice.core.data.BookId
import voice.core.ui.VoiceTheme

@RunWith(AndroidJUnit4::class)
class BookCoverBadgeTest {

  @get:Rule val compose = createComposeRule()

  @Test
  fun `an audiobook cover has an Audiobook badge like an ebook cover has an Ebook badge`() {
    compose.setContent {
      VoiceTheme {
        Row {
          BookCover(
            bookId = BookId("audio"),
            cover = null,
            ebook = false,
            modifier = Modifier.size(64.dp),
          )
          BookCover(
            bookId = BookId("ebook"),
            cover = null,
            ebook = true,
            modifier = Modifier.size(64.dp),
          )
        }
      }
    }

    compose.onNodeWithContentDescription("Audiobook").assertIsDisplayed()
    compose.onNodeWithContentDescription("Ebook").assertIsDisplayed()
    compose.onAllNodesWithContentDescription("Audiobook").assertCountEquals(1)
    compose.onAllNodesWithContentDescription("Ebook").assertCountEquals(1)
  }
}
