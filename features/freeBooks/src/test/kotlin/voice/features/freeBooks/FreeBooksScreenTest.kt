package voice.features.freeBooks

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import org.junit.Rule
import org.junit.runner.RunWith
import voice.core.freebooks.FreeBookGenre
import voice.core.freebooks.FreeBookLanguage
import voice.core.freebooks.RssSource
import voice.core.ui.VoiceTheme
import voice.navigation.Destination.FreeBooks.Entry

@RunWith(AndroidJUnit4::class)
class FreeBooksScreenTest {

  @get:Rule val compose = createComposeRule()

  private val sherlock =
    FreeBookViewState(
      identifier = "adventures_holmes",
      title = "The Adventures of Sherlock Holmes",
      author = "Arthur Conan Doyle",
      cover = "",
      inLibrary = false,
    )
  private val emma =
    FreeBookViewState(
      identifier = "emma_librivox",
      title = "Emma",
      author = "Jane Austen",
      cover = "",
      inLibrary = true,
    )
  private val books = FreeBooksContent.Books(listOf(sherlock, emma), FreeBooksContent.More.None)
  private val wolf =
    FreeBookViewState(
      identifier = "wolf-359",
      title = "Wolf 359",
      author = "Kinda Evil Genius Productions",
      cover = "",
      inLibrary = false,
    )
  private val series = FreeBooksContent.Books(listOf(wolf), FreeBooksContent.More.None)
  private val frankenstein =
    FreeBookViewState(
      identifier = "84",
      title = "Frankenstein",
      author = "Mary Wollstonecraft Shelley",
      cover = "",
      inLibrary = false,
    )
  private val ebooks = FreeBooksContent.Books(listOf(frankenstein), FreeBooksContent.More.None)

  @Test
  fun `Discover, no feeds yet, add RSS feed without an empty sources heading`() {
    var opened = false
    setContent(
      series,
      tab = FreeBooksTab.Series,
      sources = FreeBookSources.Feeds(emptyList()),
      onFeedClick = { opened = it == null },
    )

    compose.onNodeWithText("Discover").assertExists()
    compose.onNodeWithContentDescription("Back").assertExists()
    compose.onNodeWithText("Library").assertDoesNotExist()
    compose.onNodeWithText("Your sources").assertDoesNotExist()
    compose
      .onNodeWithText("Free books")
      .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    compose.onNodeWithText("Add RSS feed").performClick()

    assertEquals(expected = true, actual = opened)
  }

  @Test
  fun `the Discover tab returns to the library only when library is tapped`() {
    var backs = 0
    setContent(books, sources = FreeBookSources.None, entry = Entry.Tab, onBack = { backs++ })

    val tab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
    compose.onNodeWithContentDescription("Back").assertDoesNotExist()
    compose.onNodeWithText("Free books").assertExists()
    compose.onNode(tab and hasText("Discover")).assertIsSelected().performClick()
    assertEquals(expected = 0, actual = backs)
    compose.onNode(tab and hasText("Library")).performClick()
    assertEquals(expected = 1, actual = backs)
  }

  @Test
  fun `Discover, the ebooks tab, a catalog of the listener and all catalogs open`() {
    val opened = mutableListOf<String?>()
    setContent(
      ebooks,
      tab = FreeBooksTab.Ebooks,
      sources = FreeBookSources.Catalogs(listOf(FreeBookSources.Catalog("own", "Calibre"))),
      onCatalogClick = { opened += it },
    )

    compose
      .onNodeWithText("Your sources")
      .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    compose.onNodeWithText("Calibre").performClick()
    compose.onNodeWithText("Ebook catalogs").performClick()
    compose.onNodeWithText("Add RSS feed").assertDoesNotExist()

    assertEquals(expected = listOf("own", null), actual = opened)
  }

  @Test
  fun `Discover, feeds with the same title, the publisher tells them apart`() {
    var opened: String? = null
    setContent(
      series,
      tab = FreeBooksTab.Series,
      sources =
        FreeBookSources.Feeds(
          listOf(RssSource("first", "Radio", "ARD", 2), RssSource("second", "Radio", "WDR", 2)),
        ),
      onFeedClick = { opened = it },
    )

    compose.onNodeWithText("ARD · 2 books").assertExists()
    compose.onNodeWithText("WDR · 2 books").performClick()

    assertEquals(expected = "second", actual = opened)
  }

