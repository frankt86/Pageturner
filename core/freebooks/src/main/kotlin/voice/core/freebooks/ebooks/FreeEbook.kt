package voice.core.freebooks.ebooks

data class FreeEbook(
  val id: String,
  val title: String,
  val author: String?,
) {

  val coverUrl: String
    get() = gutenbergCoverUrl(id)

  // product: the sample of an ebook is the book online, as a sample to listen to is for audio
  val readOnlineUrl: String
    get() = "$GUTENBERG_URL/ebooks/$id.html.images"
}

data class FreeEbookPage(
  val books: List<FreeEbook>,
  val hasMore: Boolean,
)

data class FreeEbookDetail(
  val book: FreeEbook,
  val epubUrl: String,
  val coverUrl: String?,
  val description: String? = null,
  val size: Long? = null,
)

internal const val GUTENBERG_URL = "https://www.gutenberg.org"

// format: Gutenberg makes a cover for each book that has none of its own
internal fun gutenbergCoverUrl(id: String): String =
  "$GUTENBERG_URL/cache/epub/$id/pg$id.cover.medium.jpg"
