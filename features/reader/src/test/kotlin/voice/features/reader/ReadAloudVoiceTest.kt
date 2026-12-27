package voice.features.reader

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import voice.core.common.DispatcherProvider
import voice.core.store.Store
import voice.features.reader.FakeVoiceCatalog.Companion.FIRST
import voice.features.reader.FakeVoiceCatalog.Companion.SECOND

class ReadAloudVoiceTest {

  private val dispatcher = StandardTestDispatcher()
  private val scope = TestScope(dispatcher)
  private val catalog = FakeVoiceCatalog()
  private val speechMaker = FakeSpeechMaker()
  private val player = FakeSpeechPlayer().apply { onPlay = { true } }
  private val nameStore = ReaderVoiceNameStore(Store(""))
  private val voice =
    ReadAloudVoice(
      catalog = catalog,
      speechMaker = speechMaker,
      player = player,
      voiceNameStore = nameStore,
      dispatcherProvider = DispatcherProvider(dispatcher, dispatcher, dispatcher, dispatcher),
    )

  private val status: VoiceStatus
    get() = voice.choice.value.status

  private suspend fun speak(
    text: String,
    next: String? = null,
  ) = voice.speak(text, next, speed = 1.5F, volume = { 1F })

  @Test
  fun `a voice already on the phone speaks without a download`() = scope.runTest {
    catalog.availability[FIRST] = VoiceAvailability.Ready

    assertTrue(voice.prepare())
    assertTrue(speak("Hello there."))

    assertEquals(expected = emptyList(), actual = catalog.downloaded)
    assertEquals(expected = listOf("Hello there." to FIRST), actual = speechMaker.made)
    assertEquals(expected = listOf(1.5F), actual = player.speeds)
  }

  @Test
  fun `the voice is offered for download, and downloads with its progress`() = scope.runTest {
    voice.refresh()
    assertEquals(
      expected = VoiceChoice(listOf(FIRST, SECOND), FIRST, VoiceStatus.NotDownloaded),
      actual = voice.choice.value,
    )

    val goOn = CompletableDeferred<Unit>()
    catalog.download = flow {
      emit(VoiceDownload.Started(totalBytes = 200))
      emit(VoiceDownload.Progress(bytes = 50))
      goOn.await()
      emit(VoiceDownload.Completed)
    }
    launch { assertTrue(voice.download()) }
    runCurrent()
    assertEquals(expected = VoiceStatus.Downloading(0.25F), actual = status)

    val _ = goOn.complete(Unit)
    runCurrent()
    assertEquals(expected = VoiceStatus.Ready, actual = status)
  }

  @Test
  fun `reading aloud downloads the voice if it's missing`() = scope.runTest {
    assertTrue(voice.prepare())

    assertEquals(expected = listOf(FIRST), actual = catalog.downloaded)
    assertTrue(speak("Hello there."))
  }

  @Test
  fun `a download that goes on isn't started twice, even when the one who waited left`() =
    scope.runTest {
      val goOn = CompletableDeferred<Unit>()
      catalog.download = flow {
        goOn.await()
        emit(VoiceDownload.Completed)
      }
      val reading = launch {
        val _ = voice.prepare()
      }
      runCurrent()
      reading.cancel()
      runCurrent()
      voice.refresh()
      assertEquals(expected = VoiceStatus.Downloading(progress = null), actual = status)

      val _ = goOn.complete(Unit)
      runCurrent()

      assertEquals(expected = VoiceStatus.Ready, actual = status)
      assertEquals(expected = listOf(FIRST), actual = catalog.downloaded)
    }

  @Test
  fun `a failed download can be tried again`() = scope.runTest {
    voice.refresh()
    val works = catalog.download
    catalog.download = flowOf(VoiceDownload.Failed("No space"))
    assertFalse(voice.download())
    assertEquals(expected = VoiceStatus.DownloadFailed("No space"), actual = status)

    catalog.download = flow { throw IllegalStateException("No connection") }
    assertFalse(voice.download())
    assertEquals(
      expected = VoiceStatus.DownloadFailed("java.lang.IllegalStateException: No connection"),
      actual = status,
    )

    catalog.download = works
    assertTrue(voice.download())
    assertEquals(expected = VoiceStatus.Ready, actual = status)
  }

