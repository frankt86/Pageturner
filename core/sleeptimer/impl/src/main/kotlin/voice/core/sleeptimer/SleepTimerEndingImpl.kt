package voice.core.sleeptimer

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import kotlin.time.Duration
import kotlinx.coroutines.flow.first

@ContributesBinding(AppScope::class)
class SleepTimerEndingImpl
internal constructor(
  private val fadeOutStore: FadeOutStore,
  private val shakeDetector: ShakeDetector,
) : SleepTimerEnding {

  override suspend fun fadeOut(): Duration = fadeOutStore.data.first()

  override suspend fun awaitShake() {
    shakeDetector.detect()
  }
}
