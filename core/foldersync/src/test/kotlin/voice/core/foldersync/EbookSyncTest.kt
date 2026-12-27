package voice.core.foldersync

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import voice.core.data.Book
import voice.core.data.Ebook
import voice.core.data.EbookPosition
import voice.core.data.Highlight
import voice.core.data.HighlightColor
import voice.core.data.ReadiumHighlight
import voice.core.data.store.EbooksStore
import voice.core.store.Store

@RunWith(AndroidJUnit4::class)
class EbookSyncTest {

  private val files = mutableMapOf<String, String>()
  private var now = 10_000L

  private inner class Device(
    private val name: String,
    ebook: Ebook,
    vararg books: Book,
  ) {
    private val store = EbooksStore(Store(listOf(ebook)))
    private val sync = EbookSync(store, MemoryBookRepository(*books))

    suspend fun book(): Ebook = store.data.first().single()

    suspend fun change(transform: (Ebook) -> Ebook) {
      store.updateData { ebooks -> ebooks.map(transform) }
    }

    suspend fun sync() {
      now += 1000
      val read = files.mapValues { (_, text) -> parseSyncFile(text)!! }
      val own = read[name]
      val ebooks = sync.sync(sync.ebooksIn(folder()), own, (read - name).values, now)
      val file = SyncFile(ebooks = ebooks)
      if (file != (own ?: SyncFile())) files[name] = file.encode()
    }
  }

  private fun devices(ebook: Ebook = ebook()) = Device("phone", ebook) to Device("tablet", ebook)

  @Test
  fun `a new device continues where the other one is`() = runTest {
    val (phone, tablet) = devices()
    phone.change {
      it.copy(
        readiumLocator = LOCATOR,
        progress = 0.4F,
        lastOpened = 4000,
        positionModified = 5000,
      )
    }

    phone.sync()
    tablet.sync()

    val book = tablet.book()
    assertEquals(LOCATOR, book.readiumLocator)
    assertEquals(0.4F, book.progress)
    assertEquals(5000, book.positionModified)
    assertEquals(5000, book.lastOpened)
  }

  @Test
  fun `the last move wins in both directions and then the files rest`() = runTest {
    val (phone, tablet) = devices()
    phone.change { it.copy(position = EbookPosition(3), progress = 0.3F, positionModified = 5000) }
    tablet.change { it.copy(position = EbookPosition(7), progress = 0.7F, positionModified = 6000) }

    phone.sync()
    tablet.sync()
    assertEquals(EbookPosition(7), tablet.book().position)
    phone.sync()
    assertEquals(EbookPosition(7), phone.book().position)

    phone.change { it.copy(position = EbookPosition(2), progress = 0.2F, positionModified = 7000) }
    phone.sync()
    tablet.sync()
    assertEquals(EbookPosition(2), tablet.book().position)

    phone.sync()
    val rested = files.toMap()
    val books = phone.book() to tablet.book()
    repeat(3) {
      phone.sync()
      tablet.sync()
    }
    assertEquals(rested, files)
    assertEquals(books, phone.book() to tablet.book())
  }

  @Test
  fun `a page turned while the sync runs is kept`() {
    val before = ebook(progress = 0.1F, movedAt = 1000)
    val remote = SyncedEbook(place = SyncedEbookPlace(progress = 0.5F, movedAt = 2000))
    val mine = listOf(before).toSyncedEbook(own = null, synced = true, now = 0) { null }

    val turned = before.copy(progress = 0.2F, positionModified = 3000)

    assertEquals(turned, turned.takeOver(before, mine, remote, audiobook = null))
  }

  @Test
  fun `a name, a mark and hiding changed while the sync runs are kept, the rest arrives`() {
    val before = ebook().copy(bookmarks = listOf(EbookPosition(1)))
    val mine = listOf(before).toSyncedEbook(own = null, synced = true, now = 1000) { null }
    val remote =
      mine.copy(
        name = SyncedText("Theirs", changedAt = 2000),
        author = SyncedText("Quill", changedAt = 2000),
        hidden = SyncedFlag(false, changedAt = 2000),
        marks =
          mapOf(
            "bookmark/1/0" to SyncedMark(bookmark = EbookPosition(1), changedAt = 2000),
            "bookmark/4/0" to SyncedMark(bookmark = EbookPosition(4), changedAt = 2000),
          ),
      )
    val edited = before.copy(customName = "Mine", hidden = true, bookmarks = emptyList())

    val synced = edited.takeOver(before, mine, remote, audiobook = null)

    assertEquals("Mine", synced.customName)
    assertEquals("Quill", synced.customAuthor)
    assertTrue(synced.hidden)
    assertEquals(listOf(EbookPosition(4)), synced.bookmarks)
  }

