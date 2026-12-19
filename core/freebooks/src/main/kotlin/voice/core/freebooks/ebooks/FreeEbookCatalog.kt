package voice.core.freebooks.ebooks

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import voice.core.freebooks.FreeBookGenre
import voice.core.freebooks.FreeBookLanguage
import voice.core.logging.api.Logger
import voice.core.opds.feed.OpdsFeed
import voice.core.opds.feed.OpdsFormat
import voice.core.opds.feed.parseFeed

// format: Gutenberg sends 25 books on a page
internal const val GUTENBERG_PAGE_SIZE = 25

private val bookUrl = Regex("""/ebooks/(\d+)\.opds$""")
private val bookId = Regex("""(?:/ebooks/|gutenberg:)(\d+)(?:\D|$)""")

// product: the search goes to Gutenberg and doesn't use a shelf in the app, as Gutenberg has more
// than 75,000 books
@SingleIn(AppScope::class)
class FreeEbookCatalog
internal constructor(
  okHttpClient: OkHttpClient,
  private val baseUrl: String,
) {

  @Inject constructor(okHttpClient: OkHttpClient) : this(okHttpClient, GUTENBERG_URL)

  private val client: OkHttpClient by lazy {
    okHttpClient
      .newBuilder()
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(30, TimeUnit.SECONDS)
      .build()
  }

  suspend fun books(
    language: FreeBookLanguage,
    search: String = "",
    page: Int = 1,
    genre: FreeBookGenre? = null,
  ): FreeEbookPage? {
    val url =
      "$baseUrl/ebooks/search.opds/"
        .toHttpUrl()
        .newBuilder()
        .addQueryParameter("query", gutenbergQuery(language, search, genre))
        .addQueryParameter("sort_order", "downloads")
        .apply {
          if (page > 1) {
            addQueryParameter("start_index", ((page - 1) * GUTENBERG_PAGE_SIZE + 1).toString())
          }
        }
        .build()
        .toString()
    val feed = feed(url) ?: return null
    return FreeEbookPage(books = feed.books(), hasMore = feed.nextUrl != null)
  }

  suspend fun detail(book: FreeEbook): FreeEbookDetail? {
    val feed = feed("$baseUrl/ebooks/${book.id}.opds") ?: return null
    val publication =
      feed.publications.firstOrNull { it.preferredAcquisition?.format == OpdsFormat.Epub }
        ?: return null
    val epub = publication.preferredAcquisition ?: return null
    return FreeEbookDetail(
      book =
        book.copy(
          title = publication.title.ifBlank { book.title },
          author = publication.authors.joinToString(", ").ifEmpty { book.author },
        ),
      epubUrl = epub.url,
      coverUrl = publication.coverUrl ?: publication.thumbnailUrl,
      description = publication.summary?.takeIf { it.isNotBlank() },
      size = epub.length,
    )
  }

  private suspend fun feed(url: String): OpdsFeed? =
    withContext(Dispatchers.IO) {
      try {
        val request =
          Request.Builder()
            .url(url)
            .header("Accept", "application/atom+xml, application/xml;q=0.9, */*;q=0.8")
            .build()
        client.newCall(request).execute().use { response ->
          if (!response.isSuccessful) {
            Logger.w("Gutenberg answered with HTTP ${response.code}")
            return@withContext null
          }
          parseFeed(
            body = response.body.string(),
            url = response.request.url.toString(),
            contentType = response.header("Content-Type"),
          )
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: IOException) {
        Logger.d("Could not reach Gutenberg: ${e::class.simpleName}")
        null
      } catch (e: Exception) {
        // guard: a broken answer must show as an error, not take the app down
        Logger.w(e, "Could not read the answer of Gutenberg")
        null
      }
    }
}

// format: in a search result, each book links to its own feed, and the content holds the author.
// An entry with its files in the result is a book too.
internal fun OpdsFeed.books(): List<FreeEbook> {
  val linked = navigation.mapNotNull { entry ->
    val id = bookUrl.find(entry.url)?.groupValues?.get(1) ?: return@mapNotNull null
    FreeEbook(id = id, title = entry.title, author = entry.summary?.takeIf { it.isNotBlank() })
  }
  val withFiles = publications.mapNotNull { publication ->
    val id =
      (listOf(publication.id) + publication.acquisitions.map { it.url }).firstNotNullOfOrNull {
        bookId.find(it)?.groupValues?.get(1)
      } ?: return@mapNotNull null
    FreeEbook(
      id = id,
      title = publication.title,
      author = publication.authors.joinToString(", ").ifEmpty { null },
    )
  }
  return (linked + withFiles).distinctBy { it.id }
}

// format: Gutenberg takes "l." for the language and "s." for a word of the subject in the terms
internal fun gutenbergQuery(
  language: FreeBookLanguage,
  search: String,
  genre: FreeBookGenre?,
): String =
  (listOf("l.${language.code}") + genre?.gutenbergSubjects.orEmpty() + search.trim())
    .filter { it.isNotEmpty() }
    .joinToString(" ")

private val FreeBookGenre.gutenbergSubjects: List<String>
  get() =
    when (this) {
      FreeBookGenre.Mystery -> listOf("s.detective")
      FreeBookGenre.Adventure -> listOf("s.adventure")
      FreeBookGenre.Romance -> listOf("s.love")
      FreeBookGenre.Children -> listOf("s.juvenile")
      FreeBookGenre.ScienceFiction -> listOf("s.science", "s.fiction")
      FreeBookGenre.Horror -> listOf("s.horror")
      FreeBookGenre.Humor -> listOf("s.humorous")
    }
