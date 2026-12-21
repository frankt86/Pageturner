package voice.core.data

public val Ebook.category: BookCategory
  get() =
    when {
      progress >= 0.99F -> BookCategory.FINISHED
      lastOpened == 0L -> BookCategory.NOT_STARTED
      else -> BookCategory.CURRENT
    }
