@file:OptIn(ExperimentalReadiumApi::class)

package voice.features.reader

import android.app.Application
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.concurrent.Executors
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import voice.core.common.DispatcherProvider
import voice.core.data.Ebook
import voice.core.data.EbookFormat
import voice.core.data.EbookPosition
import voice.core.data.HighlightColor
import voice.core.data.ReadiumHighlight

@RunWith(AndroidJUnit4::class)
class ReaderSyncTest {

  private val application = ApplicationProvider.getApplicationContext<Application>()
  private val file = File(application.cacheDir, "orbit.epub").apply { writeOrbit(this) }
  private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
  private val environment =
    ReaderEnvironment(
      listOf(
        Ebook(
          uri = file.toUri(),
          name = "Orbit",
          format = EbookFormat.Epub,
          metadataRead = true,
          positionModified = 1000,
        ),
      ),
      DispatcherProvider(main = main, io = Dispatchers.IO, mainImmediate = main),
    )
  private val store = environment.store
  private val viewModel by lazy { environment.viewModel(file.toUri()) }

  @AfterTest
  fun tearDown() {
    main.close()
    val _ = file.delete()
  }

  @Test
  fun `showing the page of the kept place isn't a move, turning it is`() = reader { book ->
    val place = book.positions[4]
    sync { it.copy(readiumLocator = place.toJsonString(), positionModified = 2000) }
    await { book.locator == place.asStored() }

    onMain { viewModel.onLocatorChange(place.earlier()) }
    await { stored().readiumLocator == place.earlier().toJsonString() }
    assertEquals(2000, stored().positionModified)

    onMain { viewModel.onLocatorChange(book.positions[5]) }
    await { stored().readiumLocator == book.positions[5].toJsonString() }
    assertTrue(stored().positionModified > 2000)
  }

  @Test
  fun `an open book jumps to the place from another device and says so`() = reader { book ->
    val place = book.positions[5]

    sync { it.copy(readiumLocator = place.toJsonString(), positionModified = 2000) }

    withTimeout(TIMEOUT) {
      assertEquals(place.asStored(), viewModel.readiumJumps.first())
      assertEquals(ReaderMessage.MovedToSyncedPlace, viewModel.messages.first())
    }
  }

  @Test
  fun `undo goes back to the page before the jump, which wins on the other device`() =
    reader { book ->
      val before = book.positions[1]
      onMain { viewModel.onLocatorChange(before) }
      await { stored().readiumLocator == before.toJsonString() }
      val ahead = System.currentTimeMillis() + 60_000
      val place = book.positions[5]
      sync { it.copy(readiumLocator = place.toJsonString(), positionModified = ahead) }
      withTimeout(TIMEOUT) { assertEquals(place.asStored(), viewModel.readiumJumps.first()) }
      assertTrue(viewModel.canUndoMove)

      onMain { viewModel.onUndoMoveClick() }

      withTimeout(TIMEOUT) { assertEquals(before, viewModel.readiumJumps.first()) }
      await { stored().readiumLocator == before.toJsonString() }
      assertTrue(stored().positionModified > ahead)
      assertFalse(viewModel.canUndoMove)
    }

  @Test
  fun `the place saved by the voice isn't one from another device`() = reader { book ->
    onMain { environment.readAloud.start(file.toUri()) }
    await { environment.readAloud.state.value != null }
    onMain { environment.readAloud.pause() }
    val before = stored().positionModified

    onMain { environment.readAloud.skip(1.minutes) }
    await { stored().positionModified > before }
    assertNull(withTimeoutOrNull(300.milliseconds) { viewModel.readiumJumps.first() })

    val place = book.positions[5]
    sync {
      it.copy(
        readiumLocator = place.toJsonString(),
        positionModified = System.currentTimeMillis() + 60_000,
      )
    }
    assertEquals(
      expected = place.asStored(),
      actual = withTimeout(TIMEOUT) { viewModel.readiumJumps.first() },
    )
  }

  @Test
  fun `a page turned here doesn't jump`() = reader { book ->
    onMain { viewModel.onLocatorChange(book.positions[0]) }
    onMain { viewModel.onLocatorChange(book.positions[3]) }
    await { stored().readiumLocator == book.positions[3].toJsonString() }

    assertNull(withTimeoutOrNull(300.milliseconds) { viewModel.readiumJumps.first() })
    assertEquals(book.positions[3], book.locator)
  }

  @Test
  fun `a page turned here wins when the clock of the other device is ahead`() = reader { book ->
    val ahead = System.currentTimeMillis() + 60_000
    val place = book.positions[2]
    sync { it.copy(readiumLocator = place.toJsonString(), positionModified = ahead) }
    await { book.locator == place.asStored() }

    onMain { viewModel.onLocatorChange(book.positions[3]) }

    await { stored().positionModified > ahead }
    assertEquals(book.positions[3].toJsonString(), stored().readiumLocator)
  }

