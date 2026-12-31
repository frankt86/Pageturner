package voice.features.reader

import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
import io.mockk.verify
import io.mockk.verifyOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import voice.core.common.DispatcherProvider
import voice.core.data.BookCategory
import voice.core.data.BookId
import voice.core.data.Ebook
import voice.core.data.EbookFormat
import voice.core.data.EbookPosition
import voice.core.data.store.EbooksStore
import voice.core.playback.PlayerController
import voice.core.sleeptimer.SleepTimerEnding
import voice.core.store.Store

@RunWith(AndroidJUnit4::class)
class ReadAloudPlaybackTest {

  private val dispatcher = StandardTestDispatcher()
  private val scope = TestScope(dispatcher)
  private val emma = ebook("emma")
  private val persuasion = ebook("persuasion")
  private val store = EbooksStore(Store(listOf(emma, persuasion, ebook("pictures"))))
  private val emmaText =
    FakeBook(
      "The first sentence is here. The second sentence is here. The third sentence is here.",
      "The next chapter begins here. The next chapter ends here.",
    )
  private val persuasionText = FakeBook("Another book starts here.")
  private val books =
    mockk<ReadAloudBooks> {
      coEvery { open(any()) } answers
        {
          when (firstArg<Ebook>().uri) {
            emma.uri -> emmaText
            persuasion.uri -> persuasionText
            else -> FakeBook("", "  ")
          }
        }
    }
  private val spoken = mutableListOf<String>()
  private var speaking = CompletableDeferred<Unit>()
  private val voice =
    mockk<ReadAloudVoice>(relaxed = true) {
      coEvery { prepare() } returns true
      coEvery { speak(any(), any(), any(), any()) } coAnswers
        {
          spoken += firstArg<String>()
          speaking = CompletableDeferred()
          speaking.await()
          true
        }
    }
  private val listener = slot<ReadAloudAudio.Listener>()
  private val audio =
    mockk<ReadAloudAudio>(relaxed = true) { every { start(capture(listener)) } returns true }
  private val playerController = mockk<PlayerController> { every { showEbook() } just runs }
  private val sleepTimerEnding =
    object : SleepTimerEnding {
      override suspend fun fadeOut(): Duration = 10.seconds

      override suspend fun awaitShake() = awaitCancellation()
    }
  private val speechRate = ReaderSpeechRateStore(Store(1F))
  private val readingTime = mockk<ReadingTimeRecorder>(relaxed = true)
  private val playback =
    ReadAloudPlayback(
      store = store,
      books = books,
      voice = voice,
      audio = audio,
      speechRateStore = speechRate,
      sleepTimerEnding = sleepTimerEnding,
      readingTime = readingTime,
      komgaSync = mockk(relaxed = true),
      playerController = playerController,
      clock =
        object : Clock {
          override fun now(): Instant =
            Instant.fromEpochMilliseconds(1_000_000) + scope.testScheduler.currentTime.milliseconds
        },
      dispatcherProvider = DispatcherProvider(dispatcher, dispatcher, dispatcher, dispatcher),
    )

  @Test
  fun `the book is read sentence by sentence into the next chapter, and its place is kept`() =
    scope.runTest {
      start()
      repeat(3) { finishSentence() }

      assertEquals(
        expected = listOf(FIRST, SECOND, THIRD, NEXT_CHAPTER),
        actual = spoken,
      )
      assertEquals(expected = EbookPosition(1, 0), actual = stored().position)
      assertTrue(playback.state.value!!.playing)
      verify { playerController.showEbook() }
    }

  @Test
  fun `skipping goes on at the sentence there, also in another chapter`() = scope.runTest {
    start()

    skip(2.seconds)
    assertEquals(expected = SECOND, actual = spoken.last())
    skip(4.seconds)
    assertEquals(expected = NEXT_CHAPTER, actual = spoken.last())
    skip((-2).seconds)
    assertEquals(expected = SECOND, actual = spoken.last())
    skip((-1).minutes)
    assertEquals(expected = FIRST, actual = spoken.last())
  }

  @Test
  fun `a short skip forward still goes on to the next sentence`() = scope.runTest {
    start()

    skip(100.milliseconds)

    assertEquals(expected = SECOND, actual = spoken.last())
  }

  @Test
  fun `quick skips add up`() = scope.runTest {
    start()

    playback.skip(2.seconds)
    playback.skip(2.seconds)
    runCurrent()

    assertEquals(expected = THIRD, actual = spoken.last())
  }

