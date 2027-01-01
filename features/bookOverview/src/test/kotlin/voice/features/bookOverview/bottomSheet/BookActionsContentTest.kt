package voice.features.bookOverview.bottomSheet

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.runner.RunWith
import voice.core.data.BookCategory
import voice.core.data.BookId
import voice.core.freebooks.download.BookDownloadState
import voice.core.ui.VoiceTheme
import voice.features.bookOverview.overview.BookOverviewItemViewState
import voice.features.bookOverview.overview.BookTime

@RunWith(AndroidJUnit4::class)
class BookActionsContentTest {

  @get:Rule val compose = createComposeRule()

  private val clicked = mutableListOf<BottomSheetItem>()

  @Test
  fun `the book menu names the feed and offers to add chapters`() {
    setContent(
      source = BookSource.RssFeed(BookSource.Download.None),
      download = BookDownloadState.NotDownloaded,
      items = listOf(BottomSheetItem.MoreFromFeed, BottomSheetItem.AddChapters),
      feedName = "MausHörspiel lang",
    )

    compose.onNodeWithText("RSS feed").assertExists()
    compose.onNodeWithText("More from MausHörspiel lang").performScrollTo().performClick()
    compose.onNodeWithText("Add chapters").performScrollTo().performClick()
    assertEquals(listOf(BottomSheetItem.MoreFromFeed, BottomSheetItem.AddChapters), clicked)
  }

  @Test
  fun `the menu of an ebook names its catalog and opens it`() {
    setContent(
      source = BookSource.Catalog("Calibre"),
      download = null,
      items = listOf(BottomSheetItem.MoreFromCatalog),
      feedName = "Calibre",
    )

    compose.onNodeWithText("Calibre").assertExists()
    compose.onNodeWithText("More from Calibre").performScrollTo().performClick()
    assertEquals(listOf(BottomSheetItem.MoreFromCatalog), clicked)
  }

  private fun setContent(
    source: BookSource,
    download: BookDownloadState?,
    items: List<BottomSheetItem>,
    feedName: String,
  ) {
    compose.setContent {
      VoiceTheme {
        BookActionsContent(
          book =
            BookOverviewItemViewState(
              name = "Berlin",
              author = "Author",
              cover = null,
              progress = 0F,
              id = BookId("book"),
              time = BookTime.Remaining("10:00:00"),
            ),
          category = BookCategory.NOT_STARTED,
          items = items,
          feedName = feedName,
          onItemClick = { clicked += it },
          onStatusChange = {},
          source = source,
          download = download,
        )
      }
    }
  }
}
