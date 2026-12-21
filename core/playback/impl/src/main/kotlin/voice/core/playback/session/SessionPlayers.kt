package voice.core.playback.session

import android.app.PendingIntent
import android.content.Context
import android.net.Uri
import androidx.media3.session.MediaSession
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import voice.core.playback.EbookPlayback
import voice.core.playback.di.PlaybackScope
import voice.core.playback.notification.MainActivityIntentProvider
import voice.core.playback.player.VoicePlayer

/**
 * The session plays audiobooks with [VoicePlayer], and with [EbookPlayer] while an ebook is read
 * aloud, so both have one notification and one place in the car.
 */
@SingleIn(PlaybackScope::class)
@Inject
class SessionPlayers(
  private val voicePlayer: VoicePlayer,
  private val ebookPlayer: EbookPlayer,
  private val ebookPlayback: EbookPlayback,
  private val mainActivityIntentProvider: MainActivityIntentProvider,
  private val context: Context,
  private val scope: CoroutineScope,
) {

  private lateinit var session: MediaSession
  private var opensEbook: Uri? = null

  internal val readsAloud: Boolean
    get() = ebookPlayback.state.value != null

  internal fun attach(session: MediaSession) {
    this.session = session
    scope.launch {
      ebookPlayback.state.collect {
        update()
        ebookPlayer.refresh()
      }
    }
  }

  /** Returns false when the book has no text to read aloud. */
  internal suspend fun load(ebook: MediaId.Ebook): Boolean {
    if (!ebookPlayback.load(ebook.uri)) return false
    update()
    return true
  }

  internal fun useAudiobooks() {
    ebookPlayback.stop()
    update()
  }

  internal fun release() {
    ebookPlayback.stop()
    ebookPlayer.release()
  }

  private fun update() {
    val ebook = ebookPlayback.state.value
    val player = if (ebook != null) ebookPlayer else voicePlayer
    if (session.player !== player) {
      if (ebook != null) {
        voicePlayer.pause()
        ebookPlayer.refresh()
      }
      session.player = player
    }
    if (opensEbook == ebook?.book) return
    opensEbook = ebook?.book
    session.setSessionActivity(
      if (ebook != null) {
        PendingIntent.getActivity(
          context,
          0,
          mainActivityIntentProvider.ebookIntent(ebook.book.toString()),
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
      } else {
        mainActivityIntentProvider.toCurrentBook()
      },
    )
  }
}
