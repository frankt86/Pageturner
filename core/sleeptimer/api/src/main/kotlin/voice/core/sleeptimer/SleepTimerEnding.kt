package voice.core.sleeptimer

import kotlin.time.Duration

/** How the sleep timer ends, for the players other than the audiobook player, like read aloud. */
interface SleepTimerEnding {

  /** How long the volume goes down before the timer stops. */
  suspend fun fadeOut(): Duration

  /** Returns once the phone was shaken, which starts the timer again. */
  suspend fun awaitShake()
}
