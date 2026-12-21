package voice.features.reader

import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

// PDFs only give their text from Android 15 on
internal val ReaderContent.searchable: Boolean
  get() = this is ReaderContent.Epub || Build.VERSION.SDK_INT >= 35

/** A match in the text of a PDF [page], which starts at [matchStart] in it. */
internal data class SearchResult(
  val page: Int,
  val matchStart: Int,
  val snippet: SearchSnippet,
)

internal suspend fun searchPdf(
  pageCount: Int,
  query: String,
  limit: Int = 500,
  text: suspend (page: Int) -> String,
): List<SearchResult> =
  withContext(Dispatchers.Default) {
    val results = mutableListOf<SearchResult>()
    if (query.isEmpty()) return@withContext results
    for (page in 0 until pageCount) {
      ensureActive()
      val pageText = text(page)
      var start = pageText.indexOf(query, ignoreCase = true)
      while (start != -1) {
        if (results.size == limit) return@withContext results
        val end = start + query.length
        results += SearchResult(page, start, snippet(pageText, start, end))
        start = pageText.indexOf(query, startIndex = end, ignoreCase = true)
      }
    }
    results
  }

private fun snippet(
  text: String,
  start: Int,
  end: Int,
): SearchSnippet {
  val from = (start - 40).coerceAtLeast(0)
  val to = (end + 80).coerceAtMost(text.length)
  val before = if (from > 0) "…" else ""
  val after = if (to < text.length) "…" else ""
  return SearchSnippet(
    text = before + text.substring(from, to).replace('\n', ' ') + after,
    matchStart = before.length + start - from,
    matchEnd = before.length + end - from,
  )
}
