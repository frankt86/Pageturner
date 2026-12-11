package voice.features.readLog

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.runner.RunWith
import voice.core.data.Ebook
import voice.core.data.EbookFormat

@RunWith(AndroidJUnit4::class)
class InLibraryTest {

  @Test
  fun `started and finished audiobooks and ebooks go on their shelves, unstarted ones stay out`() {
    val finishedAudiobook = book(name = "Finished", time = 20_000, lastPlayedAtMillis = 5)
    val startedAudiobook = book(name = "Started", time = 1_000, lastPlayedAtMillis = 3)
    val newAudiobook = book(name = "New", time = 0)
    val finishedEbook = ebook("finished", progress = 1F, lastOpened = 9)
    val startedEbook = ebook("started", progress = 0.4F, lastOpened = 8)
    val newEbook = ebook("new", progress = 0F, lastOpened = 0)

    val library =
      inLibrary(
        books = listOf(finishedAudiobook, startedAudiobook, newAudiobook),
        ebooks = listOf(finishedEbook, startedEbook, newEbook),
      )

    assertEquals(
      listOf(
        Triple("Finished", Shelf.Finished, 5L),
        Triple("Started", Shelf.InProgress, null),
        Triple("finished", Shelf.Finished, 9L),
        Triple("started", Shelf.InProgress, null),
      ),
      library.map { Triple(it.title, it.shelf, it.finishedAt) },
    )
    assertEquals(
      listOf(ReadFormat.Audiobook, ReadFormat.Audiobook, ReadFormat.Ebook, ReadFormat.Ebook),
      library.map { it.format },
    )
    assertEquals("audiobook:${finishedAudiobook.id.value}", library.first().libraryKey)
    assertEquals("ebook:content://books/finished", library[2].libraryKey)
  }

  @Test
  fun `an ebook takes the title, author and cover the listener gave it`() {
    val renamed =
      ebook("file", progress = 1F, lastOpened = 1)
        .copy(customName = "Mine", customAuthor = "Me", customCover = "/covers/mine.jpg")

    val book = inLibrary(books = emptyList(), ebooks = listOf(renamed)).single()

    assertEquals("Mine", book.title)
    assertEquals("Me", book.author)
    assertEquals("file:/covers/mine.jpg", book.cover)
  }

  private fun ebook(
    name: String,
    progress: Float,
    lastOpened: Long,
  ) =
    Ebook(
      uri = Uri.parse("content://books/$name"),
      name = name,
      format = EbookFormat.Epub,
      progress = progress,
      lastOpened = lastOpened,
    )
}
