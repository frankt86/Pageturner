package voice.features.reader

import java.util.Locale
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion

/** A phone with two voices, which have to be downloaded. */
internal class FakeVoiceCatalog : VoiceCatalog {

  var voices = listOf(FIRST, SECOND)
  val availability = mutableMapOf<NaturalVoice, VoiceAvailability>()
  val downloaded = mutableListOf<NaturalVoice>()
  var download: Flow<VoiceDownload> = flow {
    emit(VoiceDownload.Started(totalBytes = 200))
    emit(VoiceDownload.Progress(bytes = 100))
    emit(VoiceDownload.Completed)
  }

  override suspend fun voices(locale: Locale): List<NaturalVoice> = voices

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
  var failures = 0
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
    return SpeechAudio(sampleRate = 24_000, channels = 1, samples = ShortArray(text.length))
  }

  override fun release() {
    released++
  }
}

/** Plays until it's stopped, unless [finishes]. */
internal class FakeSpeechPlayer : SpeechPlayer {

  var finishes = false
  val played = mutableListOf<SpeechAudio>()
  val speeds = mutableListOf<Float>()

  override suspend fun play(
    audio: SpeechAudio,
    speed: Float,
    volume: () -> Float,
  ): Boolean {
    played += audio
    speeds += speed
    if (!finishes) awaitCancellation()
    return true
  }
}