  @Test
  fun `a book marked as not started goes back on the other device`() = runTest {
    val (phone, tablet) = devices(ebook(progress = 1F, movedAt = 5000))
    phone.change { it.copy(progress = 0F, lastOpened = 0, positionModified = 6000) }

    phone.sync()
    tablet.sync()

    assertEquals(0F, tablet.book().progress)
    assertEquals(0, tablet.book().lastOpened)
  }

  @Test
  fun `places from before the time was kept don't replace each other`() = runTest {
    val phone = Device("phone", ebook(progress = 0.3F))
    val tablet = Device("tablet", ebook(progress = 0.6F))

    phone.sync()
    tablet.sync()
    phone.sync()

    assertEquals(0.3F, phone.book().progress)
    assertEquals(0.6F, tablet.book().progress)
  }

  @Test
  fun `bookmarks and highlights of both devices come together`() = runTest {
    val (phone, tablet) = devices()
    val pdfHighlight = Highlight(section = 1, start = 2, end = 3)
    phone.change {
      it.copy(
        readiumBookmarks = listOf(LOCATOR),
        bookmarks = listOf(EbookPosition(4)),
      )
    }
    tablet.change {
      it.copy(
        readiumHighlights = listOf(ReadiumHighlight(LOCATOR, HighlightColor.Blue, "note")),
        bookmarks = listOf(EbookPosition(2)),
        highlights = listOf(pdfHighlight),
      )
    }

    phone.sync()
    tablet.sync()
    phone.sync()

    listOf(phone.book(), tablet.book()).forEach { book ->
      assertEquals(listOf(LOCATOR), book.readiumBookmarks)
      assertEquals(
        listOf(ReadiumHighlight(LOCATOR, HighlightColor.Blue, "note")),
        book.readiumHighlights,
      )
      assertEquals(listOf(EbookPosition(2), EbookPosition(4)), book.bookmarks)
      assertEquals(listOf(pdfHighlight), book.highlights)
    }
  }

  @Test
  fun `a changed color and note reach the other device`() = runTest {
    val (phone, tablet) =
      devices(ebook().copy(readiumHighlights = listOf(ReadiumHighlight(LOCATOR))))
    phone.sync()
    tablet.sync()
    val changed = ReadiumHighlight(LOCATOR, HighlightColor.Pink, "Look here")
    tablet.change { it.copy(readiumHighlights = listOf(changed)) }

    tablet.sync()
    phone.sync()

    assertEquals(listOf(changed), phone.book().readiumHighlights)
  }

  @Test
  fun `a deleted mark goes away and comes back when it's set again`() = runTest {
    val (phone, tablet) = devices(ebook().copy(readiumBookmarks = listOf(LOCATOR)))
    phone.sync()
    tablet.sync()

    phone.change { it.copy(readiumBookmarks = emptyList()) }
    phone.sync()
    tablet.sync()
    assertEquals(emptyList(), tablet.book().readiumBookmarks)
    phone.sync()
    assertEquals(emptyList(), phone.book().readiumBookmarks)

    tablet.change { it.copy(readiumBookmarks = listOf(LOCATOR)) }
    tablet.sync()
    phone.sync()
    assertEquals(listOf(LOCATOR), phone.book().readiumBookmarks)
  }

  @Test
  fun `a mark deleted elsewhere doesn't come back from a device that just joined`() = runTest {
    val (phone, tablet) = devices(ebook().copy(readiumBookmarks = listOf(LOCATOR)))
    phone.sync()
    phone.change { it.copy(readiumBookmarks = emptyList()) }
    phone.sync()

    tablet.sync()
    phone.sync()

    assertEquals(emptyList(), tablet.book().readiumBookmarks)
    assertEquals(emptyList(), phone.book().readiumBookmarks)
  }

  @Test
  fun `old marks converted on one device are converted on the other`() = runTest {
    val (phone, tablet) = devices(ebook().copy(bookmarks = listOf(EbookPosition(1, 20))))
    phone.sync()
    tablet.sync()

    phone.change { it.copy(bookmarks = emptyList(), readiumBookmarks = listOf(LOCATOR)) }
    phone.sync()
    tablet.sync()

    assertEquals(emptyList(), tablet.book().bookmarks)
    assertEquals(listOf(LOCATOR), tablet.book().readiumBookmarks)
  }

