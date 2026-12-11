package voice.features.readLog

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import voice.core.ui.VoiceTheme

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w412dp-h915dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReadLogScreenTest {

  @get:Rule val compose = createComposeRule()

  private val dune =
    LogBook(
      id = "dune",
      title = "Dune",
      author = "Frank Herbert",
      format = ReadFormat.Audiobook,
      finishedAt = 1_780_000_000_000,
      rating = 4,
    )
  private val notes = LogBook(id = "notes", title = "Old Notes", format = ReadFormat.Print)

  private val shelves = mutableListOf<Shelf>()
  private val clicks = mutableListOf<String>()
  private var adds = 0

  private fun setContent(viewState: ReadLogViewState?) {
    compose.setContent {
      VoiceTheme {
        ReadLogScreen(
          viewState = viewState,
          shelf = Shelf.Finished,
          onShelfChange = { shelves += it },
          filter = ReadLogFilter.All,
          onFilterChange = {},
          onBack = {},
          onAdd = { adds++ },
          onBookClick = { clicks += it },
        )
      }
    }
  }

  @Test
  fun `finished books show under their year, the undated ones under no date`() {
    setContent(
      ReadLogViewState(
        hasBooks = true,
        finishedThisYear = 1,
        sections =
          listOf(
            ReadLogSection(SectionTitle.Year(2026), listOf(dune)),
            ReadLogSection(SectionTitle.NoDate, listOf(notes)),
          ),
      ),
    )

    compose.onNodeWithText("1 book this year").assertIsDisplayed()
    compose.onNodeWithText("2026").assertIsDisplayed()
    compose.onNodeWithText("Dune").assertIsDisplayed()
    compose.onNodeWithContentDescription("4 stars").assertIsDisplayed()
    compose.onNodeWithText("No date").assertIsDisplayed()
    compose.onNodeWithText("Old Notes").assertIsDisplayed()

    compose.onNodeWithText("Old Notes").performClick()
    assertEquals(listOf("notes"), clicks)
  }

  @Test
  fun `tap a shelf, it is chosen`() {
    setContent(ReadLogViewState(hasBooks = true, finishedThisYear = 0, sections = emptyList()))

    compose.onNodeWithText("In progress").performClick()
    compose.onNodeWithText("For later").performClick()

    assertEquals(listOf(Shelf.InProgress, Shelf.ForLater), shelves)
  }

  @Test
  fun `an empty shelf says so`() {
    setContent(ReadLogViewState(hasBooks = true, finishedThisYear = null, sections = emptyList()))

    compose.onNodeWithText("No books here yet").assertIsDisplayed()
  }

  @Test
  fun `an empty list explains itself and offers to add a book`() {
    setContent(ReadLogViewState(hasBooks = false, finishedThisYear = 0, sections = emptyList()))

    compose.onNodeWithText("Nothing finished yet").assertIsDisplayed()
    compose.onNodeWithContentDescription("Add a book").performClick()
    assertEquals(1, adds)
  }
}
