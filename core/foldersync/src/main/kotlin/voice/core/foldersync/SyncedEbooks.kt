package voice.core.foldersync

import kotlinx.serialization.Serializable
import voice.core.data.Ebook
import voice.core.data.EbookPosition
import voice.core.data.Highlight
import voice.core.data.ReadiumHighlight
import voice.core.data.sha256

/** format: Like [SyncedBook], where every field has its own time. */
@Serializable
internal data class SyncedEbook(
  val place: SyncedEbookPlace? = null,
  val name: SyncedText? = null,
  val author: SyncedText? = null,
  val series: SyncedText? = null,
  val part: SyncedText? = null,
  val hidden: SyncedFlag? = null,
  val audiobook: SyncedPair? = null,
  val marks: Map<String, SyncedMark> = emptyMap(),
)

/** format: [openedAt] is 0 for a book the listener marked as not started. */
@Serializable
internal data class SyncedEbookPlace(
  val position: EbookPosition = EbookPosition(),
  val readiumLocator: String? = null,
  val progress: Float = 0F,
  val openedAt: Long = 0,
  val movedAt: Long = 0,
)

/** format: [key] is the [voice.core.data.syncKey] of the audiobook. */
@Serializable
internal data class SyncedPair(
  val key: String?,
  val unpaired: Boolean,
  val changedAt: Long,
)

/** format: Has one of the four marks, or none when it was deleted. */
@Serializable
internal data class SyncedMark(
  val bookmark: EbookPosition? = null,
  val readiumBookmark: String? = null,
  val highlight: Highlight? = null,
  val readiumHighlight: ReadiumHighlight? = null,
  val deleted: Boolean = false,
  val changedAt: Long,
)

internal fun List<Ebook>.toSyncedEbook(
  own: SyncedEbook?,
  synced: Boolean,
  now: Long,
  audiobookKey: (String) -> String?,
): SyncedEbook {
  val read = read()
  return SyncedEbook(
    place = read.place(),
    name = syncedText(read.customName, read.name, own?.name, synced, now),
    author = syncedText(read.customAuthor, read.author, own?.author, synced, now),
    series = syncedText(read.customSeries, read.series, own?.series, synced, now),
    part = syncedText(read.customPart, read.seriesPart, own?.part, synced, now),
    hidden = syncedHidden(read.hidden, own?.hidden, synced, now),
    audiobook = read.syncedPair(own?.audiobook, synced, now, audiobookKey),
    marks = syncedMarks(own?.marks.orEmpty(), synced, now),
  )
}

internal fun SyncedEbook.withoutFilesNames(copies: List<Ebook>): SyncedEbook {
  val read = copies.read()
  return copy(
    name = name?.takeUnless { it.isFrom(read.name) },
    author = author?.takeUnless { it.isFrom(read.author) },
    series = series?.takeUnless { it.isFrom(read.series) },
    part = part?.takeUnless { it.isFrom(read.seriesPart) },
  )
}

private fun List<Ebook>.read(): Ebook =
  maxWith(compareBy<Ebook>({ it.positionModified }, { it.progress }))

private fun Ebook.place(): SyncedEbookPlace? {
  if (positionModified == 0L && lastOpened == 0L && progress == 0F) return null
  return SyncedEbookPlace(
    position = position,
    readiumLocator = readiumLocator,
    progress = progress,
    openedAt = lastOpened,
    movedAt = positionModified,
  )
}

private fun Ebook.syncedPair(
  own: SyncedPair?,
  synced: Boolean,
  now: Long,
  audiobookKey: (String) -> String?,
): SyncedPair? {
  val key = pairedAudiobook?.let {
    // guard: an audiobook that is missing for now, like on an SD card that's out, isn't an
    // unpairing
    audiobookKey(it) ?: return own
  }
  return when {
    own != null ->
      if (own.key == key && own.unpaired == unpaired) own else SyncedPair(key, unpaired, now)
    key == null && !unpaired -> null
    else -> SyncedPair(key, unpaired, changedAt = if (synced) now else 0)
  }
}

private fun List<Ebook>.syncedMarks(
  own: Map<String, SyncedMark>,
  synced: Boolean,
  now: Long,
): Map<String, SyncedMark> {
  val local = flatMap {
    it.marks()
  }
    .toMap()
    .mapValues { (id, mark) ->
      val known = own[id]
      when {
        known == null -> mark.copy(changedAt = if (synced) now else 0)
        known.sameAs(mark) -> known
        else -> mark.copy(changedAt = now)
      }
    }
  return local +
    (own - local.keys).mapValues { (_, mark) ->
      if (mark.deleted) mark else SyncedMark(deleted = true, changedAt = now)
    }
}

