package voice.core.freebooks.download

import kotlinx.coroutines.flow.Flow
import voice.core.data.Book
import voice.core.data.BookId
import voice.core.data.ChapterId

interface FreeBookDownloads {

  val states: Flow<Map<BookId, BookDownloadState>>

  suspend fun download(bookId: BookId)

  suspend fun remove(bookId: BookId)

  suspend fun isDownloaded(chapterId: ChapterId): Boolean

  suspend fun shouldAskForNotifications(): Boolean

  suspend fun onAskedForNotifications()
}

sealed interface BookDownloadState {
  data object NotDownloaded : BookDownloadState

  data class Downloading(
    val progress: Float,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val waitingFor: WaitingFor?,
  ) : BookDownloadState

  data class Downloaded(val bytes: Long) : BookDownloadState

  data object Failed : BookDownloadState
}

enum class WaitingFor {
  Connection,
}

data class BookDownload(
  val book: Book,
  val state: BookDownloadState,
)
