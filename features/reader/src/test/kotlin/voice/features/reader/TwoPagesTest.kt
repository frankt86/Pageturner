package voice.features.reader

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import voice.core.data.ReaderPages
import voice.core.data.ReaderSettings
import voice.core.data.ReadingMode

class TwoPagesTest {

  private val auto = ReaderSettings(pages = ReaderPages.Auto)

  @Test
  fun `an unfolded foldable shows two pages`() {
    // Galaxy Z Fold, upright
    assertTrue(auto.showsTwoPages(width = 707.dp, height = 780.dp))
    // Pixel Fold, on its side
    assertTrue(auto.showsTwoPages(width = 841.dp, height = 650.dp))
  }

  @Test
  fun `a phone shows one page upright and two on its side`() {
    assertFalse(auto.showsTwoPages(width = 411.dp, height = 840.dp))
    assertTrue(auto.showsTwoPages(width = 840.dp, height = 380.dp))
  }

  @Test
  fun `an upright tablet shows one page`() {
    assertFalse(auto.showsTwoPages(width = 800.dp, height = 1240.dp))
  }

  @Test
  fun `the setting wins over the screen`() {
    assertFalse(ReaderSettings(pages = ReaderPages.One).showsTwoPages(841.dp, 650.dp))
    assertTrue(ReaderSettings(pages = ReaderPages.Two).showsTwoPages(411.dp, 840.dp))
  }

  @Test
  fun `scrolled text is never two pages`() {
    val scroll = ReaderSettings(pages = ReaderPages.Two, readingMode = ReadingMode.Scroll)
    assertFalse(scroll.showsTwoPages(841.dp, 650.dp))
  }
}
