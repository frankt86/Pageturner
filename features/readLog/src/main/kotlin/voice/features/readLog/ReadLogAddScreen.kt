@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package voice.features.readLog

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.uuid.Uuid
import voice.core.common.rootGraphAs
import voice.core.strings.R as StringsR
import voice.core.ui.CenteredContent
import voice.core.ui.R as UiR
import voice.core.ui.VoiceTheme
import voice.core.ui.bookText
import voice.core.ui.plus
import voice.core.ui.segmentedShape

@Composable
internal fun ReadLogAddScreen() {
  ReadLogAddScreen(remember { rootGraphAs<ReadLogGraph>().readLogAddViewModel })
}

@Composable
internal fun ReadLogAddScreen(viewModel: ReadLogAddViewModel) {
  val visit = rememberSaveable { Uuid.random().toString() }
  viewModel.onVisit(visit)
  LaunchedEffect(viewModel) { viewModel.receivePickedCovers() }
  ReadLogAddScreen(
    query = viewModel.query,
    search = viewModel.search,
    onQueryChange = viewModel::onQueryChange,
    onSearch = viewModel::onSearch,
    onResultClick = viewModel::onResultClick,
    onAddOwn = viewModel::onAddOwn,
    onBack = viewModel::onBack,
  )
  viewModel.editor?.let { book ->
    LogBookSheet(
      book = book,
      isNew = true,
      onChange = viewModel::onEditorChange,
      onSave = viewModel::onSave,
      onRemove = {},
      onDismiss = viewModel::onEditorDismiss,
      coverChoices = viewModel.coverChoices,
      onCoverClick = viewModel::onCoverClick,
      onCoverChoose = viewModel::onCoverChoose,
      onPhotoPicked = viewModel::onPhotoPicked,
      onCoverSearchClick = viewModel::onCoverSearchClick,
      onCoverDismiss = viewModel::onCoverDismiss,
    )
  }
}

@Composable
internal fun ReadLogAddScreen(
  query: String,
  search: BookSearch,
  onQueryChange: (String) -> Unit,
  onSearch: () -> Unit,
  onResultClick: (OpenLibraryBook) -> Unit,
  onAddOwn: () -> Unit,
  onBack: () -> Unit,
) {
  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text(stringResource(StringsR.string.read_log_add)) },
        navigationIcon = {
          val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
          IconButton(onClick = onBack) {
            Icon(
              modifier = Modifier.graphicsLayer { scaleX = if (rtl) -1F else 1F },
              painter = painterResource(UiR.drawable.ic_arrow_back),
              contentDescription = stringResource(StringsR.string.common_action_back),
            )
          }
        },
      )
    },
  ) { contentPadding ->
    CenteredContent(Modifier.fillMaxSize()) { horizontalPadding ->
      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding =
          contentPadding +
            PaddingValues(start = horizontalPadding, end = horizontalPadding, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        item(key = "query") {
          QueryField(query = query, onQueryChange = onQueryChange, onSearch = onSearch)
        }
        when (search) {
          BookSearch.Idle -> Unit
          BookSearch.Loading ->
            item(key = "loading") {
              Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                LoadingIndicator()
              }
            }
          BookSearch.Error ->
            item(key = "error") {
              Message(
                text = stringResource(StringsR.string.read_log_search_error),
                action = stringResource(StringsR.string.common_action_try_again),
                onAction = onSearch,
              )
            }
          is BookSearch.Results -> {
            if (search.books.isEmpty()) {
              item(key = "empty") {
                Text(
                  text = stringResource(StringsR.string.read_log_search_no_results),
                  style = MaterialTheme.typography.bodyLarge,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  textAlign = TextAlign.Center,
                  modifier = Modifier.fillMaxWidth().padding(24.dp),
                )
              }
            }
            itemsIndexed(search.books, key = { _, book -> book.key }) { index, book ->
              ResultRow(
                book = book,
                index = index,
                count = search.books.size,
                onClick = { onResultClick(book) },
              )
            }
          }
        }
        if (query.isNotBlank() && search !is BookSearch.Loading) {
          item(key = "addOwn") {
            Box(Modifier.fillMaxWidth().padding(top = 12.dp), contentAlignment = Alignment.Center) {
              TextButton(onClick = onAddOwn) {
                Text(
                  text = stringResource(StringsR.string.read_log_search_add_own, query.trim()),
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun QueryField(
  query: String,
  onQueryChange: (String) -> Unit,
  onSearch: () -> Unit,
) {
  val focusRequester = remember { FocusRequester() }
  LaunchedEffect(Unit) { focusRequester.requestFocus() }
  Column(Modifier.padding(bottom = 12.dp)) {
    OutlinedTextField(
      modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
      value = query,
      onValueChange = onQueryChange,
      singleLine = true,
      shape = MaterialTheme.shapes.large,
      leadingIcon = { Icon(painterResource(UiR.drawable.ic_search), contentDescription = null) },
      placeholder = { Text(stringResource(StringsR.string.read_log_search_hint)) },
      supportingText = { Text(stringResource(StringsR.string.read_log_search_attribution)) },
      keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
      keyboardActions = KeyboardActions(onSearch = { onSearch() }),
    )
  }
}

@Composable
private fun ResultRow(
  book: OpenLibraryBook,
  index: Int,
  count: Int,
  onClick: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val shape = segmentedShape(index, count)
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clip(shape)
        .background(colors.surfaceContainer, shape)
        .clickable(onClick = onClick)
        .padding(12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    BookCover(book.cover, Modifier.width(52.dp))
    Spacer(Modifier.width(16.dp))
    Column(Modifier.weight(1F)) {
      Text(
        text = book.title,
        style = MaterialTheme.typography.titleMedium.bookText(),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      book.author?.let { author ->
        Text(
          text = author,
          style = MaterialTheme.typography.bodyMedium.bookText(),
          color = colors.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      book.year?.let { year ->
        Spacer(Modifier.height(2.dp))
        Text(
          text = year.toString(),
          style = MaterialTheme.typography.bodySmall,
          color = colors.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun Message(
  text: String,
  action: String,
  onAction: () -> Unit,
) {
  Column(
    modifier = Modifier.fillMaxWidth().padding(24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.bodyLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(12.dp))
    OutlinedButton(onClick = onAction) { Text(action) }
  }
}

@Composable
@Preview
private fun ReadLogAddPreview() {
  VoiceTheme {
    ReadLogAddScreen(
      query = "harbor",
      search =
        BookSearch.Results(
          listOf(
            OpenLibraryBook(
              key = "/works/OL1W",
              title = "The Silent Harbor",
              author = "Mara Quill",
              cover = null,
              year = 2019,
              pages = 320,
            ),
          ),
        ),
      onQueryChange = {},
      onSearch = {},
      onResultClick = {},
      onAddOwn = {},
      onBack = {},
    )
  }
}
