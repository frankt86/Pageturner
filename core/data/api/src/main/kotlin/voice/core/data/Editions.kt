package voice.core.data

import android.net.Uri
import kotlin.math.abs
import kotlinx.serialization.Serializable

/**
 * The audiobook of [ebook]: the one the listener paired with it, else one of the same title. Null
 * if there's none in the library.
 */
public fun List<Book>.audiobookOf(ebook: Ebook): Book? {
  if (ebook.unpaired) return null
  val paired = ebook.pairedAudiobook
  if (paired != null) return firstOrNull { it.id.value == paired }
  return firstOrNull { !it.custom.hidden && sameEdition(it, ebook) }
}

/**
 * The ebook of [book]: the one the listener paired with it, else one of the same title. Null if
 * there's none in the library.
 */
public fun List<Ebook>.ebookOf(book: Book): Ebook? {
  val available = filter { it.available && !it.hidden }
  return available.firstOrNull { it.pairedAudiobook == book.id.value }
    ?: available.firstOrNull {
      it.pairedAudiobook == null && !it.unpaired && sameEdition(book, it)
    }
}

/**
 * Whether [book] and [ebook] are the same book by their names, without a pair from the listener.
 */
public fun sameEditionByName(
  book: Book,
  ebook: Ebook,
): Boolean = sameEdition(book, ebook)

/**
 * [ebooks] with [ebook] paired with [audiobook], or with no audiobook if it's null. An audiobook
 * has one ebook, so the ebook it had before is no longer its ebook.
 */
public fun pairEditions(
  ebooks: List<Ebook>,
  ebook: Uri,
  audiobook: Book?,
): List<Ebook> {
  val unpaired = if (audiobook == null) null else unpairAudiobook(ebooks, audiobook)
  return (unpaired ?: ebooks).map {
    if (it.uri == ebook) {
      it.copy(pairedAudiobook = audiobook?.id?.value, unpaired = audiobook == null)
    } else {
      it
    }
  }
}

/** [ebooks] where none is the ebook of [audiobook] anymore, neither by a pair nor by its name. */
public fun unpairAudiobook(
  ebooks: List<Ebook>,
  audiobook: Book,
): List<Ebook> = ebooks.map {
  val paired =
    it.pairedAudiobook == audiobook.id.value ||
      (it.pairedAudiobook == null && !it.unpaired && sameEdition(audiobook, it))
  if (paired) it.copy(pairedAudiobook = null, unpaired = true) else it
}

private fun sameEdition(
  book: Book,
  ebook: Ebook,
): Boolean {
  // the author of an audiobook is often its narrator, so the same full title is enough
  val fullTitle = nameKey(book.name)
  if (fullTitle != null && fullTitle == nameKey(ebook.title)) return true
  if (!sameAuthor(book.author, ebook.shownAuthor)) return false
  val title = titleKey(book.name)
  if (title != null && title == titleKey(ebook.title)) return true
  if (oneTitleHoldsTheOther(book.name, ebook.title)) return true
  // audiobooks often carry the series and part as their name
  val series = book.seriesName?.let(::nameKey)
  val part = book.seriesPart
  return series != null &&
    part != null &&
    series == ebook.shownSeries?.let(::nameKey) &&
    part == ebook.shownPart?.trim()
}

// "The Hobbit: or There and Back Again (Unabridged)" and "Hobbit" are the same book
private fun titleKey(name: String): String? =
  nameKey(
    name
      .substringBefore(':')
      .substringBefore(" (")
      .substringBefore(" [")
      .trim()
      .replace(Articles, ""),
  )

/**
 * Names from folders and files carry more than the title, like "Jane Doe - Protocols", "Protocols -
 * A Thriller" or "01 Protocols (Book 1)". The title is in them as a run of whole words.
 */
private fun oneTitleHoldsTheOther(
  first: String,
  second: String,
): Boolean {
  val a = titleWords(first)
  val b = titleWords(second)
  val (shorter, longer) = if (a.size <= b.size) a to b else b to a
  if (shorter.isEmpty() || shorter.sumOf { it.length } < MIN_TITLE_LETTERS) return false
  return longer.windowed(shorter.size).any { it == shorter }
}

// a short title like "It" or "Dune" is in too many other names
private const val MIN_TITLE_LETTERS = 6

private fun titleWords(name: String): List<String> =
  name.split(Regex("[^\\p{L}\\p{N}']+")).mapNotNull { nameKey(it) }.filter { it !in TitleNoise }

private val TitleNoise =
  setOf("the", "a", "an", "unabridged", "abridged", "audiobook", "audio", "ebook", "epub")

private val Articles = Regex("^(the|a|an)\\s+", RegexOption.IGNORE_CASE)

// "Tolkien, J. R. R." and "J.R.R. Tolkien" share the last name
private fun sameAuthor(
  first: String?,
  second: String?,
): Boolean {
  val a = authorWords(first)
  val b = authorWords(second)
  return a.isEmpty() || b.isEmpty() || a.any { it in b }
}

private fun authorWords(author: String?): Set<String> =
  author
    .orEmpty()
    .split(Regex("[\\s,.;&]+"))
    .mapNotNull { nameKey(it) }
    .filter { it.length > 2 }
    .toSet()

