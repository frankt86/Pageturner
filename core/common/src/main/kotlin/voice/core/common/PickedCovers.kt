package voice.core.common

import android.net.Uri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * Hands a cover from the cover search back to the screen that opened it, for books that the cover
 * search can't save itself.
 */
@SingleIn(AppScope::class)
@Inject
class PickedCovers {

  private val picks = MutableSharedFlow<PickedCover>(extraBufferCapacity = 1)

  val all: Flow<PickedCover>
    get() = picks

  fun pick(cover: PickedCover) {
    picks.tryEmit(cover)
  }
}

/** [file] is a temporary copy, which the receiver copies to keep. */
data class PickedCover(
  val key: String,
  val file: Uri,
)
