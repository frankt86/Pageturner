package voice.features.reader

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import voice.core.data.HighlightColor

// highlighter ink like on paper, so it's not taken from the theme
internal fun HighlightColor.ink(): Color =
  when (this) {
    HighlightColor.Yellow -> Color(0xFFFFD54F)
    HighlightColor.Green -> Color(0xFF81C784)
    HighlightColor.Blue -> Color(0xFF64B5F6)
    HighlightColor.Pink -> Color(0xFFF48FB1)
  }

/**
 * Takes the taps on the pages before the page turning below sees them, and calls [onTap] with where
 * the tap was across the page, from 0 to 1. [onTap] is called for each touch, so it has to read the
 * latest state itself.
 */
internal fun Modifier.pageTaps(onTap: (Float) -> Unit): Modifier =
  pointerInput(Unit) {
    awaitEachGesture {
      val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
      // a touch at the edge that's ignored
      if (down.isConsumed) return@awaitEachGesture
      val up =
        withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { awaitTapUp(down) }
          ?: return@awaitEachGesture
      onTap(up.position.x / size.width)
      up.consume()
    }
  }

// null when the finger moves away, then it's a page turn
private suspend fun AwaitPointerEventScope.awaitTapUp(
  down: PointerInputChange,
): PointerInputChange? {
  while (true) {
    val change =
      awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
        ?: return null
    if (change.isConsumed) return null
    if (!change.pressed) return change
    if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) return null
  }
}
