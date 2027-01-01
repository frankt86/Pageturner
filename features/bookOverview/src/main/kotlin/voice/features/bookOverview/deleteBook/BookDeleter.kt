package voice.features.bookOverview.deleteBook

import android.app.Application
import android.widget.Toast
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import voice.core.common.DispatcherProvider
import voice.core.data.BookId
import voice.core.data.Ebook
import voice.core.data.isFreeBook
import voice.core.data.isStreamed
import voice.core.data.rssFeedId
import voice.core.data.store.CurrentBookStore
import voice.core.data.store.EbooksStore
import voice.core.ebook.bookTextFile
import voice.core.ebook.bookTextFolder
import voice.core.ebook.mobi.deleteKindleEpub
import voice.core.freebooks.FreeBookLibrary
import voice.core.freebooks.ebooks.FreeEbookLibrary
import voice.core.freebooks.ebooks.isFreeEbook
import voice.core.logging.api.Logger
import voice.core.playback.EbookPlayback
import voice.core.playback.PlayerController
import voice.core.scanner.MediaScanTrigger
import voice.core.strings.R as StringsR
import voice.features.bookOverview.hideBook.BookHider
import voice.features.bookOverview.overview.bookId
import voice.navigation.Destination
import voice.navigation.Navigator

@Inject
class BookDeleter(
  private val application: Application,
  private val documentDeleter: DocumentDeleter,
  private val ebooksStore: EbooksStore,
  private val mediaScanTrigger: MediaScanTrigger,
  private val navigator: Navigator,
  private val playerController: PlayerController,
  private val ebookPlayback: EbookPlayback,
  private val currentBookStore: CurrentBookStore,
  private val dispatcherProvider: DispatcherProvider,
  private val freeBookLibrary: FreeBookLibrary,
  private val freeEbookLibrary: FreeEbookLibrary,
  private val bookHider: BookHider,
) {

  /** Deletes the files of the books, and tells the listener about the ones that stay. */
  internal suspend fun delete(ids: Collection<BookId>) {
    // product: a free book has no file of the listener, it only leaves the library
    ids.filter { it.isFreeBook }.forEach { freeBookLibrary.remove(it) }
    // product: a book from a feed has no file either. It stays known to its feed, so the feed can
    // show
    // it again, and the library offers the undo.
    bookHider.hide(ids.filter { it.rssFeedId != null })
    val ebooks = ebooksStore.data.first().associateBy { it.bookId }
    // product: a free ebook only leaves the library too, and its undo is in the book menu
    val freeEbooks = ids.mapNotNull { ebooks[it]?.takeIf { ebook -> ebook.isFreeEbook } }
    freeEbooks.forEach { ebook ->
      stopReadingAloud(ebook)
      navigator.remove(Destination.Reader(ebook.uri))
      val _ = freeEbookLibrary.remove(ebook.uri)
    }
    val local = ids.filterNot { it.isStreamed || ebooks[it]?.isFreeEbook == true }
    if (local.isEmpty()) return
    var failed = 0
    local.forEach { id ->
      val ebook = ebooks[id]
      val uri = ebook?.uri ?: id.toUri()
      // a provider can take seconds to delete a folder
      val deleted = withContext(dispatcherProvider.io) { documentDeleter.delete(uri) }
      if (!deleted) {
        failed++
        return@forEach
      }
      if (ebook == null) {
        // the player of a deleted book would be left without a book
        navigator.remove(Destination.Playback(id))
        // first, so that the player cannot load the book again before it unloads it
        currentBookStore.clearIf { it == id }
        playerController.unload(id)
      } else {
        stopReadingAloud(ebook)
        withContext(dispatcherProvider.io) {
          deleteKindleEpub(application, uri)
          bookTextFile(bookTextFolder(application), uri.toString()).delete()
        }
        // a book that's only missing keeps its place in the store, a deleted one leaves it
        ebooksStore.updateData { all -> all.filterNot { it.uri == uri } }
        navigator.remove(Destination.Reader(uri))
      }
    }
    mediaScanTrigger.scan(restartIfScanning = true)
    if (failed > 0) {
      Logger.w("Could not delete $failed of ${local.size} books")
      withContext(dispatcherProvider.main) {
        Toast.makeText(
            application,
            application.resources.getQuantityString(
              StringsR.plurals.book_delete_failed,
              failed,
              failed,
            ),
            Toast.LENGTH_LONG,
          )
          .show()
      }
    }
  }

  private suspend fun stopReadingAloud(ebook: Ebook) =
    withContext(dispatcherProvider.main) {
      if (ebookPlayback.state.value?.book == ebook.uri) ebookPlayback.stop()
    }
}
