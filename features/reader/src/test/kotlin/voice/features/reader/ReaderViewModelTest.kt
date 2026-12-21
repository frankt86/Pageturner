package voice.features.reader

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.mockk
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import voice.core.common.DispatcherProvider
import voice.core.data.Ebook
import voice.core.data.EbookFormat
import voice.core.data.EbookPosition
import voice.core.data.Highlight
import voice.core.data.HighlightColor
import voice.core.data.ReaderSettings
import voice.core.data.ReadingPace
import voice.core.data.repo.BookRepository
import voice.core.data.store.EbooksStore
import voice.core.ebook.writePlainEpub
import voice.core.opds.komga.KomgaSync

@RunWith(AndroidJUnit4::class)
class ReaderViewModelTest {

  @get:Rule val folder = TemporaryFolder()

  private val application: Application = ApplicationProvider.getApplicationContext()

  private val book by lazy {
    folder.newFile("book.epub").also { file ->
      file.outputStream().use {
        writePlainEpub(testBook("The station was quiet.", "The orbit held.\n\nThen no more."), it)
      }
    }
  }

  private fun viewModel(
    file: File,
    store: EbooksStore,
  ): ReaderViewModel =
    ReaderViewModel(
      store = store,
      settingsStore = ReaderSettingsStore(MemoryDataStore(ReaderSettings())),
      naturalVoiceStore = ReaderNaturalVoiceStore(MemoryDataStore(false)),
      naturalSpeakerStore = ReaderNaturalSpeakerStore(MemoryDataStore(-1)),
      speechRateStore = ReaderSpeechRateStore(MemoryDataStore(1F)),
      paceStore = ReadingPaceStore(MemoryDataStore(ReadingPace())),
      application = application,
      navigator = mockk(),
      dispatcherProvider =
        DispatcherProvider(
          main = Dispatchers.Unconfined,
          io = Dispatchers.IO,
          mainImmediate = Dispatchers.Unconfined,
        ),
      komgaSync = mockk<KomgaSync> { coEvery { newerPlace(any()) } returns null },
      readingTime = mockk(relaxed = true),
      readAloudSession = ReadAloudSession(application),
      bookRepository = mockk<BookRepository> { coEvery { all() } returns emptyList() },
      playerController = mockk(),
      currentBookStore = mockk(),
      sleepTimerEnding = mockk(),
      uri = Uri.fromFile(file),
      start = null,
    )

  private suspend fun ReaderViewModel.loaded(): ReaderState.Loaded =
    withTimeout(30.seconds) {
      while (state() is ReaderState.Loading) delay(20.milliseconds)
      assertIs<ReaderState.Loaded>(state())
    }

  private fun ebook(file: File) =
    Ebook(uri = Uri.fromFile(file), name = "Book", format = EbookFormat.Epub)

  @Test
  fun `opening a book moves the marks of the plain text reader over`() = runBlocking {
    val old =
      ebook(book)
        .copy(
          position = EbookPosition(1, 17),
          progress = 0.8F,
          positionModified = 5,
          bookmarks = listOf(EbookPosition(0, 0)),
          highlights = listOf(Highlight(1, 0, 15, HighlightColor.Blue, note = "Why?")),
        )
    val store = EbooksStore(MemoryDataStore(listOf(old)))

    val readium = assertNotNull(viewModel(book, store).loaded().readium)

    assertEquals("Then no more.", readium.locator?.text?.highlight)
    assertEquals(listOf("The station was quiet."), readium.bookmarks.map { it.text.highlight })
    val highlight = readium.highlights.single()
    assertEquals("The orbit held.", highlight.locator.text.highlight)
    assertEquals("Why?", highlight.note)
    val stored = store.data.first().single()
    assertEquals(EbookPosition(), stored.position)
    assertEquals(emptyList(), stored.bookmarks)
    assertEquals(emptyList(), stored.highlights)
    assertEquals(1, stored.readiumBookmarks.size)
    assertEquals(1, stored.readiumHighlights.size)
    assertEquals(5, stored.positionModified)
  }

  @Test
  fun `a book Readium refuses opens with its text`() = runBlocking {
    val damaged = folder.newFile("damaged.epub")
    ZipFile(book).use { zip ->
      ZipOutputStream(damaged.outputStream()).use { out ->
        zip
          .entries()
          .asSequence()
          .filter { it.name != "META-INF/container.xml" }
          .forEach { entry ->
            out.putNextEntry(ZipEntry(entry.name))
            zip.getInputStream(entry).use { it.copyTo(out) }
          }
      }
    }
    assertEquals(null, openPublication(application, Uri.fromFile(damaged)))
    val store = EbooksStore(MemoryDataStore(listOf(ebook(damaged))))

    val readium = assertNotNull(viewModel(damaged, store).loaded().readium)

    assertEquals(2, readium.publication.readingOrder.size)
    assertContains(
      readium.publication
        .get(readium.publication.readingOrder[1])!!
        .read()
        .getOrNull()!!
        .decodeToString(),
      "The orbit held.",
    )
  }

  @Test
  fun `a broken page of a book is repaired`() = runBlocking {
    val broken = folder.newFile("broken.epub")
    ZipFile(book).use { zip ->
      ZipOutputStream(broken.outputStream()).use { out ->
        zip.entries().asSequence().forEach { entry ->
          out.putNextEntry(ZipEntry(entry.name))
          val bytes = zip.getInputStream(entry).use { it.readBytes() }
          out.write(
            if (entry.name.endsWith("chapter1.xhtml")) {
              bytes.decodeToString().replace("quiet.", "quiet & dark.<br>").toByteArray()
            } else {
              bytes
            },
          )
        }
      }
    }
    val publication = assertNotNull(openPublication(application, Uri.fromFile(broken)))
    val page = publication.get(publication.readingOrder[0])!!.read().getOrNull()!!.decodeToString()
    assertContains(page, "quiet &amp; dark.<br")
    publication.close()
  }
}
