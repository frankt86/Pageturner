@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package voice.features.reader

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import java.time.LocalTime
import kotlinx.coroutines.delay
import voice.core.data.ReaderColors
import voice.core.data.ReaderSettings
import voice.core.data.ReaderTheme

internal data class PageColors(
  val paper: Color,
  val ink: Color,
  /** The back of a page while it turns. */
  val back: Color,
  /** Behind what's read aloud. */
  val highlight: Color,
  val spine: Color,
  /** Null for the reader's own. */
  val link: Color? = null,
  /** Null for the reader's own. */
  val selection: Color? = null,
)

// paper and ink are what readers know from printed books and other reading apps, so they don't
// follow the app colors
internal fun ReaderTheme.pageColors(custom: ReaderColors = ReaderColors()): PageColors? =
  when (this) {
    ReaderTheme.Auto,
    ReaderTheme.Scheduled -> null
    ReaderTheme.Day ->
      PageColors(
        paper = Color(0xFFFDFCF9),
        ink = Color(0xFF1F1E1C),
        back = Color(0xFFEDEBE6),
        highlight = Color(0xFFFFE7A3),
        spine = Color(0xFFD6D3CC),
      )
    ReaderTheme.Sepia ->
      PageColors(
        paper = Color(0xFFF4ECD8),
        ink = Color(0xFF4B3B2A),
        back = Color(0xFFE6D9BC),
        highlight = Color(0xFFE9CF8C),
        spine = Color(0xFFCDBD9B),
      )
    ReaderTheme.Night ->
      PageColors(
        paper = Color(0xFF222326),
        ink = Color(0xFFD5D2CC),
        back = Color(0xFF2E2F33),
        highlight = Color(0xFF51462A),
        spine = Color(0xFF3B3C40),
      )
    ReaderTheme.Black ->
      PageColors(
        paper = Color.Black,
        ink = Color(0xFFB4B1AB),
        back = Color(0xFF161616),
        highlight = Color(0xFF3D3420),
        spine = Color(0xFF262626),
      )
    ReaderTheme.SoftPaper ->
      PageColors(
        paper = Color(0xFFF5F3EE),
        ink = Color(0xFF3B3B3B),
        back = Color(0xFFE6E3DC),
        highlight = Color(0xFFF0DFA6),
        spine = Color(0xFFD2CEC5),
      )
    ReaderTheme.Slate ->
      PageColors(
        paper = Color(0xFF2B3440),
        ink = Color(0xFFCDD3DA),
        back = Color(0xFF36404D),
        highlight = Color(0xFF4F4B33),
        spine = Color(0xFF45505E),
      )
    ReaderTheme.Custom -> custom.pageColors()
  }

internal fun ReaderColors.pageColors(): PageColors {
  val paper = parseHexColor(background) ?: Color.White
  val ink = parseHexColor(text) ?: Color.Black
  return PageColors(
    paper = paper,
    ink = ink,
    back = lerp(paper, ink, 0.07F),
    highlight = lerp(paper, Color(0xFFFFC94D), 0.4F),
    spine = lerp(paper, ink, 0.15F),
    link = link?.let(::parseHexColor),
    selection = selection?.let(::parseHexColor),
  )
}

/** The theme shown now, which for [ReaderTheme.Scheduled] depends on the time of day. */
@Composable
internal fun ReaderSettings.shownTheme(): ReaderTheme {
  if (theme != ReaderTheme.Scheduled) return theme
  val minute = minuteOfDay()
  return if (isNight(minute)) nightTheme else dayTheme
}

/** The colors of the pages, or null for the app's own. */
@Composable
internal fun ReaderSettings.pageColors(): PageColors? = shownTheme().pageColors(customColors)

internal fun ReaderSettings.isNight(minuteOfDay: Int): Boolean =
  if (nightStart <= nightEnd) {
    minuteOfDay in nightStart until nightEnd
  } else {
    minuteOfDay >= nightStart || minuteOfDay < nightEnd
  }

@Composable
private fun minuteOfDay(): Int {
  val minute by
    produceState(LocalTime.now().toMinuteOfDay()) {
      while (true) {
        delay((60 - LocalTime.now().second) * 1000L)
        value = LocalTime.now().toMinuteOfDay()
      }
    }
  return minute
}

private fun LocalTime.toMinuteOfDay(): Int = hour * 60 + minute

/** Shows the pages in [colors], the app's controls keep their own. */
@Composable
internal fun ReaderPageTheme(
  colors: PageColors?,
  content: @Composable () -> Unit,
) {
  val colorScheme =
    MaterialTheme.colorScheme.let { scheme ->
      if (colors == null) {
        scheme
      } else {
        scheme.copy(
          surface = colors.paper,
          onSurface = colors.ink,
          onSurfaceVariant = colors.ink.copy(alpha = 0.7F),
          surfaceContainer = colors.back,
          primaryContainer = colors.highlight,
          outlineVariant = colors.spine,
        )
      }
    }
  MaterialExpressiveTheme(colorScheme = colorScheme) {
    CompositionLocalProvider(
      LocalContentColor provides colorScheme.onSurface,
      content = content,
    )
  }
}