  @Test
  fun `marks from another device show and stay when one is added here`() = reader { book ->
    val synced = book.positions[1].toJsonString()
    val highlight = ReadiumHighlight(book.positions[2].toJsonString(), HighlightColor.Blue, "note")
    sync { it.copy(readiumBookmarks = listOf(synced), readiumHighlights = listOf(highlight)) }
    await { book.bookmarks.size == 1 && book.highlights.singleOrNull()?.note == "note" }

    onMain {
      viewModel.onLocatorChange(book.positions[4])
      viewModel.onReadiumBookmarkClick()
    }
    await { stored().readiumBookmarks.size == 2 }
    assertEquals(listOf(synced, book.positions[4].toJsonString()), stored().readiumBookmarks)
    assertEquals(listOf(highlight), stored().readiumHighlights)

    onMain { viewModel.onReadiumBookmarkClick() }
    await { stored().readiumBookmarks == listOf(synced) }
  }

  @Test
  fun `a highlight made here can be changed and deleted after it was stored`() = reader { book ->
    var highlight: LocatedHighlight? = null
    onMain {
      highlight = viewModel.onReadiumHighlightAdd(book.positions[2], HighlightColor.Yellow)
    }
    await { stored().readiumHighlights.size == 1 }

    onMain { viewModel.onReadiumHighlightChange(highlight!!, HighlightColor.Pink, "note") }
    await { stored().readiumHighlights.single().note == "note" }
    assertEquals(HighlightColor.Pink, stored().readiumHighlights.single().color)

    onMain { viewModel.onReadiumHighlightDelete(highlight!!) }
    await { stored().readiumHighlights.isEmpty() }
  }

  @Test
  fun `a place a device didn't convert yet goes by the progress, not the locator left behind`() =
    reader { book ->
      sync {
        it.copy(
          position = EbookPosition(section = 1, offset = 3_000),
          readiumLocator = book.positions[0].toJsonString(),
          progress = 0.75F,
          positionModified = 2000,
        )
      }

      val jump = withTimeout(TIMEOUT) { viewModel.readiumJumps.first() }
      assertEquals(book.positions.last().href, jump.href)
    }

  @Test
  fun `a page is only the page of a place that comes after its start`() = reader { book ->
    val place = book.positions[1]

    assertTrue(isPageOf(target = place, shown = place.earlier()))
    assertFalse(isPageOf(target = place.earlier(), shown = place))
    assertFalse(isPageOf(target = place, shown = book.positions.last()))
  }

  private fun reader(test: suspend (ReadiumBook) -> Unit) = runBlocking {
    fun book() = (viewModel.state() as? ReaderState.Loaded)?.readium
    await { book() != null }
    test(book()!!)
    onMain { viewModel.close() }
  }

  private suspend fun stored(): Ebook = store.data.first().single()

  private suspend fun sync(change: (Ebook) -> Ebook) {
    store.updateData { ebooks -> ebooks.map(change) }
  }

  private suspend fun onMain(action: () -> Unit) = withContext(main) { action() }

  private suspend fun await(condition: suspend () -> Boolean) =
    withTimeout(TIMEOUT) {
      while (!condition()) delay(10.milliseconds)
    }

  private fun Locator.earlier(): Locator =
    copyWithLocations(progression = locations.progression!! - 0.01)
}

private val TIMEOUT = 30.seconds

private fun writeOrbit(file: File) {
  val text = "<p>${"The quiet orbit went on and on. ".repeat(200)}</p>"
  fun chapter(name: String) =
    """<html xmlns="http://www.w3.org/1999/xhtml"><head><title>$name</title></head><body>$text</body></html>"""
  val files =
    mapOf(
      "mimetype" to "application/epub+zip",
      "META-INF/container.xml" to
        """
        <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
          <rootfiles>
            <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
          </rootfiles>
        </container>
        """
          .trimIndent(),
      "OEBPS/content.opf" to
        """
        <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
          <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
            <dc:identifier id="id">orbit</dc:identifier>
            <dc:title>Orbit</dc:title>
            <dc:language>en</dc:language>
          </metadata>
          <manifest>
            <item id="one" href="one.xhtml" media-type="application/xhtml+xml"/>
            <item id="two" href="two.xhtml" media-type="application/xhtml+xml"/>
          </manifest>
          <spine><itemref idref="one"/><itemref idref="two"/></spine>
        </package>
        """
          .trimIndent(),
      "OEBPS/one.xhtml" to chapter("One"),
      "OEBPS/two.xhtml" to chapter("Two"),
    )
  ZipOutputStream(file.outputStream()).use { zip ->
    // format: Readium counts the positions of a chapter by its compressed size
    zip.setLevel(Deflater.NO_COMPRESSION)
    files.forEach { (name, content) ->
      zip.putNextEntry(ZipEntry(name))
      zip.write(content.toByteArray())
      zip.closeEntry()
    }
  }
}
