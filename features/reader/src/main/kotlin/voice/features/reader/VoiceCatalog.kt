package voice.features.reader

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.texttospeech.SpeechSynthesis
import com.google.mlkit.genai.texttospeech.SpeechSynthesizer
import com.google.mlkit.genai.texttospeech.SpeechSynthesizerOptions
import com.google.mlkit.genai.texttospeech.VoiceInfo
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import voice.core.logging.api.Logger

/** A natural voice that Google's speech service speaks on the phone. */
data class NaturalVoice(
  val name: String,
  val gender: Gender = Gender.Unknown,
) {
  enum class Gender {
    Female,
    Male,
    Unknown,
  }
}

enum class VoiceAvailability {
  Ready,
  Downloading,
  NotDownloaded,
  Unavailable,
}

sealed interface VoiceDownload {
  data class Started(val totalBytes: Long) : VoiceDownload

  data class Progress(val bytes: Long) : VoiceDownload

  data object Completed : VoiceDownload

  data object Failed : VoiceDownload
}

/** The natural voices of the phone, and their download. */
interface VoiceCatalog {

  /** The voices that speak the language of [locale]. Empty if the phone has none. */
  suspend fun voices(locale: Locale): List<NaturalVoice>

  suspend fun availability(voice: NaturalVoice): VoiceAvailability

  fun download(voice: NaturalVoice): Flow<VoiceDownload>
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
class GoogleVoiceCatalog : VoiceCatalog {

  private class Offer(
    val synthesizer: SpeechSynthesizer,
    val voices: List<VoiceInfo>,
  )

  private var offered: Pair<Locale, Offer>? = null

  override suspend fun voices(locale: Locale): List<NaturalVoice> {
    val offer =
      offered?.takeIf { it.first == locale }?.second
        ?: offer(locale)
        // platform: a phone set to English (Germany) still gets the English voices
        ?: offer(Locale.forLanguageTag(locale.language))
        ?: return emptyList()
    offered = locale to offer
    return offer.voices
      .map { voice ->
        NaturalVoice(
          name = voice.name,
          gender =
            when (voice.gender) {
              VoiceInfo.Gender.FEMALE -> NaturalVoice.Gender.Female
              VoiceInfo.Gender.MALE -> NaturalVoice.Gender.Male
              else -> NaturalVoice.Gender.Unknown
            },
        )
      }
      .sortedBy { it.name }
  }

  private suspend fun offer(locale: Locale): Offer? {
    var synthesizer: SpeechSynthesizer? = null
    var offer: Offer? = null
    try {
      synthesizer =
        SpeechSynthesis.getClient(
          SpeechSynthesizerOptions.builder(locale).setVoiceFallbackEnabled(false).build(),
        )
      offer =
        synthesizer
          .getSupportedVoices(locale)
          .takeIf { it.isNotEmpty() }
          ?.let { Offer(synthesizer, it) }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Logger.w(e, "Could not ask for the voices of $locale")
    } finally {
      // guard: a client keeps an empty answer, so asking again needs a new one
      if (offer == null) synthesizer?.close()
    }
    return offer
  }

  override suspend fun availability(voice: NaturalVoice): VoiceAvailability {
    val (synthesizer, info) = find(voice) ?: return VoiceAvailability.Unavailable
    return try {
      when (synthesizer.checkStatus(info).status) {
        FeatureStatus.AVAILABLE -> VoiceAvailability.Ready
        FeatureStatus.DOWNLOADING -> VoiceAvailability.Downloading
        FeatureStatus.DOWNLOADABLE -> VoiceAvailability.NotDownloaded
        else -> VoiceAvailability.Unavailable
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Logger.w(e, "Could not check the voice ${voice.name}")
      VoiceAvailability.Unavailable
    }
  }

  override fun download(voice: NaturalVoice): Flow<VoiceDownload> {
    val (synthesizer, info) = find(voice) ?: return emptyFlow()
    return synthesizer.download(info).map { status ->
      when (status) {
        is DownloadStatus.DownloadStarted -> VoiceDownload.Started(status.bytesToDownload)
        is DownloadStatus.DownloadProgress -> VoiceDownload.Progress(status.totalBytesDownloaded)
        is DownloadStatus.DownloadCompleted -> VoiceDownload.Completed
        is DownloadStatus.DownloadFailed -> {
          Logger.w(status.e, "Could not download the voice ${voice.name}")
          VoiceDownload.Failed
        }
      }
    }
  }

  private fun find(voice: NaturalVoice): Pair<SpeechSynthesizer, VoiceInfo>? {
    val offer = offered?.second ?: return null
    return offer.voices.firstOrNull { it.name == voice.name }?.let { offer.synthesizer to it }
  }
}
