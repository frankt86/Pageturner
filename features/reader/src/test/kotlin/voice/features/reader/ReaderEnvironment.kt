package voice.features.reader

import android.app.Application
import android.net.Uri
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import voice.core.common.DispatcherProvider
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.BookMetadata
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.CustomMetadata
import voice.core.data.Ebook
import voice.core.data.EbookFormat
import voice.core.data.EditionPlace
import voice.core.data.ReaderSettings
import voice.core.data.ReadingPace
import voice.core.data.repo.BookRepository
import voice.core.data.store.CurrentBookStore
import voice.core.data.store.EbooksStore
import voice.core.ebook.PdfPages
import voice.core.opds.komga.KomgaSync
import voice.core.playback.PlayerController
import voice.core.playback.SeekTimeStore
import voice.core.sleeptimer.SleepTimerEnding
import voice.navigation.Navigator

/** The reader's view model with real stores, and mocks for the player, Komga and navigation. */
internal class ReaderEnvironment(
  ebooks: List<Ebook>,
  private val dispatcherProvider: DispatcherProvider,
) {

  val application: Application = ApplicationProvider.getApplicationContext()
  val store = EbooksStore(MemoryDataStore(ebooks))
  val settingsStore = ReaderSettingsStore(MemoryDataStore(ReaderSettings()))
  val speechRateStore = ReaderSpeechRateStore(MemoryDataStore(1F))
  val paceStore = ReadingPaceStore(MemoryDataStore(ReadingPace()))
  val currentBookStore = CurrentBookStore(MemoryDataStore(null))
  val navigator = mockk<Navigator>(relaxUnitFun = true)
  val komgaSync =
    mockk<KomgaSync>(relaxUnitFun = true) { coEvery { newerPlace(any()) } returns null }
  val readingTime = mockk<ReadingTimeRecorder>(relaxUnitFun = true)
  val bookRepository =
    mockk<BookRepository>(relaxUnitFun = true) { coEvery { all() } returns emptyList() }
  val playerController = mockk<PlayerController>(relaxUnitFun = true)
  private val sleepTimerEnding =
    mockk<SleepTimerEnding> {
      coEvery { fadeOut() } returns Duration.ZERO
      coEvery { awaitShake() } coAnswers { awaitCancellation() }
    }

  val voiceCatalog = FakeVoiceCatalog()
  val speechMaker = FakeSpeechMaker()
  val speechPlayer = FakeSpeechPlayer()
  private val readiumBooks = ReadiumBooks(application, store)
  private val readAloudVoice =
    ReadAloudVoice(
      catalog = voiceCatalog,
      speechMaker = speechMaker,
      player = speechPlayer,
      voiceNameStore = ReaderVoiceNameStore(MemoryDataStore("")),
      dispatcherProvider = dispatcherProvider,
    )
  val readAloud =
    ReadAloudPlayback(
      store = store,
      books = ReadAloudBooks(application, readiumBooks, dispatcherProvider),
      voice = readAloudVoice,
      audio = mockk(relaxUnitFun = true) { every { start(any()) } returns true },
      speechRateStore = speechRateStore,
      sleepTimerEnding = sleepTimerEnding,
      readingTime = readingTime,
      komgaSync = komgaSync,
      playerController = playerController,
      clock = Clock.System,
      dispatcherProvider = dispatcherProvider,
    )

  fun viewModel(
    uri: Uri,
    start: EditionPlace? = null,
  ) =
    ReaderViewModel(
      store = store,
      settingsStore = settingsStore,
      speechRateStore = speechRateStore,
      paceStore = paceStore,
      application = application,
      navigator = navigator,
      dispatcherProvider = dispatcherProvider,
      komgaSync = komgaSync,
      readingTime = readingTime,
      readiumBooks = readiumBooks,
      readAloud = readAloud,
      readAloudVoice = readAloudVoice,
      bookRepository = bookRepository,
      playerController = playerController,
      currentBookStore = currentBookStore,
      seekTimeStore = SeekTimeStore(MemoryDataStore(20.seconds)),
      uri = uri,
      start = start,
    )

  fun stored(uri: Uri): Ebook = runBlocking { store.data.first().single { it.uri == uri } }

  fun addAudiobook(book: Book) {
    coEvery { bookRepository.all() } returns listOf(book)
    coEvery { bookRepository.get(book.id) } returns book
  }
}

