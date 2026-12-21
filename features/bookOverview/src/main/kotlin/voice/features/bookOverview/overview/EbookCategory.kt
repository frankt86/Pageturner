package voice.features.bookOverview.overview

import voice.core.data.BookCategory
import voice.core.data.Ebook
import voice.core.data.EbookPosition

internal val BookCategory.ebookComparator: Comparator<Ebook>
  get() =
    when (this) {
      BookCategory.NOT_STARTED -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.title }
      BookCategory.CURRENT,
      BookCategory.FINISHED -> compareByDescending { it.lastOpened }
    }

internal val Ebook.category: BookCategory
  get() =
    when {
      progress >= 0.99F -> BookCategory.FINISHED
      lastOpened == 0L -> BookCategory.NOT_STARTED
      else -> BookCategory.CURRENT
    }

internal fun Ebook.withCategory(
  category: BookCategory,
  now: Long,
): Ebook =
  when (category) {
    BookCategory.NOT_STARTED -> fromStart(now).copy(lastOpened = 0)
    BookCategory.CURRENT ->
      when (this.category) {
        // a finished book starts over
        BookCategory.FINISHED -> fromStart(now).copy(lastOpened = now)
        BookCategory.NOT_STARTED -> copy(lastOpened = now, positionModified = now)
        BookCategory.CURRENT -> copy(lastOpened = now)
      }
    BookCategory.FINISHED -> copy(progress = 1F, lastOpened = now, positionModified = now)
  }

private fun Ebook.fromStart(now: Long): Ebook =
  copy(
    position = EbookPosition(),
    readiumLocator = null,
    progress = 0F,
    positionModified = now,
  )
