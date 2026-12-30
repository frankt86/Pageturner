@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package voice.features.reader

import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigation3.runtime.NavEntry
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import org.readium.r2.shared.publication.Locator
import voice.core.common.rootGraphAs
import voice.core.data.DoubleTapAction
import voice.core.data.EditionPlace
import voice.core.data.HighlightColor
import voice.core.data.MouseWheel
import voice.core.data.ProgressVisibility
import voice.core.data.ReaderAction
import voice.core.data.ReaderHeader
import voice.core.data.ReaderOrientation
import voice.core.data.ReaderSettings
import voice.core.data.ReadingMode
import voice.core.data.ScreenAwake
import voice.core.data.TapAction
import voice.core.strings.R as StringsR
import voice.core.ui.R as UiR
import voice.core.ui.bookText
import voice.navigation.Destination
import voice.navigation.NavEntryProvider

@ContributesTo(AppScope::class)
interface ReaderGraph {
  val readerViewModelFactory: ReaderViewModel.Factory
}

@BindingContainer
@ContributesTo(AppScope::class)
object ReaderProvider {

  @Provides
  @IntoSet
  fun readerNavEntryProvider(): NavEntryProvider<*> =
    NavEntryProvider<Destination.Reader> { key ->
      NavEntry(key) {
        ReaderScreen(uri = key.uri, start = key.start)
      }
    }
}