internal fun ebook(
  file: File,
  format: EbookFormat = EbookFormat.Epub,
) = Ebook(uri = file.toUri(), name = "The Quiet Orbit", format = format)

internal fun pdfPages(pageCount: Int = 10): PdfPages =
  mockk(relaxUnitFun = true) {
    every { this@mockk.pageCount } returns pageCount
    every { aspectRatio(any()) } returns 0.7F
    every { text(any()) } answers { "Text of page ${firstArg<Int>()}." }
    every { render(any(), any(), any()) } answers
      {
        createBitmap(7, 10)
      }
  }

/** The audiobook of [ebook], with a chapter of 100 seconds for each name. */
internal fun audiobook(vararg chapterNames: String): Book {
  val id = BookId("audiobook")
  val chapters = chapterNames.map { name ->
    Chapter(
      id = ChapterId(name),
      name = name,
      duration = 100_000,
      fileLastModified = Instant.fromEpochMilliseconds(0),
      markData = emptyList(),
      fileSize = 0,
    )
  }
  return Book(
    content =
      BookContent(
        id = id,
        positionInChapter = 0,
        playbackSpeed = 1F,
        addedAt = Instant.fromEpochMilliseconds(0),
        chapters = chapters.map { it.id },
        currentChapter = chapters.first().id,
        isActive = true,
        lastPlayedAt = Instant.fromEpochMilliseconds(0),
        skipSilence = false,
        gain = 0F,
        metadata =
          BookMetadata(
            name = "The Quiet Orbit",
            author = null,
            album = null,
            title = null,
            genre = null,
            narrator = null,
            series = null,
            part = null,
            cover = null,
            fileLastModified = null,
          ),
      ),
    chapters = chapters,
    custom = CustomMetadata(id),
  )
}

/** A book with the chapters Launch and Return. Each is long enough for several of its pages. */
internal fun writeChaptersEpub(file: File) {
  // random letters, as text that packs well would make a chapter one page
  val random = Random(1)
  fun filler() =
    List(60) {
        List(12) { List(6) { 'a' + random.nextInt(26) }.joinToString("") }
          .joinToString(" ", prefix = "<p>", postfix = ".</p>")
      }
      .joinToString("")
  fun chapter(
    title: String,
    first: String,
  ) =
    """<?xml version="1.0" encoding="utf-8"?>
<html xmlns="http://www.w3.org/1999/xhtml"><head><title>$title</title></head>
<body><p>$first</p>${filler()}</body></html>"""
  val files =
    listOf(
      "mimetype" to "application/epub+zip",
      "META-INF/container.xml" to
        """<?xml version="1.0"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
<rootfiles><rootfile full-path="content.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>""",
      "content.opf" to
        """<?xml version="1.0"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
<dc:identifier id="id">orbit</dc:identifier><dc:title>The Quiet Orbit</dc:title>
<dc:language>en</dc:language>
</metadata>
<manifest>
<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
<item id="one" href="one.xhtml" media-type="application/xhtml+xml"/>
<item id="two" href="two.xhtml" media-type="application/xhtml+xml"/>
</manifest>
<spine toc="ncx"><itemref idref="one"/><itemref idref="two"/></spine>
</package>""",
      "toc.ncx" to
        """<?xml version="1.0"?>
<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><navMap>
<navPoint id="n1" playOrder="1"><navLabel><text>Launch</text></navLabel><content src="one.xhtml"/></navPoint>
<navPoint id="n2" playOrder="2"><navLabel><text>Return</text></navLabel><content src="two.xhtml"/></navPoint>
</navMap></ncx>""",
      "one.xhtml" to chapter("Launch", "The lighthouse went dark."),
      "two.xhtml" to chapter("Return", "The harbor was quiet."),
    )
  ZipOutputStream(file.outputStream()).use { zip ->
    files.forEach { (name, content) ->
      zip.putNextEntry(ZipEntry(name))
      zip.write(content.toByteArray())
      zip.closeEntry()
    }
  }
}
