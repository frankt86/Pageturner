@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.retain.retain
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import voice.core.common.rootGraphAs
import voice.core.strings.R as StringsR
import voice.core.ui.CenteredContent
import voice.core.ui.R as UiR
import voice.core.ui.ShapedIcon
import voice.core.ui.VoiceTheme
import voice.core.ui.bookText
import voice.core.ui.plus
import voice.core.ui.segmentedShape
import voice.navigation.Destination
import voice.navigation.NavEntryProvider

@ContributesTo(AppScope::class)
interface ReadLogGraph {
  val readLogViewModel: ReadLogViewModel
  val readLogAddViewModel: ReadLogAddViewModel
}

@BindingContainer
@ContributesTo(AppScope::class)
object ReadLogProvider {

  @Provides
  @IntoSet
  fun readLogNavEntryProvider(): NavEntryProvider<*> =
    NavEntryProvider<Destination.ReadLog> { key -> NavEntry(key) { ReadLogScreen() } }

  @Provides
  @IntoSet
  fun readLogAddNavEntryProvider(): NavEntryProvider<*> =
    NavEntryProvider<Destination.ReadLogAdd> { key -> NavEntry(key) { ReadLogAddScreen() } }
}

@Composable
private fun ReadLogScreen() {
  val viewModel = retain { rootGraphAs<ReadLogGraph>().readLogViewModel }
  ReadLogScreen(
    viewState = viewModel.viewState(),
    shelf = viewModel.shelf,
    onShelfChange = viewModel::onShelfChange,
    filter = viewModel.filter,
    onFilterChange = viewModel::onFilterChange,
    onBack = viewModel::onBack,
    onAdd = viewModel::onAdd,
    onBookClick = viewModel::onBookClick,
  )
  viewModel.editor?.let { book ->
    LogBookSheet(
      book = book,
      isNew = false,
      onChange = viewModel::onEditorChange,
      onSave = viewModel::onSave,
      onRemove = viewModel::onRemove,
      onDismiss = viewModel::onEditorDismiss,
      coverChoices = viewModel.coverChoices,
      onCoverClick = viewModel::onCoverClick,
      onCoverChoose = viewModel::onCoverChoose,
      onPhotoPicked = viewModel::onPhotoPicked,
      onCoverDismiss = viewModel::onCoverDismiss,
    )
  }
}

@Composable
internal fun ReadLogScreen(
  viewState: ReadLogViewState?,
  shelf: Shelf,
  onShelfChange: (Shelf) -> Unit,
  filter: ReadLogFilter,
  onFilterChange: (ReadLogFilter) -> Unit,
  onBack: () -> Unit,
  onAdd: () -> Unit,
  onBookClick: (String) -> Unit,
) {
  val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
  Scaffold(
    modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
    topBar = {
      LargeFlexibleTopAppBar(
        title = { Text(stringResource(StringsR.string.read_log_title)) },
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
        scrollBehavior = scrollBehavior,
      )
    },
    floatingActionButton = {
      val text = stringResource(StringsR.string.read_log_add)
      ExtendedFloatingActionButton(
        text = { Text(text) },
        // the text alone doesn't reach accessibility services
        icon = { Icon(painterResource(UiR.drawable.ic_add), contentDescription = text) },
        onClick = onAdd,
      )
    },
  ) { contentPadding ->
    when {
      viewState == null -> Unit
      !viewState.hasBooks -> EmptyReadLog(Modifier.padding(contentPadding))
      else ->
        CenteredContent(Modifier.fillMaxSize()) { horizontalPadding ->
          LazyColumn(
            modifier = Modifier.fillMaxSize(),
            // leaves room to scroll the last book out from under the add button
            contentPadding =
              contentPadding +
                PaddingValues(
                  start = horizontalPadding,
                  end = horizontalPadding,
                  top = 8.dp,
                  bottom = 96.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(2.dp),
          ) {
            item(key = "summary") {
              Summary(
                finishedThisYear = viewState.finishedThisYear,
                shelf = shelf,
                onShelfChange = onShelfChange,
                filter = filter,
                onFilterChange = onFilterChange,
              )
            }
            if (viewState.sections.isEmpty()) {
              item(key = "emptyShelf") {
                Text(
                  text = stringResource(StringsR.string.read_log_shelf_empty),
                  style = MaterialTheme.typography.bodyLarge,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  textAlign = TextAlign.Center,
                  modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                )
              }
            }
            viewState.sections.forEach { section ->
              val title = section.title
              val key =
                when (title) {
                  is SectionTitle.Year -> "year${title.year}"
                  SectionTitle.NoDate -> "noDate"
                  null -> "section"
                }
              item(key = key, contentType = "header") {
                if (title == null) {
                  Spacer(Modifier.height(16.dp))
                } else {
                  Text(
                    text =
                      when (title) {
                        is SectionTitle.Year -> title.year.toString()
                        SectionTitle.NoDate -> stringResource(StringsR.string.read_log_no_date)
                      },
                    style = MaterialTheme.typography.titleLargeEmphasized,
                    modifier =
                      Modifier.padding(start = 4.dp, top = 20.dp, bottom = 10.dp).semantics {
                        heading()
                      },
                  )
                }
              }
              itemsIndexed(section.books, key = { _, book -> book.id }) { index, book ->
                LogBookRow(
                  book = book,
                  index = index,
                  count = section.books.size,
                  onClick = { onBookClick(book.id) },
                )
              }
            }
          }
        }
    }
  }
}

@Composable
private fun Summary(
  finishedThisYear: Int?,
  shelf: Shelf,
  onShelfChange: (Shelf) -> Unit,
  filter: ReadLogFilter,
  onFilterChange: (ReadLogFilter) -> Unit,
) {
  Column(Modifier.padding(start = 4.dp)) {
    ConnectedChoice(
      options = Shelf.entries,
      selected = shelf,
      label = { it.label },
      onSelect = onShelfChange,
    )
    Spacer(Modifier.height(12.dp))
    if (finishedThisYear != null) {
      Text(
        text =
          pluralStringResource(
            StringsR.plurals.read_log_this_year,
            finishedThisYear,
            finishedThisYear,
          ),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(Modifier.height(8.dp))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      ReadLogFilter.entries.forEach { option ->
        FilterChip(
          selected = option == filter,
          onClick = { onFilterChange(option) },
          label = { Text(stringResource(option.label)) },
        )
      }
    }
  }
}

private val ReadLogFilter.label: Int
  get() =
    when (this) {
      ReadLogFilter.All -> StringsR.string.read_log_filter_all
      ReadLogFilter.Read -> StringsR.string.read_log_filter_read
      ReadLogFilter.Listened -> StringsR.string.read_log_filter_listened
    }

@Composable
private fun LogBookRow(
  book: LogBook,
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
      Spacer(Modifier.height(4.dp))
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          painter = painterResource(book.format.icon),
          contentDescription = stringResource(book.format.label),
          tint = colors.onSurfaceVariant,
          modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        val finishedAt = book.finishedAt
        if (book.shelf == Shelf.Finished && finishedAt != null) {
          Text(
            text = stringResource(StringsR.string.read_log_finished_on, formatDate(finishedAt)),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1F, fill = false),
          )
        }
        if (book.rating > 0) {
          Spacer(Modifier.width(8.dp))
          Icon(
            painter = painterResource(UiR.drawable.ic_star),
            contentDescription =
              pluralStringResource(StringsR.plurals.read_log_rating, book.rating, book.rating),
            tint = colors.primary,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = book.rating.toString(),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(start = 2.dp).clearAndSetSemantics {},
          )
        }
      }
    }
  }
}

