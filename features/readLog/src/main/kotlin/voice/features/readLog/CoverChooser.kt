package voice.features.readLog

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import java.io.File
import java.io.IOException
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import voice.core.common.DispatcherProvider

internal sealed interface CoverChoices {
  data object Loading : CoverChoices

  data object Error : CoverChoices

  data class Found(val covers: List<String>) : CoverChoices
}

// mirror: [CoverSaver]
internal const val READ_LOG_COVERS = "readLogCovers"

/** Keeps a copy of a picked photo, as the access to the picked file ends with the app. */
@Inject
internal class ReadLogCovers(
  private val context: Context,
  private val dispatcherProvider: DispatcherProvider,
) {

  suspend fun copy(uri: Uri): String? =
    withContext(dispatcherProvider.io) {
      val folder = File(context.filesDir, READ_LOG_COVERS).apply { mkdirs() }
      val file = File(folder, "${Uuid.random()}.jpg")
      try {
        val input = context.contentResolver.openInputStream(uri) ?: return@withContext null
        input.use { file.outputStream().use(it::copyTo) }
        file.toURI().toString()
      } catch (_: IOException) {
        file.delete()
        null
      } catch (_: SecurityException) {
        file.delete()
        null
      }
    }
}

internal class CoverChooser(
  private val openLibrary: OpenLibrary,
  private val covers: ReadLogCovers,
  private val scope: CoroutineScope,
) {

  private var job: Job? = null

  /** Null while the choice is closed. */
  var choices by mutableStateOf<CoverChoices?>(null)
    private set

  fun open(book: LogBook) {
    job?.cancel()
    choices = CoverChoices.Loading
    job = scope.launch {
      val query = listOfNotNull(book.title, book.author).joinToString(" ").trim()
      val results = if (query.isEmpty()) emptyList() else openLibrary.search(query)
      choices =
        results?.let { books ->
          CoverChoices.Found(books.mapNotNull { it.cover }.distinct().take(MAX_COVERS))
        } ?: CoverChoices.Error
    }
  }

  fun close() {
    job?.cancel()
    choices = null
  }

  fun onPhotoPicked(
    uri: Uri,
    onCover: (String) -> Unit,
  ) {
    close()
    scope.launch { covers.copy(uri)?.let(onCover) }
  }
}

private const val MAX_COVERS = 12
