package voice.features.reader

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import voice.core.logging.api.Logger
import voice.core.strings.R as StringsR
import voice.core.ui.R as UiR

internal data class ExportedHighlight(
  val chapter: String?,
  val quote: String,
  val note: String?,
)

/** Markdown, which notes apps show well and which still reads well as plain text. */
internal fun highlightsText(
  title: String,
  highlights: List<ExportedHighlight>,
): String = buildString {
  append("# ").append(title.trim()).append('\n')
  var chapter: String? = null
  highlights.forEach { highlight ->
    if (!highlight.chapter.isNullOrBlank() && highlight.chapter != chapter) {
      chapter = highlight.chapter
      append("\n## ").append(highlight.chapter.trim()).append('\n')
    }
    append("\n> ").append(highlight.quote.trim().replace(Regex("\\s*\n\\s*"), " ")).append('\n')
    val note = highlight.note?.trim()
    if (!note.isNullOrEmpty()) {
      append('\n').append(note).append('\n')
    }
  }
}

@Composable
internal fun ShareHighlightsButton(
  title: String,
  highlights: () -> List<ExportedHighlight>,
) {
  val context = LocalContext.current
  TextButton(
    onClick = { context.share(title, highlightsText(title, highlights())) },
    modifier = Modifier.padding(horizontal = 12.dp),
  ) {
    Icon(
      painterResource(UiR.drawable.ic_share),
      contentDescription = null,
      modifier = Modifier.size(ButtonDefaults.IconSize),
    )
    Text(
      text = stringResource(StringsR.string.reader_highlights_share),
      modifier = Modifier.padding(start = ButtonDefaults.IconSpacing),
    )
  }
}

private fun Context.share(
  title: String,
  text: String,
) {
  val send =
    Intent(Intent.ACTION_SEND)
      .setType("text/plain")
      .putExtra(Intent.EXTRA_SUBJECT, title)
      .putExtra(Intent.EXTRA_TEXT, text)
  try {
    startActivity(Intent.createChooser(send, null))
  } catch (e: ActivityNotFoundException) {
    Logger.w(e, "No app takes the highlights")
  }
}
