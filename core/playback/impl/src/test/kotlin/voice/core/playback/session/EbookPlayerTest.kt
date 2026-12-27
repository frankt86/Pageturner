package voice.core.playback.session

import android.os.Looper
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import voice.core.playback.EbookPlayback
import voice.core.playback.EbookPlaybackState
import voice.core.playback.SeekTimeStore
import voice.core.store.Store

@RunWith(AndroidJUnit4::class)
class EbookPlayerTest {

  private val book = "content://books/emma.epub".toUri()
  private val readAloud = MutableStateFlow<EbookPlaybackState?>(null)
  private val playback =
    mockk<EbookPlayback>(relaxUnitFun = true) { every { state } returns readAloud }
  private val item = MediaItem.Builder().setMediaId(MediaId.Ebook(book).encode()).build()
  private val seekTime =
    object : Store<Duration> by Store(30.seconds) {
      override val data: Flow<Duration> = flow { awaitCancellation() }
    }
  private val player =
    EbookPlayer(
      ebookPlayback = playback,
      mediaItemProvider = mockk { every { mediaItem(any<EbookPlaybackState>()) } returns item },
      seekTimeStore = SeekTimeStore(seekTime),
    )

  @Test
  fun `the player shows the place in the chapter`() {
    show(playing = false)

    assertEquals(expected = item, actual = player.currentMediaItem)
    assertEquals(expected = 60_000, actual = player.currentPosition)
    assertEquals(expected = 600_000, actual = player.duration)
    assertEquals(expected = Player.STATE_READY, actual = player.playbackState)
    assertFalse(player.playWhenReady)

    show(playing = true)
    assertTrue(player.isPlaying)
  }

  @Test
  fun `play, pause and stop reach the read aloud`() {
    show(playing = false)
    player.play()
    show(playing = true)
    player.pause()
    player.stop()

    verifyOrder {
      playback.play()
      playback.pause()
      playback.stop()
    }
  }

  @Test
  fun `a skip comes before a later jump, even while the setting still loads`() {
    show(playing = true)

    player.seekForward()
    player.seekTo(5_000)

    verifyOrder {
      playback.skip(30.seconds)
      playback.seekTo(5_000.milliseconds)
    }
  }

  @Test
  fun `skip and next buttons skip by the time of the settings`() {
    show(playing = true)
    player.seekForward()
    player.seekBack()
    player.seekToNext()
    player.seekToPrevious()
    shadowOf(Looper.getMainLooper()).idle()

    verifyOrder {
      playback.skip(30.seconds)
      playback.skip(-30.seconds)
      playback.skip(30.seconds)
      playback.skip(-30.seconds)
    }
  }

  @Test
  fun `the slider seeks in the chapter`() {
    show(playing = true)
    player.seekTo(120_000)

    verify { playback.seekTo(2.minutes) }
  }

  private fun show(playing: Boolean) {
    readAloud.value =
      EbookPlaybackState(
        book = book,
        title = "Emma",
        author = "Jane Austen",
        cover = null,
        section = 2,
        chapter = "Chapter 3",
        playing = playing,
        position = 1.minutes,
        duration = 10.minutes,
      )
    player.refresh()
    shadowOf(Looper.getMainLooper()).idle()
  }
}