@Composable
internal fun ReaderScreen(
  uri: Uri,
  start: EditionPlace?,
) {
  val viewModel =
    retain(uri.toString()) {
      rootGraphAs<ReaderGraph>().readerViewModelFactory.create(uri, start)
    }
  val activity = LocalActivity.current
  val context = LocalContext.current
  DisposableEffect(viewModel) {
    onDispose {
      if (activity?.isChangingConfigurations != true) {
        viewModel.close()
      }
    }
  }
  LifecycleResumeEffect(viewModel) {
    viewModel.onResume()
    onPauseOrDispose { viewModel.onPause() }
  }
  val snackbarHostState = remember { SnackbarHostState() }
  val unavailableMessage = stringResource(StringsR.string.reader_voice_natural_unavailable)
  val nothingToReadMessage = stringResource(StringsR.string.reader_nothing_to_read_aloud)
  val movedToRemotePlaceMessage = stringResource(StringsR.string.reader_moved_to_remote_place)
  val movedToSyncedPlaceMessage = stringResource(StringsR.string.reader_moved_to_synced_place)
  val undoLabel = stringResource(StringsR.string.common_action_undo)
  LaunchedEffect(viewModel) {
    // order: the undo belongs to the last move, so its message replaces an earlier one
    viewModel.messages.collectLatest { message ->
      val moved =
        message == ReaderMessage.MovedToRemotePlace || message == ReaderMessage.MovedToSyncedPlace
      val undo = undoLabel.takeIf { moved && viewModel.canUndoMove }
      val result =
        snackbarHostState.showSnackbar(
          message =
            when (message) {
              ReaderMessage.ReadAloudUnavailable -> unavailableMessage
              ReaderMessage.NothingToReadAloud -> nothingToReadMessage
              ReaderMessage.MovedToRemotePlace -> movedToRemotePlaceMessage
              ReaderMessage.MovedToSyncedPlace -> movedToSyncedPlaceMessage
            },
          actionLabel = undo,
          duration = if (undo != null) SnackbarDuration.Long else SnackbarDuration.Short,
        )
      if (result == SnackbarResult.ActionPerformed) viewModel.onUndoMoveClick()
    }
  }
  val bookmarkDeletedMessage = stringResource(StringsR.string.bookmark_deleted)
  val highlightDeletedMessage = stringResource(StringsR.string.reader_highlight_deleted)
  LaunchedEffect(viewModel) {
    viewModel.deletedMarks.collect { deleted ->
      val result =
        snackbarHostState.showSnackbar(
          message = if (deleted.highlights) highlightDeletedMessage else bookmarkDeletedMessage,
          actionLabel = undoLabel,
          duration = SnackbarDuration.Short,
        )
      if (result == SnackbarResult.ActionPerformed) deleted.restore()
    }
  }
  val state = viewModel.state()
  val loaded = state as? ReaderState.Loaded
  val settings = loaded?.settings ?: ReaderSettings()
  var sheet by rememberSaveable { mutableStateOf<ReaderSheet?>(null) }
  // the bars show when the book opens and get out of the way once reading starts
  var barsVisible by rememberSaveable { mutableStateOf(true) }
  var visiblePages by remember { mutableStateOf(emptyList<Int>()) }
  val readiumJumps = remember { MutableSharedFlow<Locator>(extraBufferCapacity = 1) }
  val readiumJump = { locator: Locator ->
    viewModel.onReadiumJump()
    val _ = readiumJumps.tryEmit(locator)
  }
  LaunchedEffect(viewModel) {
    viewModel.readiumJumps.collect { readiumJump(it) }
  }
  var editedHighlight by remember { mutableStateOf<LocatedHighlight?>(null) }
  // each request turns a page or scrolls a screen, forward for a positive step
  val turnRequests = remember { MutableSharedFlow<Int>(extraBufferCapacity = 1) }
  val turn =
    remember(turnRequests) {
      { step: Int ->
        val _ = turnRequests.tryEmit(step)
      }
    }
  // automatic scrolling or page turns, which wait while the bars, a sheet, a selection or reading
  // aloud are on
  var autoRunning by rememberSaveable { mutableStateOf(false) }
  val scrollMode = settings.readingMode == ReadingMode.Scroll
  val autoPaused =
    barsVisible || sheet != null || editedHighlight != null || loaded?.readingAloud == true
  val autoScrollSpeed =
    loaded?.settings?.autoScrollSpeed?.takeIf { autoRunning && scrollMode && !autoPaused }
  val autoTurnSeconds =
    loaded?.settings?.autoTurnSeconds?.takeIf { autoRunning && !scrollMode && !autoPaused }
  // any turn, also one by hand, starts the wait anew
  val place: Any? = loaded?.readium?.locator ?: loaded?.position
  LaunchedEffect(autoTurnSeconds, place) {
    if (autoTurnSeconds == null) return@LaunchedEffect
    delay(autoTurnSeconds.seconds)
    turn(1)
  }
  val touches = remember { mutableIntStateOf(0) }
  val onTouch = remember { { touches.intValue += 1 } }
  KeepScreenOn(
    mode = settings.screenAwake,
    idleMinutes = settings.screenAwakeMinutes,
    autoRunning = autoRunning,
    touches = { touches.intValue },
    place = place,
  )
  ReaderWindow(
    immersive = !barsVisible && loaded != null,
    brightness = loaded?.settings?.brightness,
    orientation = loaded?.settings?.orientation ?: ReaderOrientation.Auto,
  )
  val readAloudControls: @Composable () -> Unit = {
    if (loaded?.readAloudOpen == true) {
      ReadAloudControls(
        playing = loaded.readingAloud,
        onPlayPauseClick = {
          if (loaded.readingAloud) viewModel.onReadAloudPauseClick()
          else viewModel.onStartReadingClick()
        },
        onSkipClick = viewModel::onReadAloudSkip,
        onCloseClick = viewModel::onReadAloudCloseClick,
      )
    }
  }
  val turnPage = { page: Int, progress: Float ->
    barsVisible = false
    viewModel.onPageTurned(page, progress)
  }
  val readium = loaded?.readium
  val bookmark = {
    if (readium != null) viewModel.onReadiumBookmarkClick()
    else viewModel.onBookmarkClick(visiblePages)
  }
  val scope = rememberCoroutineScope()
  val taps = remember(scope) { Taps(scope) }
  val onTap = { fraction: Float ->
    taps.tap(
      withDoubleTap = settings.doubleTap != DoubleTapAction.Nothing,
      onTap = {
        when (settings.tapActionAt(fraction, rightToLeft = readium?.rightToLeft == true)) {
          TapAction.Previous -> turn(-1)
          TapAction.Next -> turn(1)
          TapAction.Bars -> barsVisible = !barsVisible
          TapAction.Nothing -> Unit
        }
      },
      onDoubleTap = {
        when (settings.doubleTap) {
          DoubleTapAction.Nothing -> Unit
          DoubleTapAction.Bars -> barsVisible = !barsVisible
          DoubleTapAction.Bookmark -> bookmark()
        }
      },
    )
  }
  val onKey = { keyCode: Int, ctrl: Boolean, shift: Boolean, down: Boolean ->
    if (down) touches.intValue += 1
    val action =
      keyAction(
        keyCode = keyCode,
        ctrl = ctrl,
        shift = shift,
        // reading aloud keeps the volume keys for the volume
        volumeKeys = settings.volumeKeysTurnPages && loaded != null && !loaded.readingAloud,
        rightToLeft = readium?.rightToLeft == true,
      )
    if (down && action != null) {
      when (action) {
        KeyAction.Next -> turn(1)
        KeyAction.Previous -> turn(-1)
        KeyAction.Search -> if (loaded?.content?.searchable == true) sheet = ReaderSheet.Search
        KeyAction.Bookmark -> if (loaded != null) bookmark()
        KeyAction.Display -> if (loaded != null) sheet = ReaderSheet.Display
        KeyAction.Close -> if (sheet != null) sheet = null else viewModel.onCloseClick()
      }
    }
    // the key up too, or the phone shows its volume panel
    action != null
  }
  Box(
    Modifier.fillMaxSize()
      .background(loaded?.settings?.pageColors()?.paper ?: MaterialTheme.colorScheme.surface)
      .onAnyTouch(onTouch),
  ) {
    ReaderKeys(onKey)
    when (state) {
      ReaderState.Loading ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          LoadingIndicator(Modifier.size(64.dp))
        }
      is ReaderState.Locked ->
        PdfPasswordDialog(
          wrongPassword = state.wrongPassword,
          onOpen = viewModel::onPasswordEnter,
          onCancel = viewModel::onPasswordCancel,
        )
      is ReaderState.Failed ->
        Box(
          Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text =
              stringResource(
                when (state.failure) {
                  ReaderFailure.Damaged -> StringsR.string.reader_failed_damaged
                  ReaderFailure.Unsupported -> StringsR.string.reader_failed_unsupported
                  ReaderFailure.Missing -> StringsR.string.reader_failed_missing
                  ReaderFailure.Unknown -> StringsR.string.reader_failed
                  ReaderFailure.Drm -> StringsR.string.reader_drm
                },
              ),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
          )
        }
      is ReaderState.Loaded ->
        if (state.readium != null) {
          Box(
            Modifier.fillMaxSize()
              .windowInsetsPadding(
                WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout),
              )
              .padding(
                top = state.settings.topMargin?.dp ?: 0.dp,
                bottom = state.settings.bottomMargin?.dp ?: 0.dp,
              ),
          ) {
            val characters = (state.content as? ReaderContent.Epub)?.characters ?: 0
            Column(Modifier.fillMaxSize()) {
              val header =
                when (state.settings.header) {
                  ReaderHeader.Nothing -> null
                  ReaderHeader.Title -> state.content.title
                  ReaderHeader.Chapter ->
                    state.readium.locator?.let { state.readium.chapterTitle(it) }.orEmpty()
                }
              if (header != null) {
                ReaderPageTheme(state.settings.pageColors()) {
                  PageHeader(
                    text = header,
                    modifier =
                      Modifier.background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = state.settings.margin.dp),
                  )
                }
              }
              ReadiumPages(
                book = state.readium,
                settings = state.settings,
                onKey = onKey,
                transition = state.settings.pageTransition,
                jumps = readiumJumps,
                turnRequests = turnRequests,
                autoScrollSpeed = autoScrollSpeed,
                onAutoScrollEnd = { autoRunning = false },
                onLocatorChange = viewModel::onLocatorChange,
                onPageTurn = {
                  if (!viewModel.readAloudTurnsPages) barsVisible = false
                  viewModel.onUserMove()
                },
                onTap = onTap,
                onHighlightAdd = { locator, color ->
                  val _ = viewModel.onReadiumHighlightAdd(locator, color)
                },
                onNoteAdd = { locator ->
                  editedHighlight = viewModel.onReadiumHighlightAdd(locator, HighlightColor.Yellow)
                },
                onHighlightClick = { editedHighlight = it },
                modifier = Modifier.fillMaxWidth().weight(1F),
              )
              if (
                state.settings.progressVisibility != ProgressVisibility.Hidden ||
                  state.settings.clock ||
                  state.settings.battery
              ) {
                ReadiumFooter(
                  book = state.readium,
                  settings = state.settings,
                  characters = characters,
                  pace = state.pace,
                  modifier = Modifier.fillMaxWidth(),
                )
              }
            }
            ReadiumPageBar(
              book = state.readium,
              settings = state.settings,
              characters = characters,
              pace = state.pace,
              visible = barsVisible,
              readAloudControls = readAloudControls,
              onJump = readiumJump,
            )
          }
        } else if (state.content is ReaderContent.Pdf) {
          PdfBook(
            pdf = state.content.pdf,
            state = state,
            onPageTurn = turnPage,
            onVisiblePagesChange = { visiblePages = it },
            turnRequests = turnRequests,
            onTap = onTap,
            autoScrollSpeed = autoScrollSpeed,
            onScroll = viewModel::onScrolled,
            onUserScroll = {
              barsVisible = false
              viewModel.onUserMove()
            },
            onAutoScrollEnd = { autoRunning = false },
            // the insets of hidden bars too, or showing them would lay out all pages anew
            modifier =
              Modifier.fillMaxSize()
                .windowInsetsPadding(
                  WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout),
                )
                .wheelTurns(enabled = state.settings.mouseWheel == MouseWheel.Turn, onTurn = turn),
            overlay = { pagesPerSpread ->
              ReaderControls(
                state = state,
                pageCount = state.content.pdf.pageCount,
                pagesPerSpread = pagesPerSpread,
                barsVisible = barsVisible,
                readAloudControls = readAloudControls,
                onJump = viewModel::onPageTurned,
              )
            },
          )
        }
    }
    val actions: @Composable RowScope.() -> Unit = {
      ReaderActionButtons(
        actions = settings.toolbarActions(),
        loaded = loaded != null,
        readingAloud = loaded?.readingAloud,
        canListen = loaded?.audiobook == true,
        onListenClick = viewModel::onListenClick,
        bookmarked =
          if (readium != null) {
            readium.bookmarks.any { readium.isOnPage(it, readium.locator) }
          } else {
            loaded?.bookmarks?.any { it.section in visiblePages }
          },
        showSearch = loaded?.content?.searchable == true,
        auto =
          when {
            loaded == null -> null
            scrollMode -> AutoMode.Scroll
            else -> AutoMode.Turn
          },
        autoRunning = autoRunning,
        onReadAloudClick = {
          if (loaded?.readingAloud == true) viewModel.onReadAloudPauseClick()
          else sheet = ReaderSheet.ReadAloud
        },
        onContentsClick = { sheet = ReaderSheet.Contents },
        onDisplayClick = { sheet = ReaderSheet.Display },
        onBookmarkClick = bookmark,
        onSearchClick = { sheet = ReaderSheet.Search },
        onAutoClick = {
          autoRunning = !autoRunning
          // the bars wait it out, so they make way
          if (autoRunning) barsVisible = false
        },
      )
    }
    val oneHanded = settings.oneHanded && loaded != null
    ScaledControls(settings.interfaceScale) {
      AnimatedVisibility(
        visible = barsVisible || loaded == null,
        enter = fadeIn() + slideInVertically { -it },
        exit = fadeOut() + slideOutVertically { -it },
      ) {
        ReaderTopBar(
          title = loaded?.content?.title,
          onCloseClick = viewModel::onCloseClick,
          actions = { if (!oneHanded) actions() },
        )
      }
    }
    if (oneHanded) {
      val alignment = Modifier.align(Alignment.BottomCenter)
      ScaledControls(settings.interfaceScale) {
        AnimatedVisibility(
          visible = barsVisible,
          enter = fadeIn() + slideInVertically { it },
          exit = fadeOut() + slideOutVertically { it },
          modifier = alignment,
        ) {
          BottomActions(actions)
        }
      }
    }
    // platform: the contents sheet has a window of its own, which would cover the message
    if (sheet != ReaderSheet.Contents) {
      SnackbarHost(
        hostState = snackbarHostState,
        modifier = Modifier.align(Alignment.BottomCenter).safeDrawingPadding(),
      )
    }
  }
  val scale = settings.interfaceScale
  if (loaded != null && sheet == ReaderSheet.Display) {
    DisplaySheet(
      scale = scale,
      settings = loaded.settings,
      showTextOptions = readium != null,
      fonts = loaded.fonts,
      fontImportFailed = loaded.fontImportFailed,
      onFontImport = viewModel::onFontImport,
      onSettingsChange = viewModel::onSettingsChange,
      onColorsClick = { sheet = ReaderSheet.Colors },
      onControlsClick = { sheet = ReaderSheet.Controls },
      onDismiss = { sheet = null },
    )
  }
  if (loaded != null && sheet == ReaderSheet.Colors) {
    ColorsSheet(
      scale = scale,
      settings = loaded.settings,
      showTextOptions = readium != null,
      themesFileFailed = loaded.themesFileFailed,
      onThemesExport = viewModel::onThemesExport,
      onThemesImport = viewModel::onThemesImport,
      onSettingsChange = viewModel::onSettingsChange,
      onDismiss = { sheet = null },
    )
  }
  if (loaded != null && sheet == ReaderSheet.Controls) {
    ControlsSheet(
      scale = scale,
      settings = loaded.settings,
      onSettingsChange = viewModel::onSettingsChange,
      onDismiss = { sheet = null },
    )
  }
  if (loaded != null && sheet == ReaderSheet.ReadAloud) {
    ReadAloudSheet(
      scale = scale,
      voice = loaded.voice,
      onVoiceSelect = viewModel::onVoiceSelect,
      onVoiceDownloadClick = viewModel::onVoiceDownloadClick,
      onSpeechServiceUpdateClick = { openSpeechServiceInStore(context) },
      onSpeechRateChange = viewModel::onSpeechRateChange,
      onSleepTimerSelect = viewModel::onSleepTimerSelect,
      onStartClick = {
        sheet = null
        viewModel.onStartReadingClick()
      },
      onDismiss = { sheet = null },
    )
  }
  if (readium != null && sheet == ReaderSheet.Contents) {
    ReadiumContentsSheet(
      scale = scale,
      book = readium,
      onJump = { locator ->
        sheet = null
        readiumJump(locator)
      },
      onBookmarkDelete = viewModel::onReadiumBookmarkDelete,
      onHighlightDelete = viewModel::onReadiumHighlightDelete,
      highlightOpacity = loaded.settings.highlightOpacity,
      snackbarHostState = snackbarHostState,
      onDismiss = { sheet = null },
    )
  } else if (readium != null && sheet == ReaderSheet.Search) {
    SearchSheet(
      scale = scale,
      search = viewModel::searchReadium,
      resultTitle = { result -> readium.chapterTitle(result).orEmpty() },
      resultSnippet = { result -> result.searchSnippet() },
      onResultClick = { result ->
        sheet = null
        readiumJump(result)
        viewModel.onReadiumSearchResultClick(result)
      },
      onDismiss = { sheet = null },
    )
  } else if (loaded?.content is ReaderContent.Pdf && sheet == ReaderSheet.Contents) {
    PdfBookmarksSheet(
      scale = scale,
      pageCount = loaded.content.pdf.pageCount,
      bookmarks = loaded.bookmarks,
      onBookmarkClick = { position ->
        sheet = null
        viewModel.onBookmarkOpen(position)
      },
      onBookmarkDelete = viewModel::onBookmarkDelete,
      snackbarHostState = snackbarHostState,
      onDismiss = { sheet = null },
    )
  } else if (loaded?.content is ReaderContent.Pdf && sheet == ReaderSheet.Search) {
    val pageCount = loaded.content.pdf.pageCount
    SearchSheet(
      scale = scale,
      search = viewModel::search,
      resultTitle = { result ->
        stringResource(StringsR.string.reader_page, result.page + 1, pageCount)
      },
      resultSnippet = { it.snippet },
      onResultClick = { result ->
        sheet = null
        viewModel.onSearchResultClick(result)
      },
      onDismiss = { sheet = null },
    )
  }
  val highlight = editedHighlight
  if (highlight != null) {
    HighlightSheet(
      scale = scale,
      highlight = highlight,
      highlightNames = settings.highlightNames,
      highlightOpacity = settings.highlightOpacity,
      onDone = { color, note ->
        editedHighlight = null
        if (color != highlight.color || note != highlight.note) {
          viewModel.onReadiumHighlightChange(highlight, color, note)
        }
      },
      onDelete = {
        editedHighlight = null
        viewModel.onReadiumHighlightDelete(highlight)
      },
    )
  }
}

