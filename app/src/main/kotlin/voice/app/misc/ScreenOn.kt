package voice.app.misc

import android.view.Window
import android.view.WindowManager
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import voice.core.playback.EbookPlayback

internal suspend fun Window.stayOnWhileReadingAloud(playback: EbookPlayback) {
  playback.state
    .map { it?.playing == true }
    .distinctUntilChanged()
    .collect { reading ->
      if (reading) {
        addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      } else {
        clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      }
    }
}
