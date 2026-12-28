package voice.features.reader

import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import voice.core.logging.api.Logger

// dictionaries and translators offer themselves for selected text, a web search is the fallback
internal fun lookUp(
  context: Context,
  text: String,
) {
  val processText =
    Intent(Intent.ACTION_PROCESS_TEXT)
      .setType("text/plain")
      .putExtra(Intent.EXTRA_PROCESS_TEXT, text)
      .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
  val webSearch = Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, text)
  for (intent in listOf(processText, webSearch)) {
    try {
      context.startActivity(intent)
      return
    } catch (e: ActivityNotFoundException) {
      Logger.d("No app to look up a word with ${intent.action}")
    } catch (_: SecurityException) {
      Logger.w("Android denied looking up a word with ${intent.action}")
    }
  }
}
