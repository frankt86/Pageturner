package voice.features.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class ReadAloudSleepTest {

  @Test
  fun `the voice fades from full volume to silence`() {
    assertEquals(1F, fadeVolume(left = 10.seconds, fadeOut = 10.seconds))
    assertEquals(0F, fadeVolume(left = Duration.ZERO, fadeOut = 10.seconds), 0.001F)
  }

  @Test
  fun `the volume goes down as the time runs out`() {
    val volumes = (10 downTo 0).map { fadeVolume(left = it.seconds, fadeOut = 10.seconds) }

    assertTrue(volumes.zipWithNext().all { (before, after) -> after <= before })
  }

  @Test
  fun `without a fade out the volume stays`() {
    assertEquals(1F, fadeVolume(left = Duration.ZERO, fadeOut = Duration.ZERO))
  }
}
