package voice.core.freebooks.ebooks

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import voice.core.initializer.AppInitializer
import voice.core.scanner.MediaScanTrigger

@ContributesIntoSet(AppScope::class)
@Inject
class FreeEbookInitializer(
  private val library: FreeEbookLibrary,
  private val mediaScanTrigger: MediaScanTrigger,
) : AppInitializer {

  override fun onAppStart(application: Application) {
    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
      // order: the scan reads the covers from the files that came back
      if (library.downloadMissing()) mediaScanTrigger.scan(restartIfScanning = true)
    }
  }
}
