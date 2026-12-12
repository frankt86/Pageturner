package voice.core.common

import android.net.Uri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Hands a cover from the cover search back to the screen that opened it, for books that the cover
 * search can't save itself. It waits until that screen shows again and takes it.
 */
@SingleIn(AppScope::class)
@Inject
class PickedCovers {

  private val pending = MutableStateFlow<PickedCover?>(null)

  val latest: StateFlow<PickedCover?>
    get() = pending

  fun pick(cover: PickedCover) {
    pending.value = cover
  }

  fun take(cover: PickedCover) {
    pending.compareAndSet(cover, null)
  }
}

/** [file] is a temporary copy, which the receiver copies to keep. */
data class PickedCover(
  val key: String,
  val file: Uri,
)
