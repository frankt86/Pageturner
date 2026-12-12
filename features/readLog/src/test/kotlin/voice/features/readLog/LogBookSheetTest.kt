package voice.features.readLog

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import voice.core.ui.VoiceTheme

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LogBookSheetTest {

  @get:Rule val compose = createComposeRule()

  private val dune =
    LogBook(
      id = "dune",
      title = "Dune",
      author = "Frank Herbert",
      finishedAt = 1_780_000_000_000,
    )

  private var book by mutableStateOf(dune)
  private var coverChoices by mutableStateOf<CoverChoices?>(null)
  private var saves = 0
  private var coverClicks = 0
  private var coverSearches = 0
  private val chosenCovers = mutableListOf<String>()

  private fun setContent(isNew: Boolean = false) {
    compose.setContent {
      VoiceTheme {
        LogBookSheet(
          book = book,
          isNew = isNew,
          onChange = { book = it },
          onSave = { saves++ },
          onRemove = {},
          onDismiss = {},
          coverChoices = coverChoices,
          onCoverClick = { coverClicks++ },
          onCoverChoose = { chosenCovers += it },
          onPhotoPicked = {},
          onCoverSearchClick = { coverSearches++ },
          onCoverDismiss = { coverChoices = null },
        )
      }
    }
  }

  @Test
  fun `remove the date, the book shows no date and can get one back`() {
    setContent()

    compose.onNodeWithContentDescription("Remove date").performClick()

    assertNull(book.finishedAt)
    compose.onNodeWithText("No date").assertIsDisplayed()
    compose.onNodeWithContentDescription("Remove date").assertDoesNotExist()

    compose.onNodeWithText("No date").performClick()
    compose.onNodeWithText("Set").performClick()

    val picked = assertNotNull(book.finishedAt)
    assertEquals(
      LocalDate.now(),
      Instant.ofEpochMilli(picked).atZone(ZoneId.systemDefault()).toLocalDate(),
    )
  }

  @Test
  fun `the date picker keeps the day of a dated book`() {
    setContent()
    val day = Instant.ofEpochMilli(dune.finishedAt!!).atZone(ZoneId.systemDefault()).toLocalDate()

    compose.onNodeWithText("Date finished").performClick()
    compose.onNodeWithText("Set").performClick()

    assertEquals(
      day,
      Instant.ofEpochMilli(book.finishedAt!!).atZone(ZoneId.systemDefault()).toLocalDate(),
    )
  }

  @Test
  fun `move a book in progress, the date hides, back to finished, it is dated today`() {
    setContent()

    compose.onNodeWithText("In progress").performClick()
    assertEquals(Shelf.InProgress, book.shelf)
    compose.onNodeWithText("Date finished").assertDoesNotExist()

    compose.onNodeWithText("For later").performClick()
    assertEquals(Shelf.ForLater, book.shelf)

    compose.onNodeWithText("Finished").performClick()
    assertEquals(Shelf.Finished, book.shelf)
    assertEquals(
      LocalDate.now(),
      Instant.ofEpochMilli(book.finishedAt!!).atZone(ZoneId.systemDefault()).toLocalDate(),
    )
    compose.onNodeWithText("Date finished").assertIsDisplayed()
  }

  @Test
  fun `tap the cover, covers to choose show, tap one, it is chosen`() {
    setContent()

    compose.onNodeWithContentDescription("Change cover").performClick()
    assertEquals(1, coverClicks)

    coverChoices = CoverChoices.Found(listOf("https://covers/1.jpg"))
    compose.onNodeWithText("Choose a photo").assertIsDisplayed()
    compose.onNodeWithText("Cover from the Internet").performClick()
    assertEquals(1, coverSearches)
    compose.onNodeWithTag(COVER_CHOICE_TAG).performClick()

    assertEquals(listOf("https://covers/1.jpg"), chosenCovers)
  }

  @Test
  fun `no covers or no connection, it says so and a photo can still be picked`() {
    coverChoices = CoverChoices.Found(emptyList())
    setContent()
    compose.onNodeWithText("No covers found").assertIsDisplayed()
    compose.onNodeWithText("Choose a photo").assertIsDisplayed()

    coverChoices = CoverChoices.Error
    compose.onNodeWithText("Can't reach Open Library").assertIsDisplayed()
  }

  @Test
  fun `tap a star to rate, tap it again to take the rating away`() {
    setContent()

    compose.onNodeWithContentDescription("3 stars").performClick()
    assertEquals(3, book.rating)

    compose.onNodeWithContentDescription("3 stars").performClick()
    assertEquals(0, book.rating)
  }

  @Test
  fun `save`() {
    setContent()

    compose.onNodeWithText("Ebook").assertDoesNotExist()
    compose.onNodeWithText("Save").performScrollTo().performClick()
    assertEquals(1, saves)
  }

  @Test
  fun `a new book has no remove button, and needs a title to be saved`() {
    book = dune.copy(title = "")
    setContent(isNew = true)

    compose.onNodeWithText("Remove from the list").assertDoesNotExist()
    compose.onNodeWithText("Save").performScrollTo().assertIsNotEnabled()
  }

  @Test
  fun `a saved book can be removed`() {
    setContent()

    compose.onNodeWithText("Remove from the list").performScrollTo().assertIsDisplayed()
  }
}
