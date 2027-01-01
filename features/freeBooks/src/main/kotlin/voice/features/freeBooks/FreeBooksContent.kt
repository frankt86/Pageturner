@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package voice.features.freeBooks

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.RoundedPolygon
import coil3.compose.AsyncImage
import voice.core.strings.R as StringsR
import voice.core.ui.CheckBadge
import voice.core.ui.R as UiR
import voice.core.ui.ShapedIcon
import voice.core.ui.bookText

// mirror: the covers in the library, [voice.features.bookOverview.views.CoverShape]
internal val FreeBookCoverShape = RoundedCornerShape(percent = 12)

/**
 * The books on their own, or with [sources] everything in one grid: the sources, the [header] of
 * the free books and the books.
 */
@Composable
internal fun FreeBooksContent(
  content: FreeBooksContent,
  tab: FreeBooksTab,
  bottomBarHeight: Dp,
  sources: FreeBookSources?,
  onFeedClick: (String?) -> Unit,
  onCatalogClick: (String?) -> Unit,
  header: @Composable () -> Unit,
  onBookClick: (String) -> Unit,
  onRetry: () -> Unit,
  onLoadMore: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val bottomInset =
    maxOf(
      bottomBarHeight,
      WindowInsets.navigationBars
        .union(WindowInsets.ime)
        .asPaddingValues()
        .calculateBottomPadding(),
    )
  val padding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp + bottomInset)
  if (sources != null) {
    BookGrid(
      state = content as? FreeBooksContent.Books,
      contentPadding = padding,
      onBookClick = onBookClick,
      onLoadMore = onLoadMore,
      modifier = modifier,
    ) {
      savedSources(sources, onFeedClick = onFeedClick, onCatalogClick = onCatalogClick)
      fullRow(key = "catalog") { header() }
      if (content !is FreeBooksContent.Books) {
        fullRow(key = "status") { CatalogStatus(content, tab = tab, onRetry = onRetry) }
      }
    }
    return
  }
  AnimatedContent(
    targetState = content,
    modifier = modifier.fillMaxSize(),
    contentKey = { it::class },
    transitionSpec = { fadeIn() togetherWith fadeOut() },
  ) { state ->
    if (state is FreeBooksContent.Books) {
      BookGrid(
        state = state,
        contentPadding = padding,
        onBookClick = onBookClick,
        onLoadMore = onLoadMore,
      )
    } else {
      CatalogStatus(
        state = state,
        tab = tab,
        onRetry = onRetry,
        modifier =
          Modifier.padding(bottom = bottomInset)
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
      )
    }
  }
}

private fun LazyGridScope.fullRow(
  key: String,
  content: @Composable () -> Unit,
) {
  item(key = key, span = { GridItemSpan(maxLineSpan) }, contentType = key) { content() }
}

private fun LazyGridScope.savedSources(
  sources: FreeBookSources,
  onFeedClick: (String?) -> Unit,
  onCatalogClick: (String?) -> Unit,
) {
  when (sources) {
    FreeBookSources.None -> Unit
    is FreeBookSources.Feeds -> {
      if (sources.feeds.isNotEmpty()) {
        fullRow(key = "sources") { SourcesHeading() }
      }
      items(
        sources.feeds,
        key = { "feed/${it.id}" },
        span = { GridItemSpan(maxLineSpan) },
        contentType = { "source" },
      ) { feed ->
        val count =
          pluralStringResource(
            StringsR.plurals.library_search_browse_book_count,
            feed.bookCount,
            feed.bookCount,
          )
        SourceRow(
          title = feed.title,
          subtitle = listOfNotNull(feed.author, count).joinToString(" · "),
          icon = UiR.drawable.ic_rss_feed,
          onClick = { onFeedClick(feed.id) },
        )
      }
      fullRow(key = "addFeed") {
        MoreSourcesRow(
          title = stringResource(StringsR.string.rss_add),
          subtitle = null,
          icon = UiR.drawable.ic_rss_feed,
          trailingIcon = UiR.drawable.ic_add,
          onClick = { onFeedClick(null) },
        )
      }
    }
    is FreeBookSources.Catalogs -> {
      if (sources.catalogs.isNotEmpty()) {
        fullRow(key = "sources") { SourcesHeading() }
      }
      items(
        sources.catalogs,
        key = { "catalog/${it.id}" },
        span = { GridItemSpan(maxLineSpan) },
        contentType = { "source" },
      ) { catalog ->
        SourceRow(
          title = catalog.name,
          subtitle = null,
          icon = UiR.drawable.ic_library_books,
          onClick = { onCatalogClick(catalog.id) },
        )
      }
      fullRow(key = "allCatalogs") {
        MoreSourcesRow(
          title = stringResource(StringsR.string.opds_title),
          subtitle = stringResource(StringsR.string.settings_library_opds_summary),
          icon = UiR.drawable.ic_library_books,
          trailingIcon = UiR.drawable.ic_chevron_right,
          onClick = { onCatalogClick(null) },
        )
      }
    }
  }
}

