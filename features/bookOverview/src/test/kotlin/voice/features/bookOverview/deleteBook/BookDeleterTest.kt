package voice.features.bookOverview.deleteBook

import android.app.Application
import android.net.Uri
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowToast
import voice.core.common.DispatcherProvider
import voice.core.data.BookId
import voice.core.data.Ebook
import voice.core.data.EbookFormat
import voice.core.data.OpdsSource
import voice.core.data.audioSeriesId
import voice.core.data.freeBookId
import voice.core.data.store.CurrentBookStore
import voice.core.data.store.EbooksStore
import voice.core.ebook.bookTextFile
import voice.core.ebook.bookTextFolder
import voice.core.freebooks.FreeBookLibrary
import voice.core.freebooks.ebooks.FREE_EBOOKS_CATALOG
import voice.core.freebooks.ebooks.FreeEbookLibrary
import voice.core.playback.EbookPlayback
import voice.core.playback.EbookPlaybackState
import voice.core.scanner.MediaScanTrigger
import voice.core.store.Store
import voice.features.bookOverview.hideBook.BookHider
import voice.features.bookOverview.overview.bookId
import voice.navigation.Destination
import voice.navigation.Navigator

@RunWith(AndroidJUnit4::class)
class BookDeleterTest {

  private val scope = TestScope()
  private val application = ApplicationProvider.getApplicationContext<Application>()
  private val audiobook = BookId("content://books/tree/root/document/root%2FPersuasion")
  private val epub =
    Ebook(
      uri = "content://books/tree/root/document/root%2FEmma.epub".toUri(),
      name = "Emma",
      format = EbookFormat.Epub,
    )
  private val kindle =
    Ebook(
      uri = "content://books/tree/root/document/root%2FSanditon.azw3".toUri(),
      name = "Sanditon",
      format = EbookFormat.Azw3,
    )
  private val locked = "content://books/tree/locked/document/locked%2FLady%20Susan.epub".toUri()
  private val lockedEbook = Ebook(uri = locked, name = "Lady Susan", format = EbookFormat.Epub)
  private val ebooksStore = EbooksStore(Store(listOf(epub, kindle, lockedEbook)))
  private val files =
    FakeDocumentDeleter(
      files = listOf(audiobook.toUri(), epub.uri, kindle.uri, locked),
      writable = { it != locked },
    )
  private val navigator = mockk<Navigator>(relaxUnitFun = true)
  private val mediaScanTrigger = mockk<MediaScanTrigger>(relaxUnitFun = true)
  private val freeBookLibrary = mockk<FreeBookLibrary>(relaxUnitFun = true)
  private val freeEbookLibrary = mockk<FreeEbookLibrary>(relaxed = true)
  private val bookHider = mockk<BookHider>(relaxUnitFun = true)
  private val readAloud = MutableStateFlow<EbookPlaybackState?>(null)
  private val ebookPlayback =
    mockk<EbookPlayback>(relaxUnitFun = true) { every { state } returns readAloud }
  private val deleter =
    BookDeleter(
      application = application,
      documentDeleter = files,
      ebooksStore = ebooksStore,
      mediaScanTrigger = mediaScanTrigger,
      navigator = navigator,
      playerController = mockk(relaxUnitFun = true),
      ebookPlayback = ebookPlayback,
      currentBookStore = CurrentBookStore(Store(null)) { true },
      dispatcherProvider =
        DispatcherProvider(scope.coroutineContext, scope.coroutineContext, scope.coroutineContext),
      freeBookLibrary = freeBookLibrary,
      freeEbookLibrary = freeEbookLibrary,
      bookHider = bookHider,
    )

  private suspend fun storedUris() = ebooksStore.data.first().map { it.uri }

  @Test
  fun `an audiobook leaves the phone, its player closes and the library scans again`() =
    scope.runTest {
      deleter.delete(listOf(audiobook))

      assertFalse(audiobook.toUri() in files.files)
      verify { navigator.remove(Destination.Playback(audiobook)) }
      verify { mediaScanTrigger.scan(restartIfScanning = true) }
      assertNull(ShadowToast.getTextOfLatestToast())
    }

  @Test
  fun `a free book only leaves the library, as it has no file of the listener`() = scope.runTest {
    val freeBook = freeBookId("emma_librivox")

    deleter.delete(listOf(freeBook))

    coVerify { freeBookLibrary.remove(freeBook) }
    assertEquals(4, files.files.size)
    verify(exactly = 0) { mediaScanTrigger.scan(any()) }
  }

  @Test
  fun `a book from a feed is hidden, so its feed can show it again`() = scope.runTest {
    val season = audioSeriesId("rss/berlin/2")

    deleter.delete(listOf(season))

    coVerify { bookHider.hide(listOf(season)) }
    coVerify(exactly = 0) { freeBookLibrary.remove(any()) }
    assertEquals(4, files.files.size)
  }

  @Test
  fun `a free ebook only leaves the library and its reader, the file stays for undo`() =
    scope.runTest {
      val free =
        Ebook(
          uri = Uri.fromFile(application.filesDir.resolve("freeEbooks/84.epub")),
          name = "Frankenstein",
          format = EbookFormat.Epub,
          opdsSource =
            OpdsSource(
              catalogId = FREE_EBOOKS_CATALOG,
              entryId = "84",
              acquisitionUrl = "https://www.gutenberg.org/ebooks/84.epub3.images",
            ),
        )
      ebooksStore.updateData { it + free }

      deleter.delete(listOf(free.bookId))

      coVerify {
        val _ = freeEbookLibrary.remove(free.uri)
      }
      verify { navigator.remove(Destination.Reader(free.uri)) }
      assertEquals(4, files.files.size)
      verify(exactly = 0) { mediaScanTrigger.scan(any()) }
    }

  @Test
  fun `deleting an ebook stops reading it aloud, but no other one`() = scope.runTest {
    readAloud.value =
      EbookPlaybackState(
        book = epub.uri,
        title = "Emma",
        author = null,
        cover = null,
        section = 0,
        chapter = null,
        playing = true,
        position = Duration.ZERO,
        duration = Duration.ZERO,
      )

    deleter.delete(listOf(kindle.bookId))
    verify(exactly = 0) { ebookPlayback.stop() }

    deleter.delete(listOf(epub.bookId))
    verify { ebookPlayback.stop() }
  }

  @Test
  fun `an ebook leaves the phone and the library, with its text and its reader`() = scope.runTest {
    val text = bookTextFile(bookTextFolder(application), epub.uri.toString())
    text.apply { parentFile!!.mkdirs() }.writeText("text")
    val otherText = bookTextFile(bookTextFolder(application), kindle.uri.toString())
    otherText.writeText("text")

    deleter.delete(listOf(epub.bookId))

    assertFalse(epub.uri in files.files)
    assertEquals(expected = listOf(kindle.uri, locked), actual = storedUris())
    assertFalse(text.exists())
    assertTrue(otherText.exists())
    verify { navigator.remove(Destination.Reader(epub.uri)) }
    verify { mediaScanTrigger.scan(restartIfScanning = true) }
  }

  @Test
  fun `a book in a folder Pageturner may not change stays, and the listener learns about it`() =
    scope.runTest {
      deleter.delete(listOf(lockedEbook.bookId, epub.bookId))

      assertTrue(locked in files.files)
      assertEquals(expected = listOf(kindle.uri, locked), actual = storedUris())
      verify(exactly = 0) { navigator.remove(Destination.Reader(locked)) }
      assertEquals(expected = "Couldn't delete 1 book", actual = ShadowToast.getTextOfLatestToast())
    }
}