private val ReadFormat.icon: Int
  get() =
    when (this) {
      ReadFormat.Ebook -> UiR.drawable.ic_book
      ReadFormat.Print -> UiR.drawable.ic_library_books
      ReadFormat.Audiobook -> UiR.drawable.ic_headphones
    }

@Composable
private fun EmptyReadLog(modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  Box(
    modifier = modifier.fillMaxSize().padding(horizontal = 32.dp),
    contentAlignment = Alignment.Center,
  ) {
    Column(
      modifier = Modifier.widthIn(max = 420.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      ShapedIcon(
        icon = UiR.drawable.ic_history,
        shape = MaterialShapes.Cookie9Sided,
        containerColor = colors.secondaryContainer,
        contentColor = colors.onSecondaryContainer,
        size = 96.dp,
      )
      Spacer(Modifier.height(24.dp))
      Text(
        text = stringResource(StringsR.string.read_log_empty_title),
        style = MaterialTheme.typography.headlineSmallEmphasized,
        textAlign = TextAlign.Center,
      )
      Spacer(Modifier.height(8.dp))
      Text(
        text = stringResource(StringsR.string.read_log_empty_message),
        style = MaterialTheme.typography.bodyLarge,
        color = colors.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
      // keeps the text clear of the add button
      Spacer(Modifier.height(72.dp))
    }
  }
}

@Composable
@Preview
private fun ReadLogPreview() {
  VoiceTheme {
    ReadLogScreen(
      viewState =
        ReadLogViewState(
          hasBooks = true,
          finishedThisYear = 2,
          sections =
            listOf(
              ReadLogSection(
                title = SectionTitle.Year(2026),
                books =
                  listOf(
                    LogBook(
                      id = "1",
                      title = "The Silent Harbor",
                      author = "Mara Quill",
                      format = ReadFormat.Audiobook,
                      finishedAt = 1_780_000_000_000,
                      rating = 4,
                    ),
                    LogBook(
                      id = "2",
                      title = "Lanterns over the Marsh",
                      author = "Jonah Reede",
                      format = ReadFormat.Ebook,
                      finishedAt = 1_770_000_000_000,
                    ),
                  ),
              ),
            ),
        ),
      shelf = Shelf.Finished,
      onShelfChange = {},
      filter = ReadLogFilter.All,
      onFilterChange = {},
      onBack = {},
      onAdd = {},
      onBookClick = {},
    )
  }
}

@Composable
@Preview
private fun EmptyReadLogPreview() {
  VoiceTheme {
    ReadLogScreen(
      viewState = ReadLogViewState(hasBooks = false, finishedThisYear = 0, sections = emptyList()),
      shelf = Shelf.Finished,
      onShelfChange = {},
      filter = ReadLogFilter.All,
      onFilterChange = {},
      onBack = {},
      onAdd = {},
      onBookClick = {},
    )
  }
}
