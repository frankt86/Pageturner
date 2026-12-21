package voice.features.reader

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import dev.zacsweers.metro.Inject
import java.io.IOException
import kotlinx.coroutines.CancellationException
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.services.positions
import voice.core.data.Ebook
import voice.core.data.EditionPlace
import voice.core.data.store.EbooksStore
import voice.core.ebook.bookTextFile
import voice.core.ebook.bookTextFolder
import voice.core.ebook.parseEpub
import voice.core.logging.api.Logger

/** Opens EPUB and Kindle books, for the pages and for reading them aloud. */
@Inject
class ReadiumBooks(
  private val application: Application,
  private val store: EbooksStore,
) {

  /** [epubUri] is the EPUB to read, for a Kindle or a damaged book the one made from it. */
  internal class Opened(
    val book: ReadiumBook,
    val epubUri: Uri,
  )

  internal suspend fun open(
    ebook: Ebook,
    start: EditionPlace? = null,
  ): Opened {
    var epubUri = if (ebook.format.isKindle) kindleEpubUri(application, ebook.uri) else ebook.uri
    val publication =
      openPublication(application, epubUri)
        ?: run {
          epubUri = plainEpubUri(application, epubUri)
          openPublication(application, epubUri)
        }
        ?: throw IOException("Readium can't open the book")
    val positions = publication.positions()
    val converted =
      if (ebook.hasOldPlaces) convertOldPlaces(ebook, epubUri, positions) else ebook
    return Opened(readiumBook(publication, positions, converted, start), epubUri)
  }

  private suspend fun convertOldPlaces(
    ebook: Ebook,
    epubUri: Uri,
    positions: List<Locator>,
  ): Ebook {
    val text =
      try {
        text(ebook.uri, epubUri)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Logger.w(e, "Could not read the text of an EPUB to convert its places")
        return ebook
      }
    Logger.d("Converting ${ebook.bookmarks.size} bookmarks, ${ebook.highlights.size} highlights")
    store.updateData { ebooks ->
      ebooks.map { if (it.uri == ebook.uri) it.withoutOldPlaces(text, positions) else it }
    }
    return ebook.withoutOldPlaces(text, positions)
  }

  /** The text of the EPUB, from the cache when the file is the same as when it was read last. */
  internal fun text(
    uri: Uri,
    epubUri: Uri,
  ): BookText {
    val started = SystemClock.elapsedRealtime()
    val folder = bookTextFolder(application)
    val file = bookTextFile(folder, uri.toString())
    val key = bookTextKey(application, uri)
    key
      ?.let { readBookText(file, it) }
      ?.let { cached ->
        Logger.d(
          "Read the text of ${cached.chapters.size} chapters from the cache in ${SystemClock.elapsedRealtime() - started} ms",
        )
        return cached
      }
    // keyed by the book's own file, which also decides when a Kindle book is converted again
    val epub = application.contentResolver.openInputStream(epubUri)!!.use { parseEpub(it) }
    val text =
      BookText(
        title = epub.title,
        chapters = epub.chapters.map { it.text },
        chapterTitles = epub.chapters.map { it.title },
        paths = epub.chapters.map { it.path },
      )
    Logger.d(
      "Read the text of ${text.chapters.size} chapters from the book in ${SystemClock.elapsedRealtime() - started} ms",
    )
    if (key != null) {
      try {
        writeBookText(file, key, text)
        pruneBookTexts(folder)
      } catch (e: IOException) {
        Logger.w(e, "Could not keep the text of a book")
      }
    }
    return text
  }
}
