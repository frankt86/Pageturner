package voice.features.reader

import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.texttospeech.SpeechSynthesis
import com.google.mlkit.genai.texttospeech.SpeechSynthesizer
import com.google.mlkit.genai.texttospeech.SpeechSynthesizerOptions
import com.google.mlkit.genai.texttospeech.VoiceInfo
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import voice.core.common.DispatcherProvider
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

/** Why there is no voice. [detail] is technical, it's for someone who reports the problem. */
data class VoiceProblem(
  val cause: Cause,
  val detail: String,
) {
  enum class Cause {
    /** Google's speech service is missing or too old, the Play Store has a newer one. */
    SpeechServiceTooOld,

    /** Asking again a bit later can work. */
    Temporary,
    Unsupported,
  }
}

sealed interface VoiceAvailability {
  data object Ready : VoiceAvailability

  data object Downloading : VoiceAvailability

  data object NotDownloaded : VoiceAvailability

  data class Unavailable(val problem: VoiceProblem) : VoiceAvailability
}

sealed interface VoiceDownload {
  data class Started(val totalBytes: Long) : VoiceDownload

  data class Progress(val bytes: Long) : VoiceDownload

  data object Completed : VoiceDownload

  data class Failed(val detail: String) : VoiceDownload
}

/** The natural voices of the phone, and their download. */
interface VoiceCatalog {

  /** The voices that speak the language of [locale]. Empty if the phone has none. */
  suspend fun voices(locale: Locale): List<NaturalVoice>

  /** Why the phone has no voices for [locale]. */
  suspend fun problem(locale: Locale): VoiceProblem

  suspend fun availability(voice: NaturalVoice): VoiceAvailability

  fun download(voice: NaturalVoice): Flow<VoiceDownload>
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
class GoogleVoiceCatalog(
  private val application: Application,
  private val dispatcherProvider: DispatcherProvider,
) : VoiceCatalog {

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
      synthesizer = client(locale)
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

  private fun client(locale: Locale): SpeechSynthesizer =
    SpeechSynthesis.getClient(
      SpeechSynthesizerOptions.builder(locale).setVoiceFallbackEnabled(false).build(),
    )

  override suspend fun problem(locale: Locale): VoiceProblem {
    var synthesizer: SpeechSynthesizer? = null
    return try {
      synthesizer = client(locale)
      // platform: the list of voices is just empty when something is wrong, only the status of a
      // voice has a reason
      val probe = VoiceInfo("probe", locale, VoiceInfo.Gender.FEMALE, "probe")
      problem(synthesizer.checkStatus(probe).unavailableReason, locale)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Logger.w(e, "Could not ask why there are no voices for $locale")
      problem(e, locale)
    } finally {
      synthesizer?.close()
    }
  }

  private suspend fun problem(
    reason: Int,
    locale: Locale,
  ): VoiceProblem {
    val cause = voiceProblemCause(reason)
    val log = if (cause == VoiceProblem.Cause.Temporary) speechLog() else null
    return VoiceProblem(cause, detail("Reason $reason", locale, log))
  }

  private suspend fun problem(
    e: Exception,
    locale: Locale,
  ) = VoiceProblem(VoiceProblem.Cause.Temporary, detail(e.causes(), locale, log = null))

  private suspend fun detail(
    what: String,
    locale: Locale,
    log: String?,
  ): String {
    val version =
      withContext(dispatcherProvider.io) { speechServiceVersion(application.packageManager) }
    return listOfNotNull(
        what,
        "Google speech ${version ?: "missing"}",
        locale.toLanguageTag(),
        "${Build.MODEL}, Android ${Build.VERSION.SDK_INT}",
        log,
      )
      .joinToString(separator = "\n")
  }

  // platform: ML Kit only writes to the log why it couldn't ask the speech service. An app can read
  // its own lines of it.
  private suspend fun speechLog(): String? =
    withContext(dispatcherProvider.io) {
      try {
        val process =
          ProcessBuilder("logcat", "-d", "-v", "raw", "-t", "100", "-s", "SpeechSynthesizer")
            .redirectErrorStream(true)
            .start()
        try {
          lastProblem(process.inputStream.bufferedReader().readLines())
        } finally {
          process.destroy()
        }
      } catch (e: IOException) {
        Logger.w(e, "Could not read the log")
        null
      }
    }

  override suspend fun availability(voice: NaturalVoice): VoiceAvailability {
    val locale = offered?.first ?: Locale.getDefault()
    val (synthesizer, info) = find(voice) ?: return VoiceAvailability.Unavailable(problem(locale))
    return try {
      val result = synthesizer.checkStatus(info)
      when (result.status) {
        FeatureStatus.AVAILABLE -> VoiceAvailability.Ready
        FeatureStatus.DOWNLOADING -> VoiceAvailability.Downloading
        FeatureStatus.DOWNLOADABLE -> VoiceAvailability.NotDownloaded
        else -> VoiceAvailability.Unavailable(problem(result.unavailableReason, locale))
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Logger.w(e, "Could not check the voice ${voice.name}")
      VoiceAvailability.Unavailable(problem(e, locale))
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
          VoiceDownload.Failed(status.e.causes())
        }
      }
    }
  }

  private fun find(voice: NaturalVoice): Pair<SpeechSynthesizer, VoiceInfo>? {
    val offer = offered?.second ?: return null
    return offer.voices.firstOrNull { it.name == voice.name }?.let { offer.synthesizer to it }
  }
}

/** What the reasons of ML Kit mean for the reader. */
internal fun voiceProblemCause(reason: Int): VoiceProblem.Cause =
  when (reason) {
    SPEECH_SERVICES_MISSING,
    SPEECH_SERVICES_OUTDATED -> VoiceProblem.Cause.SpeechServiceTooOld
    UNKNOWN,
    TEMPORARY_ERROR -> VoiceProblem.Cause.Temporary
    else -> VoiceProblem.Cause.Unsupported
  }

private const val UNKNOWN = 1
private const val TEMPORARY_ERROR = 2
private const val SPEECH_SERVICES_MISSING = 6
private const val SPEECH_SERVICES_OUTDATED = 7

internal fun speechServiceVersion(packages: PackageManager): String? =
  try {
    val info = packages.getPackageInfo(GOOGLE_SPEECH_SERVICE, 0)
    "${info.longVersionCode} (${info.versionName})"
  } catch (_: PackageManager.NameNotFoundException) {
    null
  }

/** The last exception in [log] with its causes, but without the lines of the stack. */
internal fun lastProblem(log: List<String>): String? {
  val start = log.indexOfLast { it.startsWith("Failed") }
  if (start == -1) return null
  return log
    .drop(start)
    .map { it.trim() }
    .filterNot { it.isEmpty() || it.startsWith("at ") || it.startsWith("... ") }
    .joinToString(separator = "\n")
}

/** What went wrong and why, in one line per exception. */
internal fun Throwable.causes(): String =
  generateSequence(this) { it.cause }
    .take(5)
    .joinToString(separator = "\n") { e ->
      val name = if (e is GenAiException) "ML Kit error ${e.errorCode}" else e.javaClass.name
      listOfNotNull(name, e.message).joinToString(separator = ": ")
    }
