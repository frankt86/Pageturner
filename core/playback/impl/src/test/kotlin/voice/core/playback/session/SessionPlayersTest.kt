package voice.core.playback.session

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.mockk.verifyOrder
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import voice.core.playback.EbookPlayback
import voice.core.playback.EbookPlaybackState
import voice.core.playback.notification.MainActivityIntentProvider
import voice.core.playback.player.VoicePlayer

@RunWith(AndroidJUnit4::class)
class SessionPlayersTest {

  private val context = ApplicationProvider.getApplicationContext<Context>()
  private val scope = TestScope()
  private val emma = "content://books/emma.epub".toUri()
  private val readAloud = MutableStateFlow<EbookPlaybackState?>(null)
  private val playback =
    mockk<EbookPlayback> {
      every { state } returns readAloud
      every { stop() } answers { readAloud.value = null }
    }
  private val audiobookListener = slot<Player.Listener>()
  private val voicePlayer =
    mockk<VoicePlayer>(relaxed = true) {
      every { addListener(capture(audiobookListener)) } just Runs
    }
  private val ebookPlayer = mockk<EbookPlayer>(relaxed = true)
  private val intent = Intent(context, Activity::class.java)
  private val audiobookActivity =
    PendingIntent.getActivity(context, 1, intent, PendingIntent.FLAG_IMMUTABLE)
  private var shown: Player = voicePlayer
  private val session =
    mockk<MediaSession>(relaxUnitFun = true) {
      every { player } answers { shown }
      every { player = any() } answers { shown = firstArg() }
    }
  private val players =
    SessionPlayers(
      voicePlayer = voicePlayer,
      ebookPlayer = ebookPlayer,
      ebookPlayback = playback,
      mainActivityIntentProvider =
        mockk<MainActivityIntentProvider> {
          every { ebookIntent(emma.toString()) } returns intent
          every { toCurrentBook() } returns audiobookActivity
        },
      context = context,
      scope = scope.backgroundScope,
    )

  @Test
  fun `reading aloud takes the session over and gives it back`() = scope.runTest {
    players.attach(session)
    runCurrent()
    assertSame<Player>(voicePlayer, shown)

    readAloud.value = readAloud()
    runCurrent()
    assertSame<Player>(ebookPlayer, shown)
    assertTrue(players.readsAloud)
    verify { voicePlayer.pause() }

    players.useAudiobooks()
    assertSame<Player>(voicePlayer, shown)
    assertFalse(players.readsAloud)
    verify { session.setSessionActivity(audiobookActivity) }
  }

  @Test
  fun `an audiobook started in the app ends reading aloud`() = scope.runTest {
    players.attach(session)
    readAloud.value = readAloud()
    runCurrent()

    audiobookListener.captured.onPlayWhenReadyChanged(false, REASON)
    assertSame<Player>(ebookPlayer, shown)

    audiobookListener.captured.onPlayWhenReadyChanged(true, REASON)
    assertSame<Player>(voicePlayer, shown)
    verify(exactly = 1) { playback.stop() }
  }

  @Test
  fun `loading an ebook switches the player before the items are set`() = scope.runTest {
    players.attach(session)
    coEvery { playback.load(emma) } answers
      {
        readAloud.value = readAloud()
        true
      }

    assertTrue(players.load(MediaId.Ebook(emma)))

    assertSame<Player>(ebookPlayer, shown)
    verifyOrder {
      ebookPlayer.refresh()
      session.player = ebookPlayer
    }
  }

  @Test
  fun `an ebook that can't be read leaves the audiobook player in place`() = scope.runTest {
    players.attach(session)
    coEvery { playback.load(emma) } returns false

    assertFalse(players.load(MediaId.Ebook(emma)))

    assertSame<Player>(voicePlayer, shown)
  }

  private fun readAloud() =
    EbookPlaybackState(
      book = emma,
      title = "Emma",
      author = null,
      cover = null,
      section = 0,
      chapter = null,
      playing = true,
      position = Duration.ZERO,
      duration = Duration.ZERO,
    )
}

private const val REASON = Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST
