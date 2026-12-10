package voice.core.data

import android.net.Uri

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
  if (!sameAuthor(book.author, ebook.shownAuthor)) return false
  val title = titleKey(book.name)
  if (title != null && title == titleKey(ebook.title)) return true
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
