package voice.core.playback

import android.net.Uri
import kotlin.time.Duration
import kotlinx.coroutines.flow.StateFlow

/** Reads an ebook aloud the way [PlayerController] plays an audiobook. */
interface EbookPlayback {

  /** The book read aloud, playing or paused, or null while there is none. */
  val state: StateFlow<EbookPlaybackState?>

  /**
   * Opens [book] at its place, paused unless it's read aloud already. Returns false when it has no
   * text to read aloud.
   */
  suspend fun load(book: Uri): Boolean

  fun play()

  fun pause()

  fun stop()

  /** Moves by about as much text as is read in [by], back when it's negative. */
  fun skip(by: Duration)

  /** Moves to [position] in the chapter. */
  fun seekTo(position: Duration)
}

/** [position] and [duration] are estimates from the length of the text of the chapter. */
data class EbookPlaybackState(
  val book: Uri,
  val title: String,
  val author: String?,
  val cover: String?,
  val section: Int,
  val chapter: String?,
  val playing: Boolean,
  val position: Duration,
  val duration: Duration,
)
