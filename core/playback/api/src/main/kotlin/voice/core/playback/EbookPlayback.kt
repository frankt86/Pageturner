package voice.core.playback

import android.net.Uri
import kotlin.time.Duration
import kotlinx.coroutines.flow.StateFlow

interface EbookPlayback {

  val state: StateFlow<EbookPlaybackState?>

  suspend fun load(book: Uri): Boolean

  fun play()

  fun pause()

  fun stop()

  fun skip(by: Duration)

  fun seekTo(position: Duration)
}

data class EbookPlaybackState(
  val book: Uri,
  val title: String,
  val author: String?,
  val cover: String?,
  val section: Int,
  val chapter: String?,
  val playing: Boolean,
  // platform: a voice doesn't say how long a text takes, so both are estimates
  val position: Duration,
  val duration: Duration,
)
