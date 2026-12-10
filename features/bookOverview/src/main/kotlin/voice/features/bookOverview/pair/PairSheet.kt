package voice.features.bookOverview.pair

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetValue.Expanded
import androidx.compose.material3.SheetValue.Hidden
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import voice.core.data.BookId
import voice.core.strings.R as StringsR
import voice.core.ui.R as UiR
import voice.core.ui.rememberCoverThumbnailRequest
import voice.features.bookOverview.views.CoverShape

@Composable
internal fun PairSheet(
  state: PairState,
  onPick: (BookId?) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState =
    rememberBottomSheetState(
      initialValue = Hidden,
      enabledValues = setOf(Hidden, Expanded),
    )
  val scope = rememberCoroutineScope()
  // the first choice wins, so taps while the sheet slides away can't pick a second book
  var closing by remember { mutableStateOf(false) }
  fun pick(id: BookId?) {
    if (closing) return
    closing = true
    scope.launch {
      try {
        sheetState.hide()
      } finally {
        onPick(id)
      }
    }
  }
  ModalBottomSheet(
    onDismissRequest = { if (!closing) onDismiss() },
    sheetState = sheetState,
  ) {
    PairContent(state = state, onPick = ::pick)
  }
}

@Composable
private fun PairContent(
  state: PairState,
  onPick: (BookId?) -> Unit,
) {
  var query by rememberSaveable { mutableStateOf("") }
  val shown = remember(state.candidates, query) { state.candidates.filter { it.matches(query) } }
  Column {
    Text(
      text = stringResource(state.title),
      style = MaterialTheme.typography.titleLarge,
      modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
    )
    if (state.candidates.size > SEARCH_FROM) {
      OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        singleLine = true,
        placeholder = { Text(stringResource(StringsR.string.library_search_hint)) },
        leadingIcon = { Icon(painterResource(UiR.drawable.ic_search), contentDescription = null) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
      )
    }
    LazyColumn(modifier = Modifier.fillMaxWidth()) {
      item(key = "none") {
        PairRow(
          selected = state.paired == null,
          onClick = { onPick(null) },
          headline = stringResource(StringsR.string.book_pair_none),
          leading = {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
              Icon(painterResource(UiR.drawable.ic_close), contentDescription = null)
            }
          },
        )
      }
      if (state.candidates.isEmpty()) {
        item(key = "empty") {
          Text(
            text = stringResource(StringsR.string.book_pair_empty),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
          )
        }
      }
      items(shown, key = { it.id.value }) { candidate ->
        PairRow(
          selected = candidate.id == state.paired,
          onClick = { onPick(candidate.id) },
          headline = candidate.name,
          supporting = candidate.author,
          leading = {
            // not the library's cover, which would fly over to this sheet
            AsyncImage(
              model = rememberCoverThumbnailRequest(candidate.cover),
              placeholder = ColorPainter(MaterialTheme.colorScheme.surfaceContainerHighest),
              error = painterResource(UiR.drawable.album_art),
              contentScale = ContentScale.Crop,
              contentDescription = null,
              modifier = Modifier.size(48.dp).clip(CoverShape),
            )
          },
        )
      }
    }
  }
}

@Composable
private fun PairRow(
  selected: Boolean,
  onClick: () -> Unit,
  headline: String,
  leading: @Composable () -> Unit,
  supporting: String? = null,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .heightIn(min = 72.dp)
        .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
        .padding(horizontal = 16.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    leading()
    Spacer(Modifier.width(16.dp))
    Column(Modifier.weight(1F)) {
      Text(
        text = headline,
        style = MaterialTheme.typography.bodyLarge,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      if (supporting != null) {
        Text(
          text = supporting,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    Spacer(Modifier.width(16.dp))
    RadioButton(selected = selected, onClick = null)
  }
}

// a few books are quicker to find by looking
private const val SEARCH_FROM = 6