  @Test
  fun `skipping while paused moves the place without a sound`() = scope.runTest {
    start()
    playback.pause()

    skip(2.seconds)

    assertEquals(expected = listOf(FIRST), actual = spoken)
    assertEquals(expected = EbookPosition(0, 28), actual = stored().position)
    assertEquals(expected = 28..55, actual = playback.passage.value?.range)
  }

  @Test
  fun `a new speed doesn't make the place newer for the sync`() = scope.runTest {
    start()
    playback.pause()
    runCurrent()
    val before = stored()
    val duration = playback.state.value!!.duration

    advanceTimeBy(1.minutes)
    val _ = speechRate.updateData { 1.5F }
    runCurrent()

    assertTrue(playback.state.value!!.duration < duration)
    assertEquals(expected = before, actual = stored())
  }

  @Test
  fun `pausing and playing starts the sentence over`() = scope.runTest {
    start()
    finishSentence()
    playback.pause()
    runCurrent()
    assertFalse(playback.state.value!!.playing)

    playback.play()
    runCurrent()

    assertEquals(expected = listOf(FIRST, SECOND, SECOND), actual = spoken)
  }

  @Test
  fun `reading goes on where the reader turned to while it was paused`() = scope.runTest {
    start()
    playback.pause()
    val _ = store.updateData { all ->
      all.map {
        if (it.uri == emma.uri) it.copy(position = EbookPosition(1, 30), positionModified = 5)
        else it
      }
    }

    playback.play()
    runCurrent()

    assertEquals(expected = "The next chapter ends here.", actual = spoken.last())
  }

  @Test
  fun `a short interruption only pauses until it ends`() = scope.runTest {
    start()

    listener.captured.onInterrupted(transient = true)
    listener.captured.onInterrupted(transient = true)
    assertFalse(playback.state.value!!.playing)
    listener.captured.onInterruptionEnd()

    assertTrue(playback.state.value!!.playing)
  }

  @Test
  fun `unplugged headphones or a pause by hand don't start again on their own`() = scope.runTest {
    start()
    listener.captured.onInterrupted(transient = false)
    listener.captured.onInterruptionEnd()
    assertFalse(playback.state.value!!.playing)

    playback.play()
    listener.captured.onInterrupted(transient = true)
    playback.pause()
    listener.captured.onInterruptionEnd()
    assertFalse(playback.state.value!!.playing)
  }

  @Test
  fun `the sleep timer pauses at the end of the chapter`() = scope.runTest {
    playback.setSleepTimer(ReadAloudTimer.EndOfChapter)
    start()
    repeat(3) { finishSentence() }

    assertFalse(playback.state.value!!.playing)
    assertEquals(expected = listOf(FIRST, SECOND, THIRD), actual = spoken)
    assertNull(playback.sleepTimer.value)

    playback.play()
    runCurrent()
    assertEquals(expected = NEXT_CHAPTER, actual = spoken.last())
  }

  @Test
  fun `skipping exactly to the chapter end keeps the chapter timer on for the next chapter`() =
    checkChapterTimerAfterSkipping {
      skip(4.seconds)
      skip((-4).seconds)
      skip(5_600.milliseconds)
    }

  @Test
  fun `a short skip in the last sentence of a chapter goes on to the next chapter, timer still on`() =
    checkChapterTimerAfterSkipping {
      skip(4.seconds)
      assertEquals(expected = THIRD, actual = spoken.last())
      skip(100.milliseconds)
    }

  @Test
  fun `skipping into the blank end of a chapter goes on to the next chapter, timer still on`() {
    coEvery { books.open(any()) } returns FakeBook("$FIRST\n\n\n\n", "$NEXT_CHAPTER $SECOND")
    checkChapterTimerAfterSkipping { skip(2.seconds) }
  }

  private fun checkChapterTimerAfterSkipping(skips: TestScope.() -> Unit) = scope.runTest {
    playback.setSleepTimer(ReadAloudTimer.EndOfChapter)
    start()

    skips()

    assertEquals(expected = NEXT_CHAPTER, actual = spoken.last())
    assertTrue(playback.state.value!!.playing)
    assertEquals(expected = ReadAloudTimer.EndOfChapter, actual = playback.sleepTimer.value)
  }

  @Test
  fun `skipping in the last sentence of the book stays there`() = scope.runTest {
    start()

    skip(1.minutes)
    skip(100.milliseconds)

    assertEquals(expected = "The next chapter ends here.", actual = spoken.last())
    assertTrue(playback.state.value!!.playing)
  }