// format: marks have no id, so the same spot in the book is the same mark on every device
private fun Ebook.marks(): List<Pair<String, SyncedMark>> =
  bookmarks.map { it.markId() to SyncedMark(bookmark = it, changedAt = 0) } +
    readiumBookmarks.map {
      readiumBookmarkId(it) to SyncedMark(readiumBookmark = it, changedAt = 0)
    } +
    highlights.map { it.markId() to SyncedMark(highlight = it, changedAt = 0) } +
    readiumHighlights.map { it.markId() to SyncedMark(readiumHighlight = it, changedAt = 0) }

private fun EbookPosition.markId(): String = "bookmark/$section/$offset"

private fun Highlight.markId(): String = "highlight/$section/$start/$end"

private fun readiumBookmarkId(locator: String): String = "bookmark/${locator.sha256()}"

private fun ReadiumHighlight.markId(): String = "highlight/${locator.sha256()}"

private fun SyncedMark.sameAs(other: SyncedMark): Boolean =
  copy(changedAt = other.changedAt) == other

internal fun SyncedEbook.with(other: SyncedEbook): SyncedEbook =
  SyncedEbook(
    place = newer(place, other.place) { it.movedAt },
    name = newer(name, other.name) { it.changedAt },
    author = newer(author, other.author) { it.changedAt },
    series = newer(series, other.series) { it.changedAt },
    part = newer(part, other.part) { it.changedAt },
    hidden = newer(hidden, other.hidden) { it.changedAt },
    audiobook = newer(audiobook, other.audiobook) { it.changedAt },
    marks =
      marks +
        other.marks.filter { (id, mark) ->
          mark.changedAt > (marks[id]?.changedAt ?: Long.MIN_VALUE)
        },
  )

/** [before] is the book as the sync read it. What the listener changed since then stays. */
internal fun Ebook.takeOver(
  before: Ebook,
  mine: SyncedEbook,
  newest: SyncedEbook,
  audiobook: String?,
): Ebook {
  var ebook = this
  val place = newest.place
  // guard: the reader can turn a page here while the sync runs
  if (place != null && place != mine.place && place.movedAt >= positionModified) {
    ebook =
      ebook.copy(
        position = place.position,
        readiumLocator = place.readiumLocator,
        progress = place.progress,
        lastOpened =
          if (place.openedAt == 0L) 0 else maxOf(lastOpened, place.openedAt, place.movedAt),
        positionModified = place.movedAt,
      )
  }
  newest.name.changeFrom(mine.name, customName == before.customName) { value ->
    ebook = ebook.copy(customName = value.takeIf { it != name })
  }
  newest.author.changeFrom(mine.author, customAuthor == before.customAuthor) { value ->
    ebook = ebook.copy(customAuthor = value.takeIf { it != author })
  }
  newest.series.changeFrom(mine.series, customSeries == before.customSeries) { value ->
    ebook = ebook.copy(customSeries = value.takeIf { it != series })
  }
  newest.part.changeFrom(mine.part, customPart == before.customPart) { value ->
    ebook = ebook.copy(customPart = value.takeIf { it != seriesPart })
  }
  val hidden = newest.hidden
  if (hidden != null && hidden != mine.hidden && this.hidden == before.hidden) {
    ebook = ebook.copy(hidden = hidden.value)
  }
  val pair = newest.audiobook
  val samePair = pairedAudiobook == before.pairedAudiobook && unpaired == before.unpaired
  if (pair != null && pair != mine.audiobook && samePair) {
    ebook = ebook.copy(pairedAudiobook = audiobook, unpaired = pair.unpaired)
  }
  val marks = marks().toMap()
  val marksBefore = before.marks().toMap()
  return ebook.takeOverMarks(
    newest.marks.filter { (id, mark) ->
      mine.marks[id]?.sameAs(mark) != true && marks[id] == marksBefore[id]
    },
  )
}

private inline fun SyncedText?.changeFrom(
  mine: SyncedText?,
  unchanged: Boolean,
  action: (String?) -> Unit,
) {
  if (this != null && this != mine && unchanged) action(value)
}

private fun Ebook.takeOverMarks(changed: Map<String, SyncedMark>): Ebook {
  if (changed.isEmpty()) return this
  val marks = changed.values
  return copy(
    bookmarks =
      (bookmarks.filter { it.markId() !in changed } + marks.mapNotNull { it.bookmark }).sortedWith(
        compareBy<EbookPosition>({ it.section }, { it.offset }),
      ),
    readiumBookmarks =
      readiumBookmarks.filter { readiumBookmarkId(it) !in changed } +
        marks.mapNotNull { it.readiumBookmark },
    highlights =
      (highlights.filter { it.markId() !in changed } + marks.mapNotNull { it.highlight })
        .sortedWith(compareBy<Highlight>({ it.section }, { it.start })),
    readiumHighlights =
      readiumHighlights.filter { it.markId() !in changed } +
        marks.mapNotNull { it.readiumHighlight },
  )
}