@Composable
private fun SourcesHeading(modifier: Modifier = Modifier) {
  Text(
    text = stringResource(StringsR.string.audio_series_sources),
    style = MaterialTheme.typography.titleLarge,
    modifier = modifier.semantics { heading() },
  )
}

@Composable
private fun SourceRow(
  title: String,
  subtitle: String?,
  @DrawableRes icon: Int,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  ListItem(
    supportingContent = subtitle?.let { { Text(it) } },
    leadingContent = { Icon(painterResource(icon), contentDescription = null) },
    trailingContent = {
      Icon(painterResource(UiR.drawable.ic_chevron_right), contentDescription = null)
    },
    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    modifier =
      modifier.clip(MaterialTheme.shapes.large).clickable(role = Role.Button, onClick = onClick),
  ) {
    Text(title, style = MaterialTheme.typography.titleMedium)
  }
}

@Composable
private fun MoreSourcesRow(
  title: String,
  subtitle: String?,
  @DrawableRes icon: Int,
  @DrawableRes trailingIcon: Int,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  ListItem(
    supportingContent = subtitle?.let { { Text(it) } },
    leadingContent = { Icon(painterResource(icon), contentDescription = null) },
    trailingContent = { Icon(painterResource(trailingIcon), contentDescription = null) },
    colors =
      ListItemDefaults.colors(
        containerColor = MaterialTheme.colorScheme.primaryContainer,
        headlineColor = MaterialTheme.colorScheme.onPrimaryContainer,
        supportingColor = MaterialTheme.colorScheme.onPrimaryContainer,
        leadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
        trailingIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
      ),
    modifier =
      modifier.clip(MaterialTheme.shapes.large).clickable(role = Role.Button, onClick = onClick),
  ) {
    Text(title, style = MaterialTheme.typography.titleMedium)
  }
}

@Composable
private fun CatalogStatus(
  state: FreeBooksContent,
  tab: FreeBooksTab,
  onRetry: () -> Unit,
  modifier: Modifier = Modifier,
) {
  when (state) {
    FreeBooksContent.Loading ->
      Box(
        modifier = modifier.fillMaxWidth().padding(vertical = 32.dp),
        contentAlignment = Alignment.Center,
      ) {
        LoadingIndicator(Modifier.size(64.dp))
      }
    FreeBooksContent.Error ->
      Message(
        icon = UiR.drawable.ic_cloud_off,
        shape = MaterialShapes.SoftBurst,
        containerColor = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        text = stringResource(StringsR.string.free_books_error_message),
        modifier = modifier,
      ) {
        RetryButton(onRetry)
      }
    is FreeBooksContent.Empty ->
      Message(
        icon = UiR.drawable.ic_search_off,
        shape = MaterialShapes.Flower,
        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        text =
          stringResource(
            when (tab) {
              FreeBooksTab.Series -> StringsR.string.free_books_series_search_empty
              FreeBooksTab.Audiobooks -> StringsR.string.free_books_search_empty
              FreeBooksTab.Ebooks -> StringsR.string.free_books_ebooks_search_empty
            },
            state.search.ifEmpty { state.genre?.displayName().orEmpty() },
          ),
        modifier = modifier,
      )
    is FreeBooksContent.Books -> Unit
  }
}