  @Test
  fun `skipping past the end while paused finishes the book, and playing starts it over`() =
    scope.runTest {
      start()
      playback.pause()

      skip(1.minutes)

      assertEquals(expected = 1F, actual = stored().progress)
      assertEquals(expected = EbookPosition(1, 30), actual = stored().position)
      assertEquals(expected = stored().positionModified, actual = playback.savedAt(emma.uri))
      assertEquals(expected = listOf(FIRST), actual = spoken)

      playback.play()
      runCurrent()
      assertEquals(expected = listOf(FIRST, FIRST), actual = spoken)
    }

  @Test
  fun `a paused skip to the end counts as finished in the statistics, but not as reading time`() =
    scope.runTest {
      start()
      playback.pause()

      skip(1.minutes)

      verifyOrder {
        readingTime.paused()
        readingTime.opened(BookId(emma.uri), 0.5F)
        readingTime.moved(BookId(emma.uri), 1F)
        readingTime.paused()
      }
    }

  @Test
  fun `a short skip in the last sentence while paused finishes the book`() = scope.runTest {
    start()
    repeat(4) { finishSentence() }
    playback.pause()

    skip(100.milliseconds)

    assertEquals(expected = 1F, actual = stored().progress)
  }

  @Test
  fun `skipping into the blank end of the book while paused finishes it`() = scope.runTest {
    coEvery { books.open(any()) } returns FakeBook("$FIRST $SECOND\n\n\n\n")
    start()
    playback.pause()

    skip(4.seconds)

    assertEquals(expected = 1F, actual = stored().progress)
    assertEquals(expected = EbookPosition(0, 28), actual = stored().position)
  }

  @Test
  fun `skipping to the last sentence while paused doesn't finish the book`() = scope.runTest {
    start()
    repeat(3) { finishSentence() }
    playback.pause()

    skip(100.milliseconds)

    assertEquals(expected = EbookPosition(1, 30), actual = stored().position)
    assertEquals(expected = 0.5F, actual = stored().progress)
  }

  @Test
  fun `after the end, skipping forward keeps the book finished, and playing starts it over`() =
    scope.runTest {
      start()
      repeat(5) { finishSentence() }
      val finished = stored()

      skip(30.seconds)

      assertEquals(expected = finished, actual = stored())
      assertFalse(playback.state.value!!.playing)

      playback.play()
      runCurrent()
      assertEquals(expected = FIRST, actual = spoken.last())
    }

  @Test
  fun `after the end, skipping back goes on there`() = scope.runTest {
    start()
    repeat(5) { finishSentence() }

    skip((-1).seconds)

    assertEquals(expected = 0.5F, actual = stored().progress)
    playback.play()
    runCurrent()
    assertEquals(expected = "The next chapter ends here.", actual = spoken.last())
  }

  @Test
  fun `the sleep timer pauses after its minutes`() = scope.runTest {
    playback.setSleepTimer(ReadAloudTimer.Minutes(15))
    start()

    advanceTimeBy(14.minutes)
    assertTrue(playback.state.value!!.playing)
    advanceTimeBy(1.minutes + 1.seconds)

    assertFalse(playback.state.value!!.playing)
  }

  @Test
  fun `the sleep timer keeps its rest while the reading is paused`() = scope.runTest {
    playback.setSleepTimer(ReadAloudTimer.Minutes(15))
    start()
    advanceTimeBy(10.minutes)
    playback.pause()
    advanceTimeBy(30.minutes)

    playback.play()
    advanceTimeBy(4.minutes)
    assertTrue(playback.state.value!!.playing)
    advanceTimeBy(1.minutes + 2.seconds)

    assertFalse(playback.state.value!!.playing)
    assertNull(playback.sleepTimer.value)
  }

  @Test
  fun `the sleep timer only counts once the voice speaks`() = scope.runTest {
    val downloaded = CompletableDeferred<Boolean>()
    coEvery { voice.prepare() } coAnswers { downloaded.await() }
    playback.setSleepTimer(ReadAloudTimer.Minutes(5))
    start()
    advanceTimeBy(10.minutes)
    assertTrue(playback.state.value!!.playing)

    val _ = downloaded.complete(true)
    advanceTimeBy(4.minutes)
    assertTrue(playback.state.value!!.playing)
    advanceTimeBy(1.minutes + 2.seconds)

    assertFalse(playback.state.value!!.playing)
  }

