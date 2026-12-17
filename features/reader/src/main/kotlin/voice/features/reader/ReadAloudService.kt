package voice.features.reader

import android.app.PendingIntent
import android.content.Intent
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import voice.core.common.rootGraphAs
import voice.core.common.rootGraphIsReady

class ReadAloudService : MediaSessionService() {

  private var session: MediaSession? = null
  private val scope: CoroutineScope = MainScope()

  override fun onCreate() {
    super.onCreate()
    if (!rootGraphIsReady) {
      stopSelf()
      return
    }
    val readAloud = rootGraphAs<ReaderGraph>().readAloudSession
    val player = ReadAloudPlayer(readAloud)
    scope.launch {
      readAloud.now.collect { player.refresh() }
    }
    val launch =
      packageManager.getLaunchIntentForPackage(packageName)?.let { intent ->
        PendingIntent.getActivity(
          this,
          0,
          intent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED,
          ),
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
      }
    session =
      MediaSession.Builder(this, player)
        .setId("readAloud")
        .apply { if (launch != null) setSessionActivity(launch) }
        .build()
  }

  override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

  override fun onTaskRemoved(rootIntent: Intent?) {
    session?.player?.stop()
    stopSelf()
  }

  override fun onDestroy() {
    scope.cancel()
    session?.run {
      player.release()
      release()
    }
    session = null
    super.onDestroy()
  }
}

private class ReadAloudPlayer(private val readAloud: ReadAloudSession) :
  SimpleBasePlayer(Looper.getMainLooper()) {

  fun refresh() {
    invalidateState()
  }

  override fun getState(): State {
    val now = readAloud.now.value
    val commands =
      Player.Commands.Builder()
        .addAll(
          Player.COMMAND_PLAY_PAUSE,
          Player.COMMAND_STOP,
          Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
          Player.COMMAND_GET_METADATA,
          Player.COMMAND_GET_TIMELINE,
        )
        .build()
    val builder = State.Builder().setAvailableCommands(commands)
    if (now == null) {
      return builder.setPlaybackState(Player.STATE_IDLE).build()
    }
    val metadata = now.metadata()
    val item =
      MediaItemData.Builder(now.book)
        .setMediaItem(
          MediaItem.Builder().setMediaId(now.book.toString()).setMediaMetadata(metadata).build(),
        )
        .build()
    return builder
      .setPlaylist(listOf(item))
      .setPlaybackState(Player.STATE_READY)
      .setPlayWhenReady(now.playing, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
      .build()
  }

  override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
    readAloud.send(if (playWhenReady) ReadAloudCommand.Play else ReadAloudCommand.Pause)
    return Futures.immediateVoidFuture()
  }

  override fun handleStop(): ListenableFuture<*> {
    readAloud.send(ReadAloudCommand.Stop)
    return Futures.immediateVoidFuture()
  }

  override fun handleRelease(): ListenableFuture<*> = Futures.immediateVoidFuture()
}

/** Like an audiobook in the notification: the book, the chapter, then the author. */
internal fun ReadAloudNow.metadata(): MediaMetadata =
  MediaMetadata.Builder()
    .setTitle(title)
    .setDisplayTitle(chapter)
    .setSubtitle(author.takeIf { chapter != null })
    .setArtist(chapter ?: author)
    .setAlbumTitle(author.orEmpty().takeIf { chapter != null })
    .setArtworkUri(cover)
    .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK)
    .build()
