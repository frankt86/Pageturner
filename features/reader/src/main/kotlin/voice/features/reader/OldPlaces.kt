package voice.features.reader

import kotlin.math.abs
import org.readium.r2.shared.publication.Locator
import voice.core.data.Ebook
import voice.core.data.EbookFormat
import voice.core.data.EbookPosition
import voice.core.data.ReadiumHighlight

/**
 * Whether the book still has places from when the reader showed EPUBs as plain text and counted the
 * characters of each chapter.
 */
internal val Ebook.hasOldPlaces: Boolean
  get() =
    format != EbookFormat.Pdf && (hasOldPlace || bookmarks.isNotEmpty() || highlights.isNotEmpty())

/** Whether the place itself is one of the old ones. */
internal val Ebook.hasOldPlace: Boolean
  get() = format != EbookFormat.Pdf && position != EbookPosition()

/**
 * Turns the old places into Readium Locators, which find their spot by the text there. A mark whose
 * chapter isn't in the book stays as it is, so nothing gets lost.
 */
internal fun Ebook.withoutOldPlaces(
  text: BookText,
  positions: List<Locator>,
): Ebook {
  val newBookmarks = bookmarks.associateWith { text.locator(it, positions) }
  val newHighlights = highlights.associateWith { highlight ->
    text.locator(highlight.section, highlight.start, highlight.end, positions)
  }
  val savedPlace = readiumLocator?.toLocator()?.locations?.totalProgression
  // the plain text reader moved the progress along but not the locator
  val savedPlaceIsLatest = savedPlace != null && abs(savedPlace - progress) < 0.0001
  val oldPlace =
    position
      .takeIf { it != EbookPosition() && !savedPlaceIsLatest }
      ?.let {
        text.locator(it, positions)
      }
  return copy(
    position = EbookPosition(),
    readiumLocator = oldPlace?.toJsonString() ?: readiumLocator,
    bookmarks = bookmarks.filter { newBookmarks[it] == null },
    readiumBookmarks =
      merged(readiumBookmarks, newBookmarks.values.mapNotNull { it?.toJsonString() }) { it },
    highlights = highlights.filter { newHighlights[it] == null },
    readiumHighlights =
      merged(
        readiumHighlights,
        newHighlights.mapNotNull { (highlight, locator) ->
          locator?.let { ReadiumHighlight(it.toJsonString(), highlight.color, highlight.note) }
        },
      ) {
        it.locator
      },
  )
}

/** Both lists in the order of the book, without marks of the same text in the same file. */
private fun <T> merged(
  marks: List<T>,
  added: List<T>,
  locator: (T) -> String,
): List<T> {
  if (added.isEmpty()) return marks
  return (marks + added)
    .map { it to locator(it).toLocator() }
    .distinctBy { (mark, place) ->
      val quote = place?.text?.highlight?.replace(whitespace, " ")
      if (place == null || quote == null) mark
      else place.href to (quote to place.locations.position)
    }
    .sortedBy { (_, place) -> place?.locations?.totalProgression ?: 0.0 }
    .map { it.first }
}

private fun BookText.locator(
  place: EbookPosition,
  positions: List<Locator>,
): Locator? {
  val chapter = chapters.getOrNull(place.section) ?: return null
  var start = place.offset.coerceIn(0, chapter.length)
  while (start < chapter.length && chapter[start].isWhitespace()) start++
  val paragraphEnd = chapter.indexOf('\n', start).takeIf { it != -1 } ?: chapter.length
  return locator(place.section, start, minOf(start + PLACE_LENGTH, paragraphEnd), positions)
}

private fun BookText.locator(
  section: Int,
  start: Int,
  end: Int,
  positions: List<Locator>,
): Locator? {
  val chapter = chapters.getOrNull(section) ?: return null
  val path = paths[section]
  val inFile = positions.filter { it.href.path?.removePrefix("/") == path }
  if (inFile.isEmpty()) return null
  val from = start.coerceIn(0, chapter.length)
  val to = end.coerceIn(from, chapter.length)
  val progression = from.toDouble() / chapter.length.coerceAtLeast(1)
  val fileStart = inFile.first().locations.totalProgression ?: 0.0
  val fileEnd =
    positions.getOrNull(positions.indexOf(inFile.last()) + 1)?.locations?.totalProgression ?: 1.0
  val position = inFile.last {
    it == inFile.first() || (it.locations.progression ?: 0.0) <= progression
  }
  return position.copy(
    title = chapterTitles[section],
    locations =
      position.locations.copy(
        progression = progression,
        totalProgression = fileStart + progression * (fileEnd - fileStart),
      ),
    text =
      Locator.Text(
        before = chapter.quote(from - CONTEXT_LENGTH, from),
        highlight = chapter.quote(from, to),
        after = chapter.quote(to, to + CONTEXT_LENGTH),
      ),
  )
}

// the empty line between two paragraphs is only a line break in the book's own files
private fun String.quote(
  start: Int,
  end: Int,
): String? =
  substring(start.coerceAtLeast(0), end.coerceAtMost(length)).replace("\n\n", "\n").ifEmpty { null }

private const val PLACE_LENGTH = 60
private const val CONTEXT_LENGTH = 40
private val whitespace = Regex("\\s+")