  @Test
  fun `Discover offline, the saved feeds still open`() {
    var opened: String? = null
    setContent(
      FreeBooksContent.Error,
      tab = FreeBooksTab.Series,
      sources = FreeBookSources.Feeds(listOf(RssSource("abc", "Radio", null, 2))),
      onFeedClick = { opened = it },
    )

    compose.onNodeWithText("2 books").assertExists()
    compose.onNodeWithText("Radio").performClick()

    assertEquals(expected = "abc", actual = opened)
  }

  @Test
  fun `Discover, the search has the full row below the language`() {
    setContent(series, tab = FreeBooksTab.Series, sources = FreeBookSources.Feeds(emptyList()))

    val add = compose.onNodeWithText("Add RSS feed").getUnclippedBoundsInRoot()
    val language = compose.onNodeWithText("English").getUnclippedBoundsInRoot()
    val search = compose.onNode(hasSetTextAction()).getUnclippedBoundsInRoot()
    assertTrue(language.bottom <= search.top)
    assertEquals(expected = add.left, actual = search.left)
    assertEquals(expected = add.right, actual = search.right)
  }

  @Test
  fun `the free books outside of Discover keep their title while they load`() {
    setContent(null)

    compose.onNodeWithText("Free books").assertExists()
    compose.onNodeWithText("Discover").assertDoesNotExist()
  }

  @Test
  fun `the free audiobooks have their title and say where the books come from`() {
    setContent(books)

    compose.onNodeWithText("Free books").assertExists()
    compose.onNodeWithText("Audio dramas and stories, episode by episode").assertDoesNotExist()
    compose.onNodeWithText("Classics read by volunteers, from LibriVox").assertExists()
    compose.onNodeWithText("Search title or author").assertExists()
  }

  @Test
  fun `find free books, three tabs and audiobooks is open`() {
    val selected = mutableListOf<FreeBooksTab>()
    setContent(
      books,
      tab = FreeBooksViewState(null, books, null).tab,
      onTabSelect = selected::add,
    )

    compose.onNodeWithText("Audiobooks").assertIsSelected()
    compose.onNodeWithText("Ebooks").assertIsNotSelected().performClick()
    compose.onNodeWithText("Audio series").assertIsNotSelected().performClick()

    assertEquals(expected = listOf(FreeBooksTab.Ebooks, FreeBooksTab.Series), actual = selected)
  }

  @Test
  fun `the tab audio series, the series with their makers`() {
    setContent(series, tab = FreeBooksTab.Series)

    compose.onNodeWithText("Audio series").assertIsSelected()
    compose.onNodeWithText("Audio dramas and stories, episode by episode").assertExists()
    compose.onNodeWithText("Wolf 359").assertExists()
    compose.onNodeWithText("Kinda Evil Genius Productions").assertExists()
  }

  @Test
  fun `the tab ebooks, the books of Gutenberg with the genres`() {
    setContent(ebooks, tab = FreeBooksTab.Ebooks)

    compose.onNodeWithText("Ebooks").assertIsSelected()
    compose.onNodeWithText("Classics to read, from Project Gutenberg").assertExists()
    compose.onNodeWithText("Mystery").assertExists()
    compose.onNodeWithText("Frankenstein").assertExists()
    compose.onNodeWithText("Mary Wollstonecraft Shelley").assertExists()
  }

  @Test
  fun `the tab ebooks, a search finds nothing, no free ebooks found for the search`() {
    setContent(FreeBooksContent.Empty("qwertz"), tab = FreeBooksTab.Ebooks)

    compose.onNodeWithText("No free ebooks found for “qwertz”.").assertExists()
  }