/**
 * Keeps the screen on as [mode] says. [touches] and [place] change with every touch, key and turned
 * page.
 */
@Composable
private fun KeepScreenOn(
  mode: ScreenAwake,
  idleMinutes: Int,
  autoRunning: Boolean,
  touches: () -> Int,
  place: Any?,
) {
  val view = LocalView.current
  var idle by remember { mutableStateOf(false) }
  LaunchedEffect(mode, idleMinutes, touches(), place) {
    idle = false
    if (mode != ScreenAwake.UntilIdle) return@LaunchedEffect
    delay(idleMinutes.minutes)
    idle = true
  }
  val on =
    when (mode) {
      ScreenAwake.System -> false
      ScreenAwake.WhileReading -> true
      ScreenAwake.UntilIdle -> autoRunning || !idle
    }
  DisposableEffect(view, on) {
    view.keepScreenOn = on
    onDispose { view.keepScreenOn = false }
  }
}

private fun Locator.searchSnippet(): SearchSnippet {
  val before = text.before.orEmpty().replace('\n', ' ').takeLast(40)
  val match = text.highlight.orEmpty()
  val after = text.after.orEmpty().replace('\n', ' ').take(80)
  val prefix = if (before.isEmpty()) "" else "…"
  return SearchSnippet(
    text = prefix + before + match + after + "…",
    matchStart = prefix.length + before.length,
    matchEnd = prefix.length + before.length + match.length,
  )
}