  @Test
  fun `a place read on after converting it replaces the old one elsewhere`() = runTest {
    val (phone, tablet) =
      devices(ebook(progress = 0.4F, movedAt = 1000).copy(position = EbookPosition(3, 120)))
    phone.change { it.copy(position = EbookPosition(), readiumLocator = LOCATOR) }
    phone.sync()
    tablet.sync()
    phone.sync()
    assertEquals(EbookPosition(3, 120), tablet.book().position)
    assertEquals(LOCATOR, phone.book().readiumLocator)
    assertEquals(EbookPosition(), phone.book().position)

    phone.change { it.copy(progress = 0.5F, positionModified = 2000) }
    phone.sync()
    tablet.sync()

    assertEquals(EbookPosition(), tablet.book().position)
    assertEquals(LOCATOR, tablet.book().readiumLocator)
    assertEquals(0.5F, tablet.book().progress)
  }

  @Test
  fun `edits and hiding reach the other device and can be undone`() = runTest {
    val (phone, tablet) = devices()
    phone.sync()
    tablet.sync()
    phone.change {
      it.copy(
        customName = "The Quiet Orbit",
        customAuthor = "Mara Quill",
        customSeries = "Orbits",
        customPart = "2",
        hidden = true,
      )
    }
    phone.sync()
    tablet.sync()

    val edited = tablet.book()
    assertEquals("The Quiet Orbit", edited.title)
    assertEquals("Mara Quill", edited.shownAuthor)
    assertEquals("Orbits", edited.shownSeries)
    assertEquals("2", edited.shownPart)
    assertTrue(edited.hidden)

    tablet.change { it.copy(customName = null, hidden = false) }
    tablet.sync()
    phone.sync()
    assertEquals("Orbit", phone.book().title)
    assertEquals("Mara Quill", phone.book().shownAuthor)
    assertFalse(phone.book().hidden)
  }

  @Test
  fun `a name that is the file's own on the other device isn't kept as an edit`() = runTest {
    val phone = Device("phone", ebook(name = "orbit_final").copy(customName = "Orbit"))
    val tablet = Device("tablet", ebook(name = "Orbit"))

    phone.sync()
    tablet.sync()
    phone.sync()

    assertNull(tablet.book().customName)
    assertEquals("Orbit", phone.book().title)
  }

  @Test
  fun `a pair with an audiobook is found on the other device`() = runTest {
    val phoneAudio = book(path = "Phone")
    val tabletAudio = book(path = "Tablet")
    val phone = Device("phone", ebook(), phoneAudio)
    val tablet = Device("tablet", ebook(), tabletAudio)
    phone.change { it.copy(pairedAudiobook = phoneAudio.id.value) }

    phone.sync()
    tablet.sync()
    assertEquals(tabletAudio.id.value, tablet.book().pairedAudiobook)

    tablet.change { it.copy(pairedAudiobook = null, unpaired = true) }
    tablet.sync()
    phone.sync()
    assertNull(phone.book().pairedAudiobook)
    assertTrue(phone.book().unpaired)
  }

  @Test
  fun `a pair waits for the audiobook and isn't undone meanwhile`() = runTest {
    val audio = book()
    val phone = Device("phone", ebook().copy(pairedAudiobook = audio.id.value), audio)
    val tablet = Device("tablet", ebook())

    phone.sync()
    repeat(2) {
      tablet.sync()
      phone.sync()
    }

    assertNull(tablet.book().pairedAudiobook)
    assertEquals(audio.id.value, phone.book().pairedAudiobook)
  }

  @Test
  fun `an ebook that is missing keeps its entry`() = runTest {
    val (phone, tablet) = devices(ebook().copy(readiumBookmarks = listOf(LOCATOR)))
    phone.sync()
    phone.change { it.copy(available = false) }
    phone.sync()

    tablet.sync()

    assertEquals(listOf(LOCATOR), tablet.book().readiumBookmarks)
  }

  @Test
  fun `a file from a version without ebooks still reads`() {
    val file = parseSyncFile("""{"books":{}}""")

    assertEquals(SyncFile(), file)
    assertNull(file!!.ebooks)
  }
}

private const val LOCATOR =
  """{"href":"text/one.xhtml","type":"application/xhtml+xml","locations":{"progression":0.5}}"""
