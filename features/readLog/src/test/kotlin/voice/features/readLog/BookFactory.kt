package voice.features.readLog

import kotlin.time.Instant
import kotlin.uuid.Uuid
import voice.core.data.Book
import voice.core.data.BookCategory
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.BookMetadata
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.CustomMetadata

internal fun book(
  name: String = Uuid.random().toString(),
  chapters: List<Chapter> = listOf(chapter(), chapter()),
  time: Long = 42,
  currentChapter: ChapterId = chapters.first().id,
  lastPlayedAtMillis: Long = 0,
  addedAtMillis: Long = 0,
  series: String? = null,
  part: String? = null,
  hidden: Boolean = false,
  status: BookCategory =
    if (time == 0L && currentChapter == chapters.first().id) BookCategory.NOT_STARTED
    else BookCategory.CURRENT,
): Book {
  val id = BookId(Uuid.random().toString())
  return Book(
    content =
      BookContent(
        positionInChapter = time,
        status = status,
        playbackSpeed = 1F,
        addedAt = Instant.fromEpochMilliseconds(addedAtMillis),
        chapters = chapters.map { it.id },
        currentChapter = currentChapter,
        isActive = true,
        lastPlayedAt = Instant.fromEpochMilliseconds(lastPlayedAtMillis),
        skipSilence = false,
        id = id,
        gain = 0F,
        metadata =
          BookMetadata(
            name = name,
            author = Uuid.random().toString(),
            album = null,
            title = null,
            genre = null,
            narrator = null,
            series = series,
            part = part,
            cover = null,
            fileLastModified = null,
          ),
      ),
    chapters = chapters,
    custom = CustomMetadata(id, hidden = hidden),
  )
}

internal fun chapter(
  duration: Long = 10000,
  id: ChapterId = ChapterId(Uuid.random().toString()),
): Chapter {
  return Chapter(
    id = id,
    name = Uuid.random().toString(),
    duration = duration,
    fileLastModified = Instant.fromEpochMilliseconds(0),
    markData = emptyList(),
    fileSize = 0,
  )
}
