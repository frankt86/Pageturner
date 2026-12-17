package voice.features.reader

import android.app.Application
import android.content.ComponentName
import android.net.Uri
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class ReadAloudNow(
  val book: Uri,
  val title: String,
  val author: String?,
  val cover: Uri?,
  val playing: Boolean,
  val chapter: String? = null,
)

internal enum class ReadAloudCommand {
  Play,
  Pause,
  Stop,
}

@SingleIn(AppScope::class)
@Inject
class ReadAloudSession(private val application: Application) {

  private val _now = MutableStateFlow<ReadAloudNow?>(null)
  internal val now: StateFlow<ReadAloudNow?> = _now.asStateFlow()

  private val _commands = MutableSharedFlow<ReadAloudCommand>(extraBufferCapacity = 8)
  internal val commands: SharedFlow<ReadAloudCommand> = _commands.asSharedFlow()

  // a connected controller keeps the service running while the reader shows the book
  private var controller: ListenableFuture<MediaController>? = null

  internal fun update(now: ReadAloudNow) {
    _now.value = now
    if (controller == null) {
      val token =
        SessionToken(application, ComponentName(application, ReadAloudService::class.java))
      controller = MediaController.Builder(application, token).buildAsync()
    }
  }

  internal fun chapter(
    book: Uri,
    chapter: String?,
  ) {
    val current = _now.value ?: return
    if (current.book == book && current.chapter != chapter) {
      _now.value = current.copy(chapter = chapter)
    }
  }

  internal fun paused(book: Uri) {
    val current = _now.value ?: return
    if (current.book == book) _now.value = current.copy(playing = false)
  }

  internal fun clear(book: Uri) {
    if (_now.value?.book != book) return
    _now.value = null
    controller?.let { MediaController.releaseFuture(it) }
    controller = null
  }

  internal fun send(command: ReadAloudCommand) {
    val _ = _commands.tryEmit(command)
  }
}