/** The chapter and the time in it at [progress] of the whole book, from 0 to 1. */
public fun Book.positionAtFraction(progress: Float): Pair<ChapterId, Long> {
  var left = (duration * progress.coerceIn(0F, 1F).toDouble()).toLong()
  chapters.forEach { chapter ->
    if (left < chapter.duration) return chapter.id to left
    left -= chapter.duration
  }
  val last = chapters.last()
  return last.id to last.duration
}

/** How far into the book [Book.position] is, from 0 to 1. */
public val Book.playedFraction: Float
  get() = if (duration > 0) (position.toFloat() / duration).coerceIn(0F, 1F) else 0F

/**
 * A place in a book that the other edition of it can find: the chapter by its title, and how far
 * into it. Without a chapter of that title there, the part of the whole book.
 */
@Serializable
public data class EditionPlace(
  /** How far into the whole book, from 0 to 1. */
  val fraction: Float,
  val chapter: String? = null,
  /** How far into [chapter], from 0 to 1. */
  val inChapter: Float = 0F,
)

/**
 * The index of the chapter in [titles] that has the title of the chapter of this place. [starts]
 * are where the chapters start, from 0 to 1 of the whole book. Of chapters with the same title, the
 * one nearest to the place wins, and one far from it is likely another chapter.
 */
public fun EditionPlace.chapterIn(
  titles: List<String?>,
  starts: List<Float>,
): Int? {
  val chapter = chapter?.let(::ChapterTitle) ?: return null
  if (chapter.words.isEmpty()) return null
  return titles.indices
    .filter { index -> titles[index]?.let { chapter.sameAs(ChapterTitle(it)) } == true }
    .minByOrNull { abs(starts.getOrElse(it) { fraction } - fraction) }
    ?.takeIf { abs(starts.getOrElse(it) { fraction } - fraction) <= MAX_CHAPTER_DISTANCE }
}

// the front matter and the credits of an audiobook move the chapters by a few percent at most
private const val MAX_CHAPTER_DISTANCE = 0.2F

private class ChapterTitle(title: String) {

  val words: List<String> =
    title.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

  // "Chapter 3", "3" and "III" only name the chapter by its number
  private val number: Int? = words.firstNotNullOfOrNull { it.toIntOrNull() ?: romanNumber(it) }
  private val onlyNumber: Boolean = words.all {
    it in NumberWords || it.toIntOrNull() != null || romanNumber(it) != null
  }
  private val joined = words.filter { it !in NumberWords }.joinToString(" ")

  fun sameAs(other: ChapterTitle): Boolean {
    if (words == other.words) return true
    if (number != null && number == other.number && (onlyNumber || other.onlyNumber)) return true
    val shorter = minOf(joined, other.joined, compareBy { it.length })
    val longer = maxOf(joined, other.joined, compareBy { it.length })
    return shorter.length >= MIN_CONTAINED && longer.contains(shorter)
  }
}

private const val MIN_CONTAINED = 5

private val NumberWords =
  setOf(
    "chapter",
    "chap",
    "ch",
    "part",
    "track",
    "kapitel",
    "chapitre",
    "capitulo",
    "capítulo",
    "capitolo",
    "hoofdstuk",
    "rozdział",
    "глава",
  )

private fun romanNumber(word: String): Int? {
  if (word.isEmpty() || word.length > 7 || word.any { it !in "ivxlc" }) return null
  val values = word.map { mapOf('i' to 1, 'v' to 5, 'x' to 10, 'l' to 50, 'c' to 100).getValue(it) }
  return values.indices.sumOf { index ->
    val value = values[index]
    if (index + 1 < values.size && values[index + 1] > value) -value else value
  }
}

/** Where this book is: its chapter mark and the place in it. */
public fun Book.editionPlace(): EditionPlace {
  val mark = currentMark
  val length = (mark.endMs - mark.startMs).coerceAtLeast(1)
  return EditionPlace(
    fraction = playedFraction,
    chapter = mark.name?.takeIf { it.isNotBlank() },
    inChapter = ((content.positionInChapter - mark.startMs).toFloat() / length).coerceIn(0F, 1F),
  )
}

/** The chapter and the time in it at [place], from a chapter mark of its title if there is one. */
public fun Book.positionAt(place: EditionPlace): Pair<ChapterId, Long> {
  val marks = buildList {
    var start = 0L
    chapters.forEach { chapter ->
      chapter.chapterMarks.forEach { mark -> add(Triple(chapter, mark, start + mark.startMs)) }
      start += chapter.duration
    }
  }
  val total = duration.coerceAtLeast(1)
  val index =
    place.chapterIn(
      titles = marks.map { it.second.name },
      starts = marks.map { it.third.toFloat() / total },
    ) ?: return positionAtFraction(place.fraction)
  val (chapter, mark) = marks[index]
  val time =
    mark.startMs + ((mark.endMs - mark.startMs) * place.inChapter.coerceIn(0F, 1F)).toLong()
  return chapter.id to time.coerceIn(mark.startMs, mark.endMs - 1)
}
