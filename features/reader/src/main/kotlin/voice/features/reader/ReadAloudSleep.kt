package voice.features.reader

import androidx.compose.animation.core.FastOutSlowInEasing
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The volume of the voice with [left] of the [fadeOut] to go, the same curve as audiobooks. */
internal fun fadeVolume(
  left: Duration,
  fadeOut: Duration,
): Float {
  if (fadeOut <= Duration.ZERO) return 1F
  val fraction = (left / fadeOut).toFloat().coerceIn(0F, 1F)
  return 1 - FastOutSlowInEasing.transform(1 - fraction)
}

internal val SHAKE_TO_RESUME = 30.seconds
