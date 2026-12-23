package voice.core.scanner

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.File
import kotlin.time.measureTimedValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import voice.core.common.DispatcherProvider
import voice.core.data.folders.AudiobookFolders
import voice.core.data.folders.FolderType
import voice.core.data.repo.BookRepository
import voice.core.documentfile.CachedDocumentFile
import voice.core.documentfile.CachedDocumentFileFactory
import voice.core.documentfile.FileBasedDocumentFile
import voice.core.logging.api.Logger
import voice.core.playback.awaitPause
import voice.core.playback.playstate.PlayStateManager

@SingleIn(AppScope::class)
@Inject
public class MediaScanTrigger
internal constructor(
  private val audiobookFolders: AudiobookFolders,
  private val scanner: MediaScanner,
  private val ebookScanner: EbookScanner,
  private val playState: PlayStateManager,
  private val folderGuessTracker: FolderGuessTracker,
  private val coverScanner: CoverScanner,
  private val bookRepo: BookRepository,
  private val documentFileFactory: CachedDocumentFileFactory,
  private val context: Context,
  dispatcherProvider: DispatcherProvider,
) {

  public val scannerActive: Flow<Boolean>
    field = MutableStateFlow(false)

  private val scope = CoroutineScope(dispatcherProvider.io)
  private var scanningJob: Job? = null

  public fun scan(restartIfScanning: Boolean = false) {
    Logger.i("scanForFiles with restartIfScanning=$restartIfScanning")
    // guard: looking for covers can take long, so a request then starts over instead of missing new
    // books
    if (scannerActive.value && !restartIfScanning) {
      return
    }
    scannerActive.value = true
    val oldJob = scanningJob
    scanningJob = scope.launch {
      oldJob?.cancelAndJoin()

      val pickedFolders: Map<FolderType, List<CachedDocumentFile>> =
        audiobookFolders.all().first().mapValues { (_, documentFilesWithUri) ->
          documentFilesWithUri.map {
            documentFileFactory.create(it.documentFile.uri)
          }
        }
      val (deferred, duration) =
        measureTimedValue {
          val downloaded = downloadedAudiobooks(context)
          val folders =
            pickedFolders +
              (FolderType.SingleFolder to
                pickedFolders[FolderType.SingleFolder].orEmpty() + downloaded)
          val deferred = scanner.scan(folders)
          ebookScanner.scan(folders.values.flatten())
          deferred
        }
      Logger.i("scan took $duration")
      scannerActive.value = false
      if (deferred.isNotEmpty()) {
        launch {
          playState.awaitPause(deferred)
          scan()
        }
      }
      folderGuessTracker.track(pickedFolders)

      val books = bookRepo.all()
      coverScanner.scan(books)
    }
  }
}

/**
 * The folder in the app's own storage that audiobooks downloaded from a catalog went to, one folder
 * per book, before they went to a folder of the library. The scan treats each of them like a folder
 * picked as a single book.
 */
public fun downloadedAudiobooksFolder(context: Context): File = File(context.filesDir, "audiobooks")

// a download that's still running lives in a folder starting with a dot
private fun downloadedAudiobooks(context: Context): List<CachedDocumentFile> {
  return downloadedAudiobooksFolder(context)
    .listFiles()
    .orEmpty()
    .filter { it.isDirectory && !it.name.startsWith(".") }
    .map { FileBasedDocumentFile(it) }
}
