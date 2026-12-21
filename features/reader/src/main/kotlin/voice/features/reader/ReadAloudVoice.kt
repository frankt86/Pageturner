package voice.features.reader

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Speaks with the voice the reader picked. */
@SingleIn(AppScope::class)
@Inject
class ReadAloudVoice(
  private val application: Application,
  private val naturalVoiceStore: ReaderNaturalVoiceStore,
  private val naturalSpeakerStore: ReaderNaturalSpeakerStore,
) {

  internal val natural by lazy { NeuralVoice(application) }
  private var phone: ReadAloud? = null

  internal var usesNatural = false
    private set

  /** Picks the voice, again for each start, so a voice that failed gets another chance. */
  internal suspend fun prepare() {
    usesNatural =
      naturalVoiceStore.data.first() && withContext(Dispatchers.IO) { natural.isDownloaded }
  }

  /**
   * Returns once [text] was spoken, or false when the phone can't speak. The phone's voice takes
   * over with [onNaturalFailed] when the natural one fails.
   */
  internal suspend fun speak(
    text: String,
    next: String?,
    speed: Float,
    volume: () -> Float,
    onNaturalFailed: () -> Unit,
  ): Boolean {
    if (usesNatural) {
      val speakers = naturalSpeakers(Locale.getDefault())
      val id = naturalSpeakerStore.data.first()
      val speaker = speakers.firstOrNull { it.id == id } ?: speakers.firstOrNull()
      if (speaker != null && natural.speak(text, next, speed, speaker, volume)) return true
      usesNatural = false
      onNaturalFailed()
    }
    val phone = phone ?: ReadAloud(application).also { phone = it }
    return phone.speak(text, speed, volume())
  }

  /** Frees the memory of the voices. */
  internal fun release() {
    phone?.shutdown()
    phone = null
    natural.release()
  }
}
