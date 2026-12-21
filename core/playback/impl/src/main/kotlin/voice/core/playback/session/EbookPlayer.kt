package voice.core.playback.session

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import voice.core.playback.EbookPlayback
import voice.core.playback.EbookPlaybackState
import voice.core.playback.SeekTimeStore
import voice.core.playback.di.PlaybackScope

@SingleIn(PlaybackScope::class)
@Inject
class EbookPlayer(
  private val ebookPlayback: EbookPlayback,
  private val mediaItemProvider: MediaItemProvider,
  private val seekTimeStore: SeekTimeStore,
  private val scope: CoroutineScope,
) : SimpleBasePlayer(Looper.getMainLooper()) {

  internal fun refresh() {
    invalidateState()
  }

  override fun getState(): State {
    val builder = State.Builder().setAvailableCommands(commands)
    val ebook = ebookPlayback.state.value ?: return builder.build()
    return builder
      .setPlaylist(listOf(ebook.itemData()))
      .setPlaybackState(Player.STATE_READY)
      .setPlayWhenReady(ebook.playing, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
      .setContentPositionMs(ebook.position.inWholeMilliseconds)
      .build()
  }

  private fun EbookPlaybackState.itemData(): MediaItemData =
    MediaItemData.Builder(book to section)
      .setMediaItem(mediaItemProvider.mediaItem(this))
      .setDurationUs(duration.inWholeMicroseconds)
      .setIsSeekable(true)
      .build()

  // order: [LibrarySessionCallback] opened the book before Media3 passes its item on
  override fun handleSetMediaItems(
    mediaItems: List<MediaItem>,
    startIndex: Int,
    startPositionMs: Long,
  ): ListenableFuture<*> = Futures.immediateVoidFuture()

  override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture()

  override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
    if (playWhenReady) ebookPlayback.play() else ebookPlayback.pause()
    return Futures.immediateVoidFuture()
  }

  override fun handleSeek(
    mediaItemIndex: Int,
    positionMs: Long,
    seekCommand: Int,
  ): ListenableFuture<*> {
    when (seekCommand) {
      // mirror: next and previous skip, like in [voice.core.playback.player.VoicePlayer]
      Player.COMMAND_SEEK_BACK,
      Player.COMMAND_SEEK_TO_PREVIOUS,
      Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> skip { -it }
      Player.COMMAND_SEEK_FORWARD,
      Player.COMMAND_SEEK_TO_NEXT,
      Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> skip { it }
      Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM -> ebookPlayback.seekTo(positionMs.milliseconds)
      else -> Unit
    }
    return Futures.immediateVoidFuture()
  }

  private fun skip(by: (Duration) -> Duration) {
    scope.launch { ebookPlayback.skip(by(seekTimeStore.data.first())) }
  }

  override fun handleStop(): ListenableFuture<*> {
    ebookPlayback.stop()
    return Futures.immediateVoidFuture()
  }

  override fun handleRelease(): ListenableFuture<*> = Futures.immediateVoidFuture()

  private companion object {
    val commands: Player.Commands =
      Player.Commands.Builder()
        .addAll(
          Player.COMMAND_PLAY_PAUSE,
          Player.COMMAND_PREPARE,
          Player.COMMAND_STOP,
          Player.COMMAND_SEEK_BACK,
          Player.COMMAND_SEEK_FORWARD,
          Player.COMMAND_SEEK_TO_PREVIOUS,
          Player.COMMAND_SEEK_TO_NEXT,
          Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
          Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
          Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
          // order: these let a controller load another book, which switches the player
          Player.COMMAND_SET_MEDIA_ITEM,
          Player.COMMAND_CHANGE_MEDIA_ITEMS,
          Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
          Player.COMMAND_GET_METADATA,
          Player.COMMAND_GET_TIMELINE,
          Player.COMMAND_RELEASE,
        )
        .build()
  }
}
