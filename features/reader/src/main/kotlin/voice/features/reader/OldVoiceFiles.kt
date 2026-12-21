package voice.features.reader

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import voice.core.common.DispatcherProvider
import voice.core.initializer.AppInitializer

/** Deletes the voice that earlier versions downloaded, which takes up hundreds of megabytes. */
@ContributesIntoSet(AppScope::class)
@Inject
class OldVoiceFiles(private val dispatcherProvider: DispatcherProvider) : AppInitializer {

  override fun onAppStart(application: Application) {
    CoroutineScope(dispatcherProvider.io).launch {
      File(application.filesDir, "voices").deleteRecursively()
      File(application.cacheDir, "kokoro-int8-multi-lang-v1_0.tar.bz2").delete()
    }
  }
}