  @Test
  fun `the sheet of an ebook, EPUB and size, add to library and read a sample`() {
    var added = 0
    var sampled = 0
    setEbookSheet(
      FreeBookSheetViewState.Detail.Ebook(
        description = "A scientist makes a creature.",
        size = 520_000,
      ),
      onAdd = { added++ },
      onReadSample = { sampled++ },
    )

    compose.onNodeWithText("Frankenstein").assertExists()
    compose.onNodeWithText("EPUB", substring = true).assertExists()
    compose.onNodeWithText("A scientist makes a creature.").assertExists()
    compose.onNodeWithContentDescription("Play a sample").assertDoesNotExist()
    compose.onNodeWithText("Add to library").performScrollTo().assertIsEnabled().performClick()
    compose.onNodeWithText("Read a sample").performScrollTo().performClick()

    assertEquals(expected = 1, actual = added)
    assertEquals(expected = 1, actual = sampled)
  }

  @Test
  fun `the sheet of an ebook, while it downloads, add to library can't be tapped`() {
    setEbookSheet(FreeBookSheetViewState.Detail.Ebook(adding = EbookAdding.Adding))

    compose.onNodeWithText("Add to library").performScrollTo().assertIsNotEnabled()
  }

  @Test
  fun `the sheet of an ebook, the download failed, the sheet says so and add to library works`() {
    setEbookSheet(FreeBookSheetViewState.Detail.Ebook(adding = EbookAdding.Failed))

    compose
      .onNodeWithText("Couldn't download the book. Check your connection and try again.")
      .assertExists()
    compose.onNodeWithText("Add to library").performScrollTo().assertIsEnabled()
  }

  @Test
  fun `the sheet of an ebook in the library, in your library and no add`() {
    setEbookSheet(FreeBookSheetViewState.Detail.Ebook(), book = frankenstein.copy(inLibrary = true))

    compose.onNodeWithText("In your library").performScrollTo().assertIsNotEnabled()
    compose.onNodeWithText("Add to library").assertDoesNotExist()
  }

  @Test
  fun `the free audiobooks, phone in German, the tab audio series, German is at the top`() {
    setContent(series, language = FreeBookLanguage.German, tab = FreeBooksTab.Series)

    compose.onNodeWithText("German").assertExists()
  }

  @Test
  fun `the tab audio series, look for the genres, no chips`() {
    setContent(series, tab = FreeBooksTab.Series)

    compose.onNodeWithText("Mystery").assertDoesNotExist()
    compose.onNodeWithText("Search title or author").assertExists()
  }

  @Test
  fun `the tab audio series, tap audiobooks, the books of LibriVox with the genres`() {
    setContent(books, tab = FreeBooksTab.Audiobooks)

    compose.onNodeWithText("Audiobooks").assertIsSelected()
    compose.onNodeWithText("Mystery").assertExists()
    compose.onNodeWithText("Emma").assertExists()
  }

  @Test
  fun `the tab audio series, a search finds nothing, no audio series found for the search`() {
    setContent(FreeBooksContent.Empty("qwertz"), tab = FreeBooksTab.Series)

    compose.onNodeWithText("No audio series found for “qwertz”.").assertExists()
  }

  @Test
  fun `the tab audio series, tap a cover, the sheet with title, maker, 61 episodes, length, text and add to library`() {
    var added = 0
    setSheet(
      wolf,
      duration = 38.hours,
      series = true,
      chapterCount = 61,
      description = "Life aboard a space station.",
      onAdd = { added++ },
    )

    compose.onNodeWithText("Wolf 359").assertExists()
    compose.onNodeWithText("Kinda Evil Genius Productions").assertExists()
    compose.onNodeWithText("61 episodes · 38 hr").assertExists()
    compose.onNodeWithText("Life aboard a space station.").assertExists()
    compose.onNodeWithText("Add to library").assertIsEnabled().performClick()

    assertEquals(expected = 1, actual = added)
  }

  @Test
  fun `the sheet, a feed with the mark explicit, explicit is next to the number of episodes`() {
    setSheet(wolf, duration = 38.hours, series = true, chapterCount = 61, explicit = true)

    compose.onNodeWithText("61 episodes · Explicit · 38 hr").assertExists()
  }

  @Test
  fun `the sheet, a feed without the mark, no explicit`() {
    setSheet(wolf, duration = 38.hours, series = true, chapterCount = 61)

    compose.onNodeWithText("Explicit", substring = true).assertDoesNotExist()
  }

