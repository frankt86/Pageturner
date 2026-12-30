@file:OptIn(ExperimentalMaterial3Api::class)

package voice.features.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import voice.core.data.EbookPosition
import voice.core.strings.R as StringsR
import voice.core.ui.R as UiR
import voice.core.ui.bookText

internal enum class ContentsTab {
  Contents,
  Bookmarks,
  Highlights,
}

/** The bookmarks of a PDF, which has no chapters to list and no text to highlight. */
@Composable
internal fun PdfBookmarksSheet(
  // the size of the reader's controls
  scale: Float,
  pageCount: Int,
  bookmarks: List<EbookPosition>,
  onBookmarkClick: (EbookPosition) -> Unit,
  onBookmarkDelete: (EbookPosition) -> Unit,
  snackbarHostState: SnackbarHostState,
  onDismiss: () -> Unit,
) {
  MarksSheet(scale, snackbarHostState, onDismiss) {
    Text(
      text = tabTitle(ContentsTab.Bookmarks),
      style = MaterialTheme.typography.titleLarge,
      modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
    )
    if (bookmarks.isEmpty()) {
      EmptyMarks(stringResource(StringsR.string.reader_bookmarks_empty))
    } else {
      val deleteLabel = stringResource(StringsR.string.reader_bookmark_delete)
      LazyColumn {
        items(bookmarks) { bookmark ->
          MarkRow(
            title = stringResource(StringsR.string.reader_page, bookmark.section + 1, pageCount),
            text = null,
            deleteLabel = deleteLabel,
            onClick = { onBookmarkClick(bookmark) },
            onDelete = { onBookmarkDelete(bookmark) },
          )
        }
      }
    }
  }
}

/** A sheet of the reader that shows the messages about deleted marks under its content. */
@Composable
internal fun MarksSheet(
  scale: Float,
  snackbarHostState: SnackbarHostState,
  onDismiss: () -> Unit,
  content: @Composable () -> Unit,
) {
  ModalBottomSheet(onDismissRequest = onDismiss) {
    Column(Modifier.weight(1F, fill = false)) { ScaledControls(scale, content) }
    SnackbarHost(snackbarHostState)
  }
}

@Composable
internal fun tabTitle(tab: ContentsTab): String =
  stringResource(
    when (tab) {
      ContentsTab.Contents -> StringsR.string.reader_contents
      ContentsTab.Bookmarks -> StringsR.string.reader_bookmarks
      ContentsTab.Highlights -> StringsR.string.reader_highlights
    },
  )

@Composable
internal fun MarkRow(
  title: String,
  text: AnnotatedString?,
  deleteLabel: String,
  onClick: () -> Unit,
  onDelete: () -> Unit,
  note: String? = null,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clickable(onClick = onClick)
        .padding(start = 24.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1F)) {
      Text(
        text = title,
        style = MaterialTheme.typography.labelLarge.bookText(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (text != null) {
        Text(
          text = text,
          style = MaterialTheme.typography.bodyMedium.bookText(),
          maxLines = 3,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (note != null) {
        Text(
          text = note,
          style = MaterialTheme.typography.bodyMedium.bookText(),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 3,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.padding(top = 4.dp),
        )
      }
    }
    IconButton(onClick = onDelete) {
      Icon(painterResource(UiR.drawable.ic_delete), contentDescription = deleteLabel)
    }
  }
}

@Composable
internal fun EmptyMarks(text: String) {
  Text(
    text = text,
    style = MaterialTheme.typography.bodyLarge,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    textAlign = TextAlign.Center,
    modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp),
  )
}