  @Test
  fun `a phone without a voice for its language can't read aloud`() = scope.runTest {
    catalog.voices = emptyList()

    assertFalse(voice.prepare())

    assertEquals(expected = VoiceStatus.Unavailable(catalog.problem), actual = status)
    assertEquals(expected = 1, actual = catalog.asked)
    assertFalse(speak("Hello there."))
    assertEquals(expected = emptyList(), actual = speechMaker.made)
  }

  @Test
  fun `the regional preferences of the phone don't matter for the voice`() = scope.runTest {
    val before = Locale.getDefault()
    Locale.setDefault(Locale.forLanguageTag("en-US-u-fw-mon-ms-ussystem-mu-fahrenhe"))
    try {
      assertTrue(voice.prepare())
      assertTrue(voice.prepare())
    } finally {
      Locale.setDefault(before)
    }

    assertEquals(expected = Locale.US, actual = catalog.locale)
    assertEquals(expected = 1, actual = catalog.asked)
  }

  @Test
  fun `a speech service that needs a moment is asked again`() = scope.runTest {
    val voices = catalog.voices
    catalog.voices = emptyList()
    catalog.problem = VoiceProblem(VoiceProblem.Cause.Temporary, detail = "Reason 2")

    val looking = launch { voice.refresh() }
    runCurrent()
    assertEquals(expected = VoiceStatus.Checking, actual = status)
    catalog.voices = voices
    looking.join()

    assertEquals(expected = VoiceStatus.NotDownloaded, actual = status)
    assertEquals(expected = 2, actual = catalog.asked)
  }

  @Test
  fun `a speech service that never answers shows its problem`() = scope.runTest {
    catalog.voices = emptyList()
    catalog.problem = VoiceProblem(VoiceProblem.Cause.Temporary, detail = "Reason 2")

    voice.refresh()

    assertEquals(expected = VoiceStatus.Unavailable(catalog.problem), actual = status)
    assertEquals(expected = 3, actual = catalog.asked)
  }

  @Test
  fun `a voice that can't speak shows its problem, and can start again`() = scope.runTest {
    assertTrue(voice.prepare())
    speechMaker.failures = 2
    speechMaker.problem = "No answer"

    assertFalse(speak("Hello there."))
    assertEquals(expected = VoiceStatus.SpeechFailed("No answer"), actual = status)

    assertTrue(voice.prepare())
    assertEquals(expected = VoiceStatus.Ready, actual = status)
    assertTrue(speak("Hello there."))
  }

  @Test
  fun `the voice picked is kept, and the old one speaks until it's downloaded`() = scope.runTest {
    catalog.availability[FIRST] = VoiceAvailability.Ready
    assertTrue(voice.prepare())

    voice.select(SECOND)
    assertEquals(expected = VoiceStatus.NotDownloaded, actual = status)
    assertEquals(expected = "star04", actual = nameStore.data.first())
    assertTrue(speak("One is here."))

    assertTrue(voice.download())
    assertTrue(speak("Two is here."))
    assertEquals(
      expected = listOf("One is here." to FIRST, "Two is here." to SECOND),
      actual = speechMaker.made,
    )

    voice.refresh()
    assertEquals(expected = SECOND, actual = voice.choice.value.selected)
  }

  @Test
  fun `the next passage is made while one plays, and only once`() = scope.runTest {
    assertTrue(voice.prepare())

    assertTrue(speak("One is here.", next = "Two is here."))
    runCurrent()
    assertEquals(
      expected = listOf("One is here.", "Two is here."),
      actual = speechMaker.made.map { it.first },
    )
    assertTrue(speak("Two is here."))

    assertEquals(expected = 2, actual = speechMaker.made.size)
    assertEquals(expected = 2, actual = player.played.size)
  }

  @Test
  fun `a break between scenes has nothing to say and reading goes on`() = scope.runTest {
    assertTrue(voice.prepare())

    assertTrue(speak("* * *"))

    assertEquals(expected = emptyList(), actual = speechMaker.made)
  }

  @Test
  fun `a passage that fails once is made again, twice stops the reading`() = scope.runTest {
    assertTrue(voice.prepare())
    speechMaker.failures = 1
    assertTrue(speak("One is here."))

    speechMaker.failures = 2
    assertFalse(speak("Two is here."))

    assertTrue(voice.prepare())
    assertTrue(speak("Two is here."))
  }

  @Test
  fun `letting go of the voice also frees the speech service`() = scope.runTest {
    voice.release()

    assertEquals(expected = 1, actual = speechMaker.released)
  }
}
