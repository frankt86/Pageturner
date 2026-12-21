package voice.features.reader

import android.app.Application
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import voice.core.logging.api.Logger

/** Turns text into speech with a natural voice. */
interface SpeechMaker {

  /** Why the last text couldn't be spoken, for someone who reports the problem. */
  val problem: String?

  /** Returns null if the voice can't speak. */
  suspend fun make(
    text: String,
    voice: NaturalVoice,
  ): SpeechAudio?

  fun release()
}

// platform: ML Kit plays its speech itself, one text after the other, without a speed or a volume.
// Its voices are the ones of Google's speech service, which also writes them to a file.
internal const val GOOGLE_SPEECH_SERVICE = "com.google.android.tts"

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
class GoogleSpeechMaker(private val application: Application) : SpeechMaker {

  internal var connect: (TextToSpeech.OnInitListener) -> TextToSpeech = { listener ->
    TextToSpeech(application, listener, GOOGLE_SPEECH_SERVICE)
  }

  @Volatile
  override var problem: String? = null
    private set

  private val mutex = Mutex()
  private val pending = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
  private var service: TextToSpeech? = null

  private val progressListener =
    object : UtteranceProgressListener() {
      override fun onStart(utteranceId: String) {}

      override fun onDone(utteranceId: String) = finish(utteranceId, made = true)

      @Deprecated("Deprecated in Java")
      override fun onError(utteranceId: String) = finish(utteranceId, made = false)

      override fun onError(
        utteranceId: String,
        errorCode: Int,
      ) {
        fail("Google's speech service failed with $errorCode")
        finish(utteranceId, made = false)
      }

      override fun onStop(
        utteranceId: String,
        interrupted: Boolean,
      ) = finish(utteranceId, made = false)
    }

  private fun fail(message: String) {
    problem = message
    Logger.w(message)
  }

  private fun finish(
    utteranceId: String,
    made: Boolean,
  ) {
    val _ = pending.remove(utteranceId)?.complete(made)
  }

  override suspend fun make(
    text: String,
    voice: NaturalVoice,
  ): SpeechAudio? =
    withContext(Dispatchers.IO) {
      mutex.withLock {
        val service = service ?: connected() ?: return@withContext null
        val audio = write(service, text, voice)
        if (audio == null) {
          // guard: a service that stopped answering only works again after a new connection
          service.shutdown()
          this@GoogleSpeechMaker.service = null
        }
        audio
      }
    }

  private suspend fun connected(): TextToSpeech? {
    val initialized = CompletableDeferred<Int>()
    val connecting = connect { status ->
      val _ = initialized.complete(status)
    }
    try {
      val status = withTimeoutOrNull(CONNECT_WITHIN) { initialized.await() }
      if (status == TextToSpeech.SUCCESS) {
        val _ = connecting.setOnUtteranceProgressListener(progressListener)
        service = connecting
      } else {
        fail("Could not connect to Google's speech service, status $status")
      }
    } finally {
      if (service !== connecting) connecting.shutdown()
    }
    return service
  }

  private suspend fun write(
    service: TextToSpeech,
    text: String,
    voice: NaturalVoice,
  ): SpeechAudio? {
    val installed = service.voices.orEmpty().named(voice.name)
    if (installed == null || service.setVoice(installed) != TextToSpeech.SUCCESS) {
      val names = service.voices.orEmpty().map { it.name }.filter { "star" in it }.sorted()
      fail("Google's speech service doesn't have the voice ${voice.name}, only $names")
      return null
    }
    val folder = File(application.cacheDir, "readAloud").apply { mkdirs() }
    val id = UUID.randomUUID().toString()
    val file = File(folder, "$id.wav")
    val written = CompletableDeferred<Boolean>()
    pending[id] = written
    return try {
      if (service.synthesizeToFile(text, Bundle(), file, id) != TextToSpeech.SUCCESS) {
        fail("Google's speech service refused the text")
        return null
      }
      when (withTimeoutOrNull(MAKE_WITHIN) { written.await() }) {
        true -> {
          val audio = readWav(file.readBytes())
          if (audio == null) fail("Google's speech service wrote no sound")
          audio
        }
        // the listener knows the error
        false -> null
        null -> {
          fail("Google's speech service didn't answer")
          null
        }
      }
    } finally {
      if (pending.remove(id) != null) {
        val _ = service.stop()
      }
      file.delete()
    }
  }

  override fun release() {
    // order: the passage being made holds the lock, the service goes after it
    CoroutineScope(Dispatchers.IO).launch {
      mutex.withLock {
        service?.shutdown()
        service = null
      }
    }
  }

  private companion object {
    val CONNECT_WITHIN = 10.seconds
    val MAKE_WITHIN = 30.seconds
  }
}

/** ML Kit names a voice like the speech service does, without the "-local" at its end. */
internal fun Collection<Voice>.named(name: String): Voice? = firstOrNull {
  it.name.removeSuffix("-local").equals(name, ignoreCase = true)
}
