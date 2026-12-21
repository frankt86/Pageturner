package voice.features.widget

import android.graphics.Bitmap
import android.net.Uri
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import voice.core.data.Book
import voice.core.data.BookId
import voice.core.data.Ebook
import voice.core.data.displayName
import voice.core.sleeptimer.SleepTimerState
import voice.core.ui.ThemeColorScheme

internal data class WidgetTheme(
  val seed: Int?,
  val themeColorScheme: ThemeColorScheme,
)

internal data class WidgetColorSettings(
  val themeColorScheme: ThemeColorScheme,
  val coverColors: Boolean,
)

/** perf: The [key] identifies the cover, so its shaped versions can be cached. */
internal data class WidgetCover(
  val key: String,
  val bitmap: Bitmap,
)

internal data class NowPlayingModel(
  val book: NowPlayingBook?,
  val libraryEmpty: Boolean,
  val colorSettings: WidgetColorSettings,
)

internal sealed interface NowPlayingState {

  val theme: WidgetTheme

  data class Empty(
    val libraryEmpty: Boolean,
    override val theme: WidgetTheme,
  ) : NowPlayingState

  data class Current(
    val book: NowPlayingBook,
    val cover: WidgetCover,
    override val theme: WidgetTheme,
  ) : NowPlayingState
}

internal data class NowPlayingBook(
  val title: String,
  val cover: String?,
  val chapterName: String?,
  val chapterNumber: Int,
  val chapterCount: Int,
  val progress: Float,
  val remaining: Duration,
  val duration: Duration,
  val speed: Float,
  val playing: Boolean,
  val finished: Boolean,
  val sleepTimerEnd: SleepTimerEnd?,
  /** Set when the book is an ebook that was read after the audiobook played, as its uri. */
  val ebook: String? = null,
  val readAloud: Boolean = false,
) {
  /** An ebook that isn't read aloud has nothing to play, so its button opens the reader. */
  val opensReader: Boolean
    get() = ebook != null && !readAloud
}

internal data class ReadAloudBook(
  val uri: Uri,
  val playing: Boolean,
)

/**
 * perf: When a running sleep timer stops playback, rounded to the minute as the widgets show
 * minutes.
 */
internal sealed interface SleepTimerEnd {

  data class At(val time: Instant) : SleepTimerEnd

  /** product: The countdown waits while playback is paused, so there is no clock time yet. */
  data class After(val duration: Duration) : SleepTimerEnd

  data object EndOfChapter : SleepTimerEnd
}

internal data class ShelfModel(
  val books: List<ShelfBook>,
  val colorSettings: WidgetColorSettings,
)

internal data class ShelfState(
  val books: List<ShelfItem>,
  val theme: WidgetTheme,
)

internal data class ShelfItem(
  val book: ShelfBook,
  val cover: WidgetCover,
)

internal sealed interface ShelfTarget {
  data class Audiobook(val id: BookId) : ShelfTarget

  data class Ebook(val uri: String) : ShelfTarget
}

internal data class ShelfBook(
  val target: ShelfTarget,
  val title: String,
  val cover: String?,
  val progress: Float,
  val playing: Boolean,
)

internal const val SHELF_MAX_BOOKS = 5

/**
 * perf: The position only counts in whole minutes, so a playing book changes the widget once a
 * minute and not with every position update.
 */
internal fun nowPlayingBook(
  book: Book,
  playing: Boolean,
  sleepTimer: SleepTimerState,
  now: Instant,
): NowPlayingBook {
  val chapterCount = book.chapters.sumOf { it.chapterMarks.count() }
  val chapterNumber =
    book.chapters.take(book.content.currentChapterIndex).sumOf { it.chapterMarks.count() } +
      book.currentChapter.chapterMarks.indexOf(book.currentMark) +
      1
  val speed = book.content.playbackSpeed
  val position = book.position / MINUTE_MS * MINUTE_MS
  return NowPlayingBook(
    title = book.name,
    cover = book.coverUrl,
    chapterName = book.currentMark.displayName(chapterNumber, chapterCount),
    chapterNumber = chapterNumber.coerceAtLeast(1),
    chapterCount = chapterCount,
    progress = progress(position, book.duration),
    remaining =
      ((book.duration - position).coerceAtLeast(0).milliseconds / speed.atSpeed())
        .roundUpToMinutes(),
    duration = book.duration.milliseconds,
    speed = speed,
    playing = playing,
    finished = !playing && book.finished(),
    sleepTimerEnd = sleepTimerEnd(sleepTimer, playing, book, now),
  )
}

/**
 * The ebook read last, if it was read after the current audiobook played. While an audiobook plays,
 * that audiobook is what the widget shows.
 */
