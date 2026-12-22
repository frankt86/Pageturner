package voice.features.reader

import java.util.Locale
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion

/** A phone with two voices, which have to be downloaded. */
internal class FakeVoiceCatalog : VoiceCatalog {

  var voices = listOf(FIRST, SECOND)
  var problem = VoiceProblem(VoiceProblem.Cause.Unsupported, detail = "Reason 4")
  var asked = 0
  var locale: Locale? = null
  val availability = mutableMapOf<NaturalVoice, VoiceAvailability>()
  val downloaded = mutableListOf<NaturalVoice>()
  var download: Flow<VoiceDownload> = flow {
    emit(VoiceDownload.Started(totalBytes = 200))
    emit(VoiceDownload.Progress(bytes = 100))
    emit(VoiceDownload.Completed)
  }

  override suspend fun voices(locale: Locale): List<NaturalVoice> {
    asked++
    this.locale = locale
    return voices
  }

  override suspend fun problem(locale: Locale): VoiceProblem = problem

  override suspend fun availability(voice: NaturalVoice): VoiceAvailability =
    availability[voice] ?: VoiceAvailability.NotDownloaded

  override fun download(voice: NaturalVoice): Flow<VoiceDownload> {
    downloaded += voice
    return download.onCompletion { availability[voice] = VoiceAvailability.Ready }
  }

  companion object {
    val FIRST = NaturalVoice("star02", NaturalVoice.Gender.Female)
    val SECOND = NaturalVoice("star04", NaturalVoice.Gender.Male)
  }
}

internal class FakeSpeechMaker : SpeechMaker {

  val made = mutableListOf<Pair<String, NaturalVoice>>()
  private val texts = mutableMapOf<SpeechAudio, String>()
  var failures = 0
  override var problem: String? = null
  var released = 0

  override suspend fun make(
    text: String,
    voice: NaturalVoice,
  ): SpeechAudio? {
    made += text to voice
    if (failures > 0) {
      failures--
      return null
    }
    return SpeechAudio(sampleRate = 24_000, channels = 1, samples = ShortArray(text.length)).also {
      texts[it] = text
    }
  }

  fun textOf(audio: SpeechAudio): String = texts.getValue(audio)

  override fun release() {
    released++
  }
}

/** Plays until it's stopped, unless [onPlay] says something else. */
internal class FakeSpeechPlayer : SpeechPlayer {

  var onPlay: suspend (SpeechAudio) -> Boolean = { awaitCancellation() }
  val played = mutableListOf<SpeechAudio>()
  val speeds = mutableListOf<Float>()

  override suspend fun play(
    audio: SpeechAudio,
    speed: Float,
    volume: () -> Float,
  ): Boolean {
    played += audio
    speeds += speed
    return onPlay(audio)
  }
}
