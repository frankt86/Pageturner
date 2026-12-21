package voice.features.reader

import kotlin.math.roundToInt
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import voice.core.data.EbookPosition
import voice.core.opds.komga.RemotePlace
import voice.core.opds.komga.isSamePlaceAs

/** The page of a PDF. A server that doesn't name one counts the whole book. */
internal fun RemotePlace.pdfPosition(pageCount: Int): EbookPosition {
  val lastPage = (pageCount - 1).coerceAtLeast(0)
  return EbookPosition(
    section = (page ?: (totalProgression * lastPage).roundToInt()).coerceIn(0, lastPage),
  )
}

/** The place in the file the server names, when the book has that file. */
internal fun Publication.locatorAt(place: RemotePlace): Locator? {
  val href = place.href ?: return null
  val link = readingOrder.firstOrNull { it.url().path?.removePrefix("/") == href } ?: return null
  return locatorFromLink(link)
    ?.copyWithLocations(
      progression = place.progression ?: 0.0,
      totalProgression = place.totalProgression,
    )
}

internal fun Locator.isSamePlaceAs(other: Locator): Boolean =
  href.removeFragment() == other.href.removeFragment() &&
    locations.progression == other.locations.progression

/**
 * Whether [shown] is only the start of the page that [target] is on. Pages start elsewhere on every
 * screen, so a place from another device is mostly in the middle of a page here.
 */
internal fun isPageOf(
  target: Locator?,
  shown: Locator,
): Boolean {
  target ?: return true
  return target.href.removeFragment() == shown.href.removeFragment() &&
    (shown.locations.progression ?: 0.0) <= (target.locations.progression ?: 0.0) + ROUNDING
}

private const val ROUNDING = 0.0001

/** What to do with a newer place from the server, which comes in after the book shows. */
internal enum class RemotePlaceAction {
  /** The reader moved on here, which is newer now. */
  Ignore,

  /** The same page, only noted as in step with the server. */
  Note,

  /** Go there, the reader hasn't turned a page yet. */
  Jump,

  /** The reader turned a page already, so the book stays and opens there the next time. */
  KeepForNextTime,
}

internal fun remotePlaceAction(
  place: RemotePlace,
  progressAtOpen: Float,
  turnedPage: Boolean,
): RemotePlaceAction =
  when {
    place.isSamePlaceAs(progressAtOpen) ->
      if (turnedPage) RemotePlaceAction.Ignore else RemotePlaceAction.Note
    turnedPage -> RemotePlaceAction.KeepForNextTime
    else -> RemotePlaceAction.Jump
  }
