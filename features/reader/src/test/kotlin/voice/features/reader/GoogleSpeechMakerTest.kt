package voice.features.reader

import android.app.Application
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import java.io.File
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GoogleSpeechMakerTest {

  private val application: Application = ApplicationProvider.getApplicationContext()
  private val star = Voice("en-us-x-star02-local", Locale.US, 500, 200, false, emptySet())
  private val other = Voice("en-us-x-tpf-local", Locale.US, 400, 200, false, emptySet())
  private val listener = slot<UtteranceProgressListener>()
  private val asked = CompletableDeferred<Unit>()

  /** Answers each text with a sample per letter. */
  private var answer: (String, File) -> Unit = { id, file ->
    file.writeBytes(wav(shortArrayOf(1, 2, 3)))
    listener.captured.onDone(id)
  }
  private val service =
    mockk<TextToSpeech>(relaxed = true) {
      every { voices } returns setOf(other, star)
      every { setVoice(any()) } returns TextToSpeech.SUCCESS
      every { setOnUtteranceProgressListener(capture(listener)) } returns TextToSpeech.SUCCESS
      every { synthesizeToFile(any<CharSequence>(), any(), any<File>(), any()) } answers
        {
          answer(arg(3), arg(2))
          val _ = asked.complete(Unit)
          TextToSpeech.SUCCESS
        }
    }
  private var connections = 0
  private var status = TextToSpeech.SUCCESS
  private val maker =
    GoogleSpeechMaker(application).apply {
      connect = { listener ->
        connections++
        listener.onInit(status)
        service
      }
    }
  private val voice = NaturalVoice("en-us-x-star02")

  private fun leftFiles() = File(application.cacheDir, "readAloud").listFiles().orEmpty().toList()

  @Test
  fun `the voice of the service speaks, and its file is gone after`() = runBlocking {
    val audio = assertNotNull(maker.make("One.", voice))
    assertNotNull(maker.make("Two.", voice))

    assertContentEquals(expected = shortArrayOf(1, 2, 3), actual = audio.samples)
    verify { service.setVoice(star) }
    assertEquals(expected = 1, actual = connections)
    assertEquals(expected = emptyList(), actual = leftFiles())
  }

  @Test
  fun `a voice the service doesn't have makes no speech in another voice`() = runBlocking {
    assertNull(maker.make("One.", NaturalVoice("en-us-x-star05")))

    verify(exactly = 0) { service.synthesizeToFile(any<CharSequence>(), any(), any<File>(), any()) }
  }

  @Test
  fun `a phone without the service makes no speech`() = runBlocking {
    status = TextToSpeech.ERROR

    assertNull(maker.make("One.", voice))

    verify { service.shutdown() }
  }

  @Test
  fun `after an error it connects again`() = runBlocking {
    val works = answer
    answer = { id, _ -> listener.captured.onError(id, TextToSpeech.ERROR_SERVICE) }
    assertNull(maker.make("One.", voice))
    assertEquals(
      expected = "Google's speech service failed with ${TextToSpeech.ERROR_SERVICE}",
      actual = maker.problem,
    )

    answer = works
    assertNotNull(maker.make("One.", voice))

    assertEquals(expected = 2, actual = connections)
    assertEquals(expected = emptyList(), actual = leftFiles())
  }

  @Test
  fun `a passage no longer needed stops the service`() = runBlocking {
    answer = { _, file -> file.writeBytes(ByteArray(10)) }
    val making =
      launch(Dispatchers.Default) {
        val _ = maker.make("One.", voice)
      }
    asked.await()

    making.cancelAndJoin()

    verify { service.stop() }
    assertEquals(expected = emptyList(), actual = leftFiles())
  }
}