@Composable
private fun BookGrid(
  state: FreeBooksContent.Books?,
  contentPadding: PaddingValues,
  onBookClick: (String) -> Unit,
  onLoadMore: () -> Unit,
  modifier: Modifier = Modifier,
  header: LazyGridScope.() -> Unit = {},
) {
  LazyVerticalGrid(
    columns = GridCells.Adaptive(minSize = 128.dp),
    modifier = modifier.fillMaxSize(),
    contentPadding = contentPadding,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    header()
    if (state == null) return@LazyVerticalGrid
    items(items = state.books, key = { "book/${it.identifier}" }, contentType = { "book" }) { book
      ->
      FreeBookTile(book = book, onClick = { onBookClick(book.identifier) })
    }
    if (state.more != FreeBooksContent.More.None) {
      fullRow(key = "more") {
        val currentOnLoadMore by rememberUpdatedState(onLoadMore)
        // ux: the next books load when the listener reaches the end, and again after each page
        LaunchedEffect(state.books.size, state.more) {
          if (state.more == FreeBooksContent.More.Available) currentOnLoadMore()
        }
        Box(
          modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
          contentAlignment = Alignment.Center,
        ) {
          if (state.more == FreeBooksContent.More.Failed) {
            RetryButton(onLoadMore)
          } else {
            LoadingIndicator()
          }
        }
      }
    }
  }
}

@Composable
private fun FreeBookTile(
  book: FreeBookViewState,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val inLibrary = stringResource(StringsR.string.free_books_in_library)
  Column(
    modifier =
      modifier
        .clip(MaterialTheme.shapes.largeIncreased)
        .clickable(role = Role.Button, onClick = onClick)
        .semantics(mergeDescendants = true) {
          if (book.inLibrary) stateDescription = inLibrary
        }
        .padding(4.dp),
  ) {
    Box {
      FreeBookCover(cover = book.cover, modifier = Modifier.fillMaxWidth().aspectRatio(1F))
      CheckBadge(
        visible = book.inLibrary,
        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
        outlineColor = MaterialTheme.colorScheme.surface,
      )
    }
    Spacer(Modifier.height(8.dp))
    Text(
      text = book.title,
      style = MaterialTheme.typography.titleSmallEmphasized.bookText(),
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )
    if (book.author != null) {
      Text(
        text = book.author,
        style = MaterialTheme.typography.labelMedium.bookText(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
internal fun FreeBookCover(
  cover: String,
  modifier: Modifier = Modifier,
) {
  val placeholder = ColorPainter(MaterialTheme.colorScheme.surfaceContainerHighest)
  AsyncImage(
    model = cover,
    contentDescription = null,
    contentScale = ContentScale.Crop,
    placeholder = placeholder,
    error = placeholder,
    fallback = placeholder,
    modifier =
      modifier
        .clip(FreeBookCoverShape)
        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
  )
}

@Composable
private fun Message(
  @DrawableRes icon: Int,
  shape: RoundedPolygon,
  containerColor: Color,
  contentColor: Color,
  text: String,
  modifier: Modifier = Modifier,
  action: (@Composable () -> Unit)? = null,
) {
  Column(
    modifier = modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 32.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    ShapedIcon(
      icon = icon,
      shape = shape,
      containerColor = containerColor,
      contentColor = contentColor,
      size = 112.dp,
    )
    Text(
      text = text,
      style = MaterialTheme.typography.bodyLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
    if (action != null) {
      action()
    }
  }
}

@Composable
internal fun RetryButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  FilledTonalButton(onClick = onClick, shapes = ButtonDefaults.shapes(), modifier = modifier) {
    Icon(
      painter = painterResource(UiR.drawable.ic_replay),
      contentDescription = null,
      modifier = Modifier.size(ButtonDefaults.IconSize),
    )
    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
    Text(stringResource(StringsR.string.free_books_error_retry))
  }
}