  @Test
  fun `the sleep timer picked while reading starts then, and turned off it doesn't pause`() =
    scope.runTest {
      start()
      advanceTimeBy(10.minutes)
      playback.setSleepTimer(ReadAloudTimer.Minutes(5))
      advanceTimeBy(4.minutes)
      playback.setSleepTimer(null)
      advanceTimeBy(4.minutes)
      assertTrue(playback.state.value!!.playing)

      playback.setSleepTimer(ReadAloudTimer.Minutes(5))
      advanceTimeBy(5.minutes + 2.seconds)

      assertFalse(playback.state.value!!.playing)
    }

  @Test
  fun `the end of the book turns the chapter timer off and is news for the sync`() = scope.runTest {
    start()
    repeat(4) { finishSentence() }
    playback.setSleepTimer(ReadAloudTimer.EndOfChapter)
    val before = stored().positionModified

    finishSentence()

    assertNull(playback.sleepTimer.value)
    assertTrue(stored().positionModified > before)
    assertEquals(expected = stored().positionModified, actual = playback.savedAt(emma.uri))
  }

  @Test
  fun `a book marked as finished while it is read pauses, and playing starts it over`() =
    scope.runTest {
      playback.setSleepTimer(ReadAloudTimer.EndOfChapter)
      start()
      finishSentence()

      playback.pauseForMark(emma.uri, BookCategory.FINISHED)
      val _ = store.updateData { all ->
        all.map {
          if (it.uri == emma.uri) it.copy(progress = 1F, positionModified = 2_000_000) else it
        }
      }
      runCurrent()
      assertFalse(playback.state.value!!.playing)
      assertNull(playback.sleepTimer.value)
      assertEquals(expected = 1F, actual = stored().progress)

      playback.play()
      runCurrent()
      assertEquals(expected = listOf(FIRST, SECOND, FIRST), actual = spoken)
    }

  @Test
  fun `a sync finishes the paused book, the chapter timer turns off`() = scope.runTest {
    start()
    playback.pause()
    playback.setSleepTimer(ReadAloudTimer.EndOfChapter)

    sync(emma) { it.copy(progress = 1F) }
    assertNull(playback.sleepTimer.value)

    playback.setSleepTimer(ReadAloudTimer.EndOfChapter)
    sync(emma) { it }
    assertEquals(expected = ReadAloudTimer.EndOfChapter, actual = playback.sleepTimer.value)
  }

  @Test
  fun `a sync finishes the book before it is first read aloud, the chapter timer turns off`() =
    scope.runTest {
      playback.shown = emma.uri
      playback.setSleepTimer(ReadAloudTimer.EndOfChapter)
      runCurrent()

      sync(emma) { it.copy(progress = 1F) }

      assertNull(playback.sleepTimer.value)
    }

  @Test
  fun `a sync finishes another book or moves this one, the chapter timer stays on`() =
    scope.runTest {
      start()
      playback.pause()
      playback.setSleepTimer(ReadAloudTimer.EndOfChapter)

      sync(persuasion) { it.copy(progress = 1F) }
      sync(emma) { it.copy(position = EbookPosition(1, 0), progress = 0.6F) }

      assertEquals(expected = ReadAloudTimer.EndOfChapter, actual = playback.sleepTimer.value)
    }

  @Test
  fun `a sync finishes the paused book, the timer with minutes stays on`() = scope.runTest {
    start()
    playback.pause()
    playback.setSleepTimer(ReadAloudTimer.Minutes(15))

    sync(emma) { it.copy(progress = 1F) }

    assertEquals(expected = ReadAloudTimer.Minutes(15), actual = playback.sleepTimer.value)
  }

  @Test
  fun `a sync finishes the paused book, skipping forward keeps it finished`() = scope.runTest {
    start()
    playback.pause()
    sync(emma) { it.copy(progress = 1F) }
    val finished = stored()

    skip(2.seconds)
    assertEquals(expected = finished, actual = stored())

    playback.play()
    runCurrent()
    assertEquals(expected = listOf(FIRST, FIRST), actual = spoken)
  }

  @Test
  fun `a sync moves the paused book, skipping starts from the synced place`() = scope.runTest {
    start()
    playback.pause()
    sync(emma) { it.copy(position = EbookPosition(1, 0), progress = 0.6F) }

    skip(100.milliseconds)

    assertEquals(expected = EbookPosition(1, 30), actual = stored().position)
  }

  @Test
  fun `another book is marked, the reading goes on`() = scope.runTest {
    start()

    playback.pauseForMark(persuasion.uri, BookCategory.FINISHED)

    assertTrue(playback.state.value!!.playing)
  }