  @Test
  fun `the sheet of a series, under the button, a free podcast and episodes may contain ads`() {
    setSheet(wolf, series = true)

    compose.onNodeWithText("A free podcast. Episodes may contain ads.").assertExists()
    compose.onNodeWithText("Free and in the public domain.").assertDoesNotExist()
  }

  @Test
  fun `the sheet of a series, the cover has a play button that plays a sample`() {
    var sampled = 0
    setSheet(wolf, series = true, onSampleClick = { sampled++ })

    compose.onNodeWithContentDescription("Play a sample").performClick()

    assertEquals(expected = 1, actual = sampled)
  }

  @Test
  fun `a series with one episode has one episode`() {
    setSheet(wolf, duration = Duration.ZERO, series = true, chapterCount = 1)

    compose.onNodeWithText("1 episode").assertExists()
  }

  @Test
  fun `the free audiobooks in German, the language at the top is German`() {
    setContent(books, language = FreeBookLanguage.German)

    compose.onNodeWithText("German").assertExists()
  }

  @Test
  fun `the free audiobooks, tap the language, each language is in the list`() {
    setContent(books)

    compose.onNodeWithContentDescription("Language of the books, English").performClick()

    assertEquals(expected = 13, actual = FreeBookLanguage.entries.size)
    listOf("German", "Spanish", "French", "Dutch", "Portuguese", "Italian", "Greek").forEach {
      compose.onNodeWithText(it).assertExists()
    }
  }

  @Test
  fun `a language has its name in the language of the app`() {
    assertEquals(
      expected = "Deutsch",
      actual = FreeBookLanguage.German.displayName(Locale.GERMAN),
    )
    assertEquals(
      expected = "Hebrew",
      actual = FreeBookLanguage.Hebrew.displayName(Locale.ENGLISH),
    )
  }

  @Test
  fun `the free audiobooks have a chip for each genre, a tap chooses it`() {
    var chosen: FreeBookGenre? = null
    setContent(books, onGenreSelect = { chosen = it })

    listOf("Mystery", "Adventure", "Romance", "Children", "Science fiction", "Horror", "Humor")
      .forEach { compose.onNodeWithText(it).assertExists() }
    compose.onNodeWithText("Mystery").performClick()

    assertEquals(expected = FreeBookGenre.Mystery, actual = chosen)
  }

  @Test
  fun `a genre without a book, no free audiobooks found for the genre`() {
    setContent(FreeBooksContent.Empty(search = "", genre = FreeBookGenre.Horror))

    compose.onNodeWithText("No free audiobooks found for “Horror”.").assertExists()
  }

  @Test
  fun `the sheet shows the stars and what the book is about`() {
    setSheet(sherlock, rating = 4.8, description = "Twelve stories.")

    compose.onNodeWithText("12 chapters · 11 hr · ★ 4.8").assertExists()
    compose.onNodeWithText("Twelve stories.").assertExists()
  }

  @Test
  fun `the free audiobooks, a search finds nothing, no free audiobooks found for the search`() {
    setContent(FreeBooksContent.Empty("qwertz"))

    compose.onNodeWithText("No free audiobooks found for “qwertz”.").assertExists()
  }

  @Test
  fun `the free audiobooks, offline, the message and try again`() {
    var retries = 0
    setContent(FreeBooksContent.Error, onRetry = { retries++ })

    compose
      .onNodeWithText("Couldn't load the free books. Check your connection and try again.")
      .assertExists()
    compose.onNodeWithText("Try again").performScrollTo().performClick()

    assertEquals(expected = 1, actual = retries)
  }