internal fun readingEbook(
  ebooks: List<Ebook>,
  audiobookLastPlayed: Long,
  playing: Boolean,
): Ebook? {
  if (playing) return null
  return ebooks
    .filter { it.available && !it.hidden && it.lastOpened > 0 && it.progress < EBOOK_FINISHED }
    .maxByOrNull { it.lastRead }
    ?.takeIf { it.lastRead > audiobookLastPlayed }
}

private val Ebook.lastRead: Long
  get() = maxOf(lastOpened, positionModified)

internal fun nowPlayingEbook(
  ebook: Ebook,
  readAloud: ReadAloudBook? = null,
): NowPlayingBook =
  NowPlayingBook(
    title = ebook.title,
    cover = ebook.shownCover,
    chapterName = ebook.readiumLocator?.let(::locatorTitle),
    chapterNumber = 0,
    chapterCount = 0,
    progress = ebook.progress.coerceIn(0F, 1F).roundToPercent(),
    remaining = Duration.ZERO,
    duration = Duration.ZERO,
    speed = 1F,
    playing = readAloud?.playing == true,
    finished = false,
    sleepTimerEnd = null,
    ebook = ebook.uri.toString(),
    readAloud = readAloud != null,
  )

private fun locatorTitle(locator: String): String? =
  try {
    (Json.parseToJsonElement(locator) as? JsonObject)
      ?.get("title")
      ?.jsonPrimitive
      ?.contentOrNull
      ?.takeIf { it.isNotBlank() }
  } catch (_: SerializationException) {
    null
  } catch (_: IllegalArgumentException) {
    null
  }

internal fun sleepTimerEnd(
  state: SleepTimerState,
  playing: Boolean,
  book: Book?,
  now: Instant,
): SleepTimerEnd? {
  return when (state) {
    SleepTimerState.Disabled -> null
    is SleepTimerState.Enabled.WithDuration ->
      if (playing) {
        SleepTimerEnd.At((now + state.leftDuration).roundToMinute())
      } else {
        SleepTimerEnd.After(state.leftDuration.roundUpToMinutes())
      }
    SleepTimerState.Enabled.WithEndOfChapter ->
      if (playing && book != null) {
        val leftInChapter =
          (book.currentMark.endMs - book.content.positionInChapter).coerceAtLeast(0).milliseconds
        SleepTimerEnd.At(
          (now + leftInChapter / book.content.playbackSpeed.atSpeed()).roundToMinute(),
        )
      } else {
        SleepTimerEnd.EndOfChapter
      }
  }
}

/**
 * The current book is on the shelf even before it was started, as it's what plays next. Ebooks in
 * progress sit between the audiobooks by when they were last read.
 */
internal fun shelfBooks(
  books: List<Book>,
  ebooks: List<Ebook>,
  currentBookId: BookId?,
  playing: Boolean,
): List<ShelfBook> {
  val audiobooks =
    books
      .filter { !it.custom.hidden && !it.finished() && (it.position > 0 || it.id == currentBookId) }
      .map { book ->
        val lastUsed =
          if (book.id == currentBookId) Long.MAX_VALUE
          else book.content.lastPlayedAt.toEpochMilliseconds()
        lastUsed to
          ShelfBook(
            target = ShelfTarget.Audiobook(book.id),
            title = book.name,
            cover = book.coverUrl,
            progress = progress(book.position, book.duration).roundToPercent(),
            playing = playing && book.id == currentBookId,
          )
      }
  val reading =
    ebooks
      .filter { it.available && !it.hidden && it.lastOpened > 0 && it.progress < EBOOK_FINISHED }
      .map { ebook ->
        ebook.lastOpened to
          ShelfBook(
            target = ShelfTarget.Ebook(ebook.uri.toString()),
            title = ebook.title,
            cover = ebook.shownCover,
            progress = ebook.progress.coerceIn(0F, 1F).roundToPercent(),
            playing = false,
          )
      }
  return (audiobooks + reading)
    .sortedByDescending { (lastUsed, _) -> lastUsed }
    .take(SHELF_MAX_BOOKS)
    .map { (_, book) -> book }
}

private fun Float.roundToPercent(): Float = (this * 100).roundToInt() / 100F

// the same rule the library uses to show an ebook as completed
private const val EBOOK_FINISHED = 0.99F

private fun progress(
  position: Long,
  duration: Long,
): Float {
  return if (duration > 0) {
    (position.toFloat() / duration).coerceIn(0F, 1F)
  } else {
    0F
  }
}

// mirror: the same rule as [Book.category] uses for a finished book
internal fun Book.finished(): Boolean =
  position > 0 && position >= duration - 5.seconds.inWholeMilliseconds

private fun Float.atSpeed(): Double = coerceAtLeast(0.1F).toDouble()

private fun Duration.roundUpToMinutes(): Duration = ceil(this / 1.minutes).minutes

private fun Instant.roundToMinute(): Instant =
  Instant.fromEpochSeconds((epochSeconds + 30).floorDiv(60) * 60)

private const val MINUTE_MS = 60_000L