  @Test
  fun `the reader turned back after the end, playing goes on there`() = scope.runTest {
    start()
    repeat(5) { finishSentence() }
    val _ = store.updateData { all ->
      all.map {
        if (it.uri == emma.uri) {
          it.copy(position = EbookPosition(0, 56), progress = 0.4F, positionModified = 2_000_000)
        } else {
          it
        }
      }
    }

    playback.play()
    runCurrent()

    assertEquals(expected = THIRD, actual = spoken.last())
  }

  @Test
  fun `at the end the book is finished, and playing again starts it over`() = scope.runTest {
    start()
    repeat(5) { finishSentence() }

    assertFalse(playback.state.value!!.playing)
    assertEquals(expected = 1F, actual = stored().progress)

    playback.play()
    runCurrent()
    assertEquals(expected = FIRST, actual = spoken.last())
  }

  @Test
  fun `another book replaces the one read aloud and closes it`() = scope.runTest {
    start()

    assertTrue(playback.load(persuasion.uri))
    runCurrent()

    assertEquals(expected = persuasion.uri, actual = playback.state.value?.book)
    assertFalse(playback.state.value!!.playing)
    assertTrue(emmaText.closed)
  }

  @Test
  fun `a book without text is not opened, and the one read aloud goes on`() = scope.runTest {
    start()

    assertFalse(playback.load("content://books/pictures.epub".toUri()))

    assertEquals(expected = emma.uri, actual = playback.state.value?.book)
    assertTrue(playback.state.value!!.playing)
  }

  @Test
  fun `without a voice the reading pauses and tells why`() = scope.runTest {
    coEvery { voice.prepare() } returns false
    val messages = mutableListOf<ReaderMessage>()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      playback.messages.collect { messages += it }
    }

    start()

    assertEquals(expected = listOf(ReaderMessage.ReadAloudUnavailable), actual = messages)
    assertEquals(expected = emptyList(), actual = spoken)
    assertFalse(playback.state.value!!.playing)
  }

  @Test
  fun `reading starts once the voice is ready`() = scope.runTest {
    val downloaded = CompletableDeferred<Boolean>()
    coEvery { voice.prepare() } coAnswers { downloaded.await() }
    start()
    assertEquals(expected = emptyList(), actual = spoken)
    assertTrue(playback.state.value!!.playing)

    val _ = downloaded.complete(true)
    runCurrent()

    assertEquals(expected = listOf(FIRST), actual = spoken)
  }

  @Test
  fun `stopping closes the book and frees the voice`() = scope.runTest {
    start()

    playback.stop()
    runCurrent()

    assertNull(playback.state.value)
    assertNull(playback.passage.value)
    assertTrue(emmaText.closed)
    verify { voice.release() }
  }

  private suspend fun TestScope.sync(
    book: Ebook,
    change: (Ebook) -> Ebook,
  ) {
    val _ = store.updateData { all ->
      all.map {
        if (it.uri == book.uri) {
          change(it).copy(positionModified = maxOf(it.positionModified, 2_000_000) + 1)
        } else {
          it
        }
      }
    }
    runCurrent()
  }

  private fun TestScope.start() {
    playback.start(emma.uri)
    runCurrent()
  }

  private fun TestScope.skip(by: Duration) {
    playback.skip(by)
    runCurrent()
  }

  private fun TestScope.finishSentence() {
    val _ = speaking.complete(Unit)
    runCurrent()
  }

  private suspend fun stored(): Ebook = store.data.first().single { it.uri == emma.uri }

  private fun ebook(name: String) =
    Ebook(uri = "content://books/$name.epub".toUri(), name = name, format = EbookFormat.Epub)

  private class FakeBook(private vararg val chapters: String) : ReadAloudBook {

    var closed = false

    override val sectionCount: Int = chapters.size

    override suspend fun section(index: Int) =
      ReadAloudSection(index, title = "Chapter $index", text = chapters[index])

    override suspend fun place(
      ebook: Ebook,
      from: Locator?,
    ): EbookPosition = ebook.position

    override fun save(
      ebook: Ebook,
      section: ReadAloudSection,
      range: IntRange,
    ): Ebook = ebook.copy(position = EbookPosition(section.index, range.first), progress = 0.5F)

    override suspend fun close() {
      closed = true
    }
  }

  private companion object {
    const val FIRST = "The first sentence is here."
    const val SECOND = "The second sentence is here."
    const val THIRD = "The third sentence is here."
    const val NEXT_CHAPTER = "The next chapter begins here."
  }
}