  @Test
  fun `the free audiobooks, a book is in the library, its cover has a check mark`() {
    setContent(books)

    compose
      .onNodeWithText("Emma")
      .assert(
        SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "In your library"),
      )
    compose
      .onNodeWithText("The Adventures of Sherlock Holmes")
      .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
  }

  @Test
  fun `the sheet has title, author, chapters, length and add to library`() {
    var added = 0
    setSheet(sherlock, onAdd = { added++ })

    compose.onNodeWithText("The Adventures of Sherlock Holmes").assertExists()
    compose.onNodeWithText("Arthur Conan Doyle").assertExists()
    compose.onNodeWithText("12 chapters · 11 hr").assertExists()
    compose.onNodeWithText("Free and in the public domain.").assertExists()
    compose.onNodeWithText("Add to library").assertIsEnabled().performClick()

    assertEquals(expected = 1, actual = added)
  }

  @Test
  fun `the sheet, the cover has a play button that plays a sample`() {
    var sampled = 0
    setSheet(sherlock, onSampleClick = { sampled++ })

    compose.onNodeWithContentDescription("Play a sample").performClick()

    assertEquals(expected = 1, actual = sampled)
  }

  @Test
  fun `the sheet, a sample plays, the button on the cover stops it`() {
    setSheet(sherlock, sample = SampleState.Playing)

    compose.onNodeWithContentDescription("Stop the sample").assertExists()
  }

  @Test
  fun `the sheet of a book that is in the library can't add it again`() {
    setSheet(emma)

    compose.onNodeWithText("In your library").assertIsNotEnabled()
  }

  @Test
  fun `a book without a length shows only its chapters`() {
    setSheet(sherlock, duration = Duration.ZERO)

    compose.onNodeWithText("12 chapters").assertExists()
  }

  @Test
  fun `a length has hours and minutes`() {
    assertEquals(expected = "11 hr, 4 min", actual = lengthText(11.hours + 4.minutes, Locale.US))
    assertEquals(expected = "45 min", actual = lengthText(45.minutes, Locale.US))
  }

  private fun setContent(
    content: FreeBooksContent?,
    language: FreeBookLanguage = FreeBookLanguage.English,
    tab: FreeBooksTab = FreeBooksTab.Audiobooks,
    sources: FreeBookSources? = null,
    entry: Entry = if (sources == null) Entry.Catalog else Entry.Settings,
    onBack: () -> Unit = {},
    onFeedClick: (String?) -> Unit = {},
    onCatalogClick: (String?) -> Unit = {},
    onRetry: () -> Unit = {},
    onTabSelect: (FreeBooksTab) -> Unit = {},
    onGenreSelect: (FreeBookGenre?) -> Unit = {},
  ) {
    compose.setContent {
      VoiceTheme {
        FreeBooks(
          viewState =
            FreeBooksViewState(
              language = language,
              content = content,
              sheet = null,
              tab = tab,
              sources = sources,
            ),
          entry = entry,
          query = TextFieldState(),
          onBack = onBack,
          onFeedClick = onFeedClick,
          onCatalogClick = onCatalogClick,
          onLanguageSelect = {},
          onTabSelect = onTabSelect,
          onGenreSelect = onGenreSelect,
          onBookClick = {},
          onRetry = onRetry,
          onLoadMore = {},
          onDetailRetry = {},
          onAdd = {},
          onSampleClick = {},
          onReadSample = {},
          onSheetDismiss = {},
        )
      }
    }
  }

  private fun setSheet(
    book: FreeBookViewState,
    duration: Duration = 11.hours,
    sample: SampleState = SampleState.Stopped,
    rating: Double? = null,
    description: String? = null,
    series: Boolean = false,
    explicit: Boolean = false,
    chapterCount: Int = 12,
    onAdd: () -> Unit = {},
    onSampleClick: () -> Unit = {},
  ) {
    compose.setContent {
      VoiceTheme {
        FreeBookSheetContent(
          viewState =
            FreeBookSheetViewState(
              book = book,
              detail =
                FreeBookSheetViewState.Detail.Loaded(
                  chapterCount = chapterCount,
                  duration = duration,
                  description = description,
                  sample = sample,
                  series = series,
                  explicit = explicit,
                ),
              rating = rating,
            ),
          onAdd = onAdd,
          onSampleClick = onSampleClick,
          onReadSample = {},
          onRetry = {},
        )
      }
    }
  }

  private fun setEbookSheet(
    detail: FreeBookSheetViewState.Detail.Ebook,
    book: FreeBookViewState = frankenstein,
    onAdd: () -> Unit = {},
    onReadSample: () -> Unit = {},
  ) {
    compose.setContent {
      VoiceTheme {
        FreeBookSheetContent(
          viewState = FreeBookSheetViewState(book = book, detail = detail),
          onAdd = onAdd,
          onSampleClick = {},
          onReadSample = onReadSample,
          onRetry = {},
        )
      }
    }
  }
}
