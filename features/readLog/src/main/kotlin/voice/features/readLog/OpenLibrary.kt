package voice.features.readLog

import dev.zacsweers.metro.Inject
import java.io.IOException
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.coroutines.executeAsync
import voice.core.common.DispatcherProvider

internal data class OpenLibraryBook(
  val key: String,
  val title: String,
  val author: String?,
  val cover: String?,
  val year: Int?,
  val pages: Int?,
)

@Inject
internal class OpenLibrary(
  private val client: OkHttpClient,
  private val dispatcherProvider: DispatcherProvider,
) {

  /** Null when Open Library can't be reached. */
  suspend fun search(query: String): List<OpenLibraryBook>? {
    val url =
      "https://openlibrary.org/search.json"
        .toHttpUrl()
        .newBuilder()
        .addQueryParameter("q", query)
        .addQueryParameter("fields", SEARCH_FIELDS)
        .addQueryParameter("limit", "30")
        .build()
    return try {
      client.newCall(Request(url)).executeAsync().use { response ->
        if (!response.isSuccessful) return null
        parseSearch(withContext(dispatcherProvider.io) { response.body.string() })
      }
    } catch (_: IOException) {
      null
    } catch (_: SerializationException) {
      null
    }
  }
}

private const val SEARCH_FIELDS =
  "key,title,author_name,cover_i,first_publish_year,number_of_pages_median"

private val json = Json { ignoreUnknownKeys = true }

internal fun parseSearch(body: String): List<OpenLibraryBook> {
  return json.decodeFromString<SearchResult>(body).docs.mapNotNull { doc ->
    val title = doc.title?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
    OpenLibraryBook(
      key = doc.key,
      title = title,
      author = doc.authors.takeIf { it.isNotEmpty() }?.joinToString(", "),
      cover = doc.coverId?.let { "https://covers.openlibrary.org/b/id/$it-M.jpg" },
      year = doc.year,
      pages = doc.pages,
    )
  }
}

@Serializable private data class SearchResult(val docs: List<Doc> = emptyList())

@Serializable
private data class Doc(
  val key: String,
  val title: String? = null,
  @SerialName("author_name") val authors: List<String> = emptyList(),
  @SerialName("cover_i") val coverId: Long? = null,
  @SerialName("first_publish_year") val year: Int? = null,
  @SerialName("number_of_pages_median") val pages: Int? = null,
)