private enum class ReaderSheet {
  Contents,
  Display,
  Colors,
  Controls,
  ReadAloud,
  Search,
}

@Composable
internal fun ReaderTopBar(
  title: String?,
  onCloseClick: () -> Unit,
  actions: @Composable RowScope.() -> Unit,
) {
  TopAppBar(
    title = {
      if (title != null) {
        Text(
          text = title,
          style = MaterialTheme.typography.titleMedium.bookText(),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    },
    navigationIcon = {
      val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
      IconButton(onClick = onCloseClick) {
        Icon(
          modifier = Modifier.graphicsLayer { scaleX = if (rtl) -1F else 1F },
          painter = painterResource(UiR.drawable.ic_arrow_back),
          contentDescription = stringResource(StringsR.string.common_action_back),
        )
      }
    },
    actions = actions,
  )
}

internal val BottomActionsHeight = 72.dp

/** The buttons of the top bar at the bottom of the screen, in reach of a thumb. */
@Composable
private fun BottomActions(
  actions: @Composable RowScope.() -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier.fillMaxWidth().safeDrawingPadding().padding(bottom = 8.dp),
    contentAlignment = Alignment.Center,
  ) {
    Surface(
      shape = CircleShape,
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      shadowElevation = 6.dp,
    ) {
      Row(
        modifier = Modifier.height(BottomActionsHeight - 16.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = actions,
      )
    }
  }
}

/**
 * The buttons of the top bar in the order of [actions]. Each one leaves itself out while it has
 * nothing to do.
 */
@Composable
internal fun RowScope.ReaderActionButtons(
  actions: List<ReaderAction>,
  // false while the book loads
  loaded: Boolean,
  // null while the book loads
  readingAloud: Boolean?,
  canListen: Boolean,
  onListenClick: () -> Unit,
  // null while the book loads
  bookmarked: Boolean?,
  showSearch: Boolean,
  // null while the book loads
  auto: AutoMode?,
  autoRunning: Boolean,
  onReadAloudClick: () -> Unit,
  onContentsClick: () -> Unit,
  onDisplayClick: () -> Unit,
  onBookmarkClick: () -> Unit,
  onSearchClick: () -> Unit,
  onAutoClick: () -> Unit,
) {
  actions.forEach { action ->
    when (action) {
      ReaderAction.Search ->
        if (showSearch) {
          IconButton(onClick = onSearchClick) {
            Icon(
              painter = painterResource(UiR.drawable.ic_search),
              contentDescription = stringResource(StringsR.string.reader_search),
            )
          }
        }
      ReaderAction.Bookmark ->
        if (bookmarked != null) {
          IconButton(onClick = onBookmarkClick) {
            Icon(
              painter =
                painterResource(
                  if (bookmarked) UiR.drawable.ic_bookmark_filled else UiR.drawable.ic_bookmark,
                ),
              contentDescription =
                stringResource(
                  if (bookmarked) StringsR.string.reader_bookmark_remove
                  else StringsR.string.reader_bookmark_add,
                ),
            )
          }
        }
      ReaderAction.Contents ->
        if (loaded) {
          IconButton(onClick = onContentsClick) {
            Icon(
              painter = painterResource(UiR.drawable.ic_view_list),
              contentDescription = stringResource(StringsR.string.reader_contents),
            )
          }
        }
      ReaderAction.Display ->
        if (loaded) {
          IconButton(onClick = onDisplayClick) {
            Icon(
              painter = painterResource(UiR.drawable.ic_title),
              contentDescription = stringResource(StringsR.string.reader_display),
            )
          }
        }
      ReaderAction.HandsFree ->
        if (auto != null) {
          IconToggleButton(checked = autoRunning, onCheckedChange = { onAutoClick() }) {
            Icon(
              painter =
                painterResource(if (autoRunning) UiR.drawable.ic_pause else UiR.drawable.ic_speed),
              contentDescription =
                stringResource(
                  when (auto) {
                    AutoMode.Scroll -> StringsR.string.reader_auto_scroll
                    AutoMode.Turn -> StringsR.string.reader_auto_turn
                  },
                ),
            )
          }
        }
      ReaderAction.ReadAloud ->
        if (readingAloud != null) {
          IconButton(onClick = onReadAloudClick) {
            Icon(
              painter =
                painterResource(
                  if (readingAloud) UiR.drawable.ic_pause else UiR.drawable.ic_volume_up,
                ),
              contentDescription =
                stringResource(
                  if (readingAloud) StringsR.string.reader_stop_reading_aloud
                  else StringsR.string.reader_read_aloud,
                ),
            )
          }
        }
      ReaderAction.Listen ->
        if (canListen) {
          IconButton(onClick = onListenClick) {
            Icon(
              painter = painterResource(UiR.drawable.ic_headphones),
              contentDescription = stringResource(StringsR.string.reader_listen),
            )
          }
        }
    }
  }
}

/** What the automatic button of the top bar does. */
internal enum class AutoMode {
  Scroll,
  Turn,
}

internal val PageVerticalPadding = 8.dp
private val SpineWidth = 24.dp

/** The pages of a PDF, one or two at a time or as one long column. */
@Composable
internal fun PdfBook(
  pdf: PdfFile,
  state: ReaderState.Loaded,
  onPageTurn: (page: Int, progress: Float) -> Unit,
  onVisiblePagesChange: (List<Int>) -> Unit,
  turnRequests: Flow<Int>,
  // with where the tap was across the book, from 0 to 1
  onTap: (Float) -> Unit,
  // in dp per second while the scrolled book moves by itself
  autoScrollSpeed: Int?,
  onScroll: (page: Int) -> Unit,
  onUserScroll: () -> Unit,
  onAutoScrollEnd: () -> Unit,
  modifier: Modifier = Modifier,
  overlay: @Composable BoxScope.(pagesPerSpread: Int) -> Unit,
) {
  if (pdf.pageCount == 0) return
  BoxWithConstraints(modifier) {
    val pagesPerSpread = if (state.settings.showsTwoPages(maxWidth, maxHeight)) 2 else 1
    ReaderPageTheme(state.settings.pageColors()) {
      if (state.settings.readingMode == ReadingMode.Scroll) {
        ScrolledPdf(
          pdf = pdf,
          state = state,
          turnRequests = turnRequests,
          autoScrollSpeed = autoScrollSpeed,
          onScroll = onScroll,
          onUserScroll = onUserScroll,
          onVisiblePagesChange = onVisiblePagesChange,
          onTap = onTap,
          onAutoScrollEnd = onAutoScrollEnd,
          modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface),
        )
      } else {
        key(pagesPerSpread) {
          PdfSpreads(
            pdf = pdf,
            state = state,
            pagesPerSpread = pagesPerSpread,
            onPageTurn = onPageTurn,
            onVisiblePagesChange = onVisiblePagesChange,
            onTap = onTap,
            turnRequests = turnRequests,
          )
        }
      }
    }
    overlay(pagesPerSpread)
  }
}

@Composable
private fun PdfSpreads(
  pdf: PdfFile,
  state: ReaderState.Loaded,
  pagesPerSpread: Int,
  onPageTurn: (page: Int, progress: Float) -> Unit,
  onVisiblePagesChange: (List<Int>) -> Unit,
  onTap: (Float) -> Unit,
  turnRequests: Flow<Int>,
) {
  val pageCount = pdf.pageCount
  val settings = state.settings
  val spineWidth = settings.pageGap?.dp ?: SpineWidth
  val latestOnTap by rememberUpdatedState(onTap)
  val latestOnVisiblePagesChange by rememberUpdatedState(onVisiblePagesChange)
  val current = state.position.section.coerceIn(0, pageCount - 1) / pagesPerSpread * pagesPerSpread
  LaunchedEffect(current) {
    latestOnVisiblePagesChange(
      (current until (current + pagesPerSpread).coerceAtMost(pageCount)).toList(),
    )
  }
  CurlPages(
    count = pageCount,
    current = current,
    pagesPerSpread = pagesPerSpread,
    onTurn = { first ->
      onPageTurn(first, pdfProgress(first, pageCount, pagesPerSpread).bookFraction)
    },
    backColor = MaterialTheme.colorScheme.surface,
    transition = settings.pageTransition,
    modifier =
      Modifier.fillMaxSize().ignoreEdgeTouches(settings.edgeMargin.dp).pageTaps { latestOnTap(it) },
    turnRequests = turnRequests,
    spineWidth = spineWidth,
    minSwipe = settings.minSwipe.dp,
    spine = { Spine(spineWidth) },
  ) { index ->
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
      if (index < pageCount) {
        ZoomablePdfPage(
          pdf = pdf,
          index = index,
          contentDescription = stringResource(StringsR.string.reader_page, index + 1, pageCount),
          colorFilter = settings.imageFilter.colorFilter(MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxSize().padding(8.dp),
        )
      }
    }
  }
}

@Composable
private fun Spine(width: Dp) {
  val shade = MaterialTheme.colorScheme.outlineVariant
  Box(
    Modifier.width(width)
      .fillMaxHeight()
      .background(Brush.horizontalGradient(listOf(Color.Transparent, shade, Color.Transparent))),
  )
}
