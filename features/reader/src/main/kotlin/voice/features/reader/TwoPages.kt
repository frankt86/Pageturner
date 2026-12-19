package voice.features.reader

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import voice.core.data.ReaderPages
import voice.core.data.ReaderSettings
import voice.core.data.ReadingMode

/**
 * Whether a reader [width] wide and [height] high shows two pages side by side, in both engines.
 */
internal fun ReaderSettings.showsTwoPages(
  width: Dp,
  height: Dp,
): Boolean =
  readingMode != ReadingMode.Scroll &&
    when (pages) {
      // an unfolded foldable, a tablet or a phone on its side has room for a spread like an open
      // book
      ReaderPages.Auto -> width >= 600.dp && width >= height * 0.8F
      ReaderPages.One -> false
      ReaderPages.Two -> true
    }
