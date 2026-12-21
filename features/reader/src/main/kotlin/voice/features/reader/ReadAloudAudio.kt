package voice.features.reader

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import dev.zacsweers.metro.Inject
import kotlin.time.Duration.Companion.minutes

/** Shares the speaker with other apps and keeps the phone awake while a book is read aloud. */
@Inject
class ReadAloudAudio(private val application: Application) {

  internal interface Listener {
    /** Another app needs the speaker, only for a while when [transient], or it was unplugged. */
    fun onInterrupted(transient: Boolean)

    fun onInterruptionEnd()
  }

  private val audioManager = application.getSystemService<AudioManager>()!!
  private val wakeLock by lazy {
    application
      .getSystemService<PowerManager>()!!
      .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Pageturner:ReadAloud")
      .apply { setReferenceCounted(false) }
  }
  private var request: AudioFocusRequest? = null
  private var unplugged: BroadcastReceiver? = null

  /** Returns false while another app, like a phone call, doesn't share the speaker. */
  internal fun start(listener: Listener): Boolean {
    stop()
    val request =
      AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(
          AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build(),
        )
        // ux: speech under another voice, like directions, can't be understood
        .setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener { change ->
          when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> listener.onInterruptionEnd()
            AudioManager.AUDIOFOCUS_LOSS -> listener.onInterrupted(transient = false)
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ->
              listener.onInterrupted(transient = true)
          }
        }
        .build()
    if (audioManager.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
      return false
    }
    this.request = request
    val receiver =
      object : BroadcastReceiver() {
        override fun onReceive(
          context: Context,
          intent: Intent,
        ) {
          listener.onInterrupted(transient = false)
        }
      }
    ContextCompat.registerReceiver(
      application,
      receiver,
      IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
      ContextCompat.RECEIVER_NOT_EXPORTED,
    )
    unplugged = receiver
    return true
  }

  /** Called for each passage, so a reading that hangs lets the phone sleep. */
  internal fun keepAwake() {
    wakeLock.acquire(5.minutes.inWholeMilliseconds)
  }

  internal fun letSleep() {
    if (wakeLock.isHeld) wakeLock.release()
  }

  internal fun stop() {
    letSleep()
    val focus = request
    if (focus != null) audioManager.abandonAudioFocusRequest(focus)
    request = null
    unplugged?.let(application::unregisterReceiver)
    unplugged = null
  }
}
