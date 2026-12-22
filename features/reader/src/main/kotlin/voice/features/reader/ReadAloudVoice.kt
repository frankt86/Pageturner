package voice.features.reader

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.Locale
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.core.logging.api.Logger

internal sealed interface VoiceStatus {
  data object Checking : VoiceStatus

  /** This phone has no natural voice for its language. */
  data class Unavailable(val problem: VoiceProblem) : VoiceStatus

  data object NotDownloaded : VoiceStatus

  /** [progress] is 0 to 1, or null as long as the size isn't known. */
  data class Downloading(val progress: Float?) : VoiceStatus

  data class DownloadFailed(val detail: String?) : VoiceStatus

  /** The voice is on the phone, but it couldn't speak the last time. */
  data class SpeechFailed(val detail: String?) : VoiceStatus

  data object Ready : VoiceStatus
}

internal data class VoiceChoice(
  val voices: List<NaturalVoice> = emptyList(),
  val selected: NaturalVoice? = null,
  val status: VoiceStatus = VoiceStatus.Checking,
)

/** The voice that reads aloud. It runs on the phone, once it's downloaded. */
@SingleIn(AppScope::class)
@Inject
class ReadAloudVoice(
  private val catalog: VoiceCatalog,
  private val speechMaker: SpeechMaker,
  private val player: SpeechPlayer,
  private val voiceNameStore: ReaderVoiceNameStore,
  dispatcherProvider: DispatcherProvider,
) {

  private data class Passage(
    val text: String,
    val voice: NaturalVoice,
  )

  private val scope = MainScope(dispatcherProvider)
  private val choosing = Mutex()
  private val downloads = mutableMapOf<NaturalVoice, Deferred<Boolean>>()
  private var upcoming: Pair<Passage, Deferred<SpeechAudio?>>? = null
  private var locale: Locale? = null

  // ux: a book read aloud goes on in the voice it has while another one downloads
  private var speaking: NaturalVoice? = null

  internal val choice: StateFlow<VoiceChoice>
    field = MutableStateFlow(VoiceChoice())

  /** Looks up which voices the phone has. */
  internal suspend fun refresh() {
    choosing.withLock {
      // platform: the speech service can need a moment, like after an update of it
      for (wait in ASK_AGAIN_AFTER) {
        lookUp()
        val problem = (choice.value.status as? VoiceStatus.Unavailable)?.problem ?: return
        if (problem.cause != VoiceProblem.Cause.Temporary) return
        choice.update { it.copy(status = VoiceStatus.Checking) }
        delay(wait)
      }
      lookUp()
    }
  }

  private suspend fun lookUp() {
    // ux: a tap on try again has to show that something happens
    choice.update {
      if (it.status is VoiceStatus.Unavailable) it.copy(status = VoiceStatus.Checking) else it
    }
    val locale = phoneLocale()
    val voices = catalog.voices(locale)
    val name = voiceNameStore.data.first()
    val selected = voices.firstOrNull { it.name == name } ?: voices.firstOrNull()
    if (locale != this.locale) speaking = null
    this.locale = locale
    if (selected == null) {
      choice.value = VoiceChoice(status = VoiceStatus.Unavailable(catalog.problem(locale)))
    } else {
      choice.update {
        if (it.selected == selected) it.copy(voices = voices) else VoiceChoice(voices, selected)
      }
      check(selected)
    }
  }

  internal suspend fun select(voice: NaturalVoice) = choosing.withLock {
    choice.update { it.copy(selected = voice, status = VoiceStatus.Checking) }
    val _ = voiceNameStore.updateData { voice.name }
    check(voice)
  }

  private suspend fun check(voice: NaturalVoice) {
    val availability =
      if (voice in downloads) VoiceAvailability.Downloading else catalog.availability(voice)
    when (availability) {
      VoiceAvailability.Ready -> show(voice, VoiceStatus.Ready)
      VoiceAvailability.NotDownloaded -> show(voice, VoiceStatus.NotDownloaded)
      is VoiceAvailability.Unavailable -> show(voice, VoiceStatus.Unavailable(availability.problem))
      VoiceAvailability.Downloading -> {
        if (choice.value.status !is VoiceStatus.Downloading) {
          show(voice, VoiceStatus.Downloading(progress = null))
        }
        // platform: another app can have started it, following it tells when it's done
        scope.launch {
          val _ = download(voice)
        }
      }
    }
  }

  private fun show(
    voice: NaturalVoice,
    status: VoiceStatus,
  ) {
    choice.update { if (it.selected == voice) it.copy(status = status) else it }
    if (status == VoiceStatus.Ready && choice.value.selected == voice) speaking = voice
  }

  /** Downloads the selected voice. Returns whether it's ready. */
  internal suspend fun download(): Boolean = choice.value.selected?.let { download(it) } == true

  private suspend fun download(voice: NaturalVoice): Boolean =
    downloads
      .getOrPut(voice) {
        // ux: the download goes on when the reader closes
        scope.async(start = CoroutineStart.LAZY) { follow(voice) }
      }
      .await()

  private suspend fun follow(voice: NaturalVoice): Boolean {
    show(voice, VoiceStatus.Downloading(progress = null))
    var total = 0L
    var completed = false
    var problem: String? = null
    try {
      catalog.download(voice).collect { download ->
        when (download) {
          is VoiceDownload.Started -> total = download.totalBytes
          is VoiceDownload.Progress -> {
            if (total > 0) {
              val progress = (download.bytes.toFloat() / total).coerceIn(0F, 1F)
              show(voice, VoiceStatus.Downloading(progress))
            }
          }
          VoiceDownload.Completed -> completed = true
          is VoiceDownload.Failed -> {
            completed = false
            problem = download.detail
          }
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Logger.w(e, "Could not download the voice ${voice.name}")
      problem = e.causes()
    } finally {
      downloads.remove(voice)
    }
    show(voice, if (completed) VoiceStatus.Ready else VoiceStatus.DownloadFailed(problem))
    return completed
  }

  /**
   * Gets a voice ready to speak. Downloads it if needed, as reading aloud also starts from the
   * library, the notification and the car, where there is nothing to download it with.
   */
  internal suspend fun prepare(): Boolean {
    if (speaking != null && locale == phoneLocale()) return true
    refresh()
    return when (choice.value.status) {
      VoiceStatus.Ready -> true
      VoiceStatus.Checking,
      is VoiceStatus.Unavailable,
      is VoiceStatus.SpeechFailed -> false
      VoiceStatus.NotDownloaded,
      is VoiceStatus.DownloadFailed,
      is VoiceStatus.Downloading -> download()
    }
  }

  /**
   * Speaks [text] and returns once it was played, or false if the voice can't speak. [next] is what
   * comes after, so it can be made while [text] plays and there is no pause in between.
   */
  internal suspend fun speak(
    text: String,
    next: String?,
    speed: Float,
    volume: () -> Float,
  ): Boolean {
    val voice = speaking ?: return false
    val passage = Passage(text, voice)
    val pending = upcoming
    upcoming = null
    val audio =
      if (pending != null && pending.first == passage) {
        pending.second.await()
      } else {
        pending?.second?.cancel()
        make(passage)
      }
    if (audio == null) {
      show(voice, VoiceStatus.SpeechFailed(speechMaker.problem))
      speaking = null
      return false
    }
    upcoming = next?.let { Passage(it, voice) }?.let { it to scope.async { make(it) } }
    return player.play(audio, speed, volume)
  }

  private suspend fun make(passage: Passage): SpeechAudio? {
    // guard: "* * *" between two scenes has nothing to say, which isn't a failure
    if (passage.text.none(Char::isLetterOrDigit)) {
      return SpeechAudio(sampleRate = 24_000, channels = 1, samples = ShortArray(0))
    }
    // guard: the speech service can be updated or restarted in the middle of a book
    return speechMaker.make(passage.text, passage.voice)
      ?: speechMaker.make(passage.text, passage.voice)
  }

  internal fun release() {
    upcoming?.second?.cancel()
    upcoming = null
    speechMaker.release()
  }

  // platform: the phone adds its regional preferences, like the first day of the week, to the
  // locale.
  // The speech service gets the whole tag, and only the language and the country name a voice.
  private fun phoneLocale(): Locale = Locale.getDefault().stripExtensions()

  private companion object {
    val ASK_AGAIN_AFTER = listOf(1.seconds, 3.seconds)
  }
}
