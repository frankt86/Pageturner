package voice.features.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import voice.core.data.ReadingPace

class ProgressTest {

  @Test
  fun `the progress in a PDF counts the pages on screen as read`() {
    val single = pdfProgress(index = 0, pageCount = 5, pagesPerSpread = 1)
    assertEquals(1, single.page)
    assertEquals(0.2F, single.bookFraction)
    assertEquals(4, single.pagesLeftInBook)
    assertEquals(0.4F, pdfProgress(index = 0, pageCount = 5, pagesPerSpread = 2).bookFraction)
    assertEquals(1F, pdfProgress(index = 4, pageCount = 5, pagesPerSpread = 2).bookFraction)
  }

  @Test
  fun `the time to read follows the pace`() {
    // 1,000 characters a minute
    val pace = ReadingPace(characters = 10_000.0, millis = 10 * 60_000L)
    assertEquals(3.minutes, timeToRead(3_000.0, pace))
    assertNull(timeToRead(0.0, pace))
  }

  @Test
  fun `the pace follows the last hour of reading`() {
    val pace =
      ReadingPace(characters = 60_000.0, millis = 60 * 60_000L)
        .plus(characters = 6_000.0, millis = 60 * 60_000L)
    assertEquals(60 * 60_000L, pace.millis)
    assertEquals(550.0, pace.charactersPerMinute, absoluteTolerance = 0.01)
  }

  @Test
  fun `standard pages are 1024 characters each`() {
    assertEquals(1, standardPages(1024))
    assertEquals(2, standardPages(1025))
  }
}
