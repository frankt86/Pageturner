package voice.features.reader

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.round
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import voice.core.data.ScrollBehavior
import voice.core.strings.R as StringsR

/**
 * How much further a swipe that already moved the text by [dragged] goes, so it ends on a whole
 * [step]: the next one with a fling forward, the one before with a fling back, else the closer one.
 */
internal fun snapDistance(
  dragged: Float,
  step: Float,
  velocity: Float,
  minVelocity: Float,
): Float {
  if (step <= 0F) return 0F
  val steps = dragged / step
  val target =
    when {
      velocity > minVelocity -> ceil(steps)
      velocity < -minVelocity -> floor(steps)
      else -> round(steps)
    }
  return target * step - dragged
}

/** One screen of the list less a bit, so what was at its end stays in sight. */
private fun screenStep(
  info: LazyListLayoutInfo,
  overlap: Float,
): Float {
  val height = info.viewportSize.height - info.beforeContentPadding - info.afterContentPadding
  return (height - overlap).coerceAtLeast(overlap)
}

/** A PDF as one long column of its pages. The place is the page in the middle of the screen. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ScrolledPdf(
  pdf: PdfFile,
  state: ReaderState.Loaded,
  turnRequests: Flow<Int>,
  // in dp per second while it scrolls by itself, else null
  autoScrollSpeed: Int?,
  onScroll: (page: Int) -> Unit,
  // the finger moves the pages
  onUserScroll: () -> Unit,
  onVisiblePagesChange: (List<Int>) -> Unit,
  // with where the tap was across the screen, from 0 to 1
  onTap: (Float) -> Unit,
  onAutoScrollEnd: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val page = state.position.section.coerceIn(0, pdf.pageCount - 1)
  // the page that shows first tells the shape of the others until they're opened
  val firstAspectRatio by produceState<Float?>(null, pdf) { value = pdf.aspectRatio(page) }
  if (firstAspectRatio == null) {
    Box(modifier, contentAlignment = Alignment.Center) {
      LoadingIndicator(Modifier.size(64.dp))
    }
    return
  }
  val density = LocalDensity.current
  val scope = rememberCoroutineScope()
  val latestState by rememberUpdatedState(state)
  val latestOnScroll by rememberUpdatedState(onScroll)
  val latestOnVisiblePagesChange by rememberUpdatedState(onVisiblePagesChange)
  val latestOnTap by rememberUpdatedState(onTap)
  val latestOnAutoScrollEnd by rememberUpdatedState(onAutoScrollEnd)
  val latestOnUserScroll by rememberUpdatedState(onUserScroll)
  val latestBehavior by rememberUpdatedState(state.settings.scrollBehavior)
  val listState = rememberLazyListState(initialFirstVisibleItemIndex = page)
  val overlap = with(density) { 48.dp.toPx() }
  val step: (Int) -> Unit = { direction ->
    scope.launch {
      val distance = direction * screenStep(listState.layoutInfo, overlap)
      if (latestBehavior == ScrollBehavior.Stepped) {
        val _ = listState.scrollBy(distance)
      } else {
        val _ = listState.animateScrollBy(distance)
      }
    }
  }
  LaunchedEffect(turnRequests) {
    turnRequests.collect { step(it) }
  }

  var lastReported by remember { mutableStateOf<Int?>(null) }
  LaunchedEffect(listState, pdf) {
    snapshotFlow { listState.middlePage() }
      .distinctUntilChanged()
      .collectLatest { shown ->
        // a scroll passes many pages, the place is kept once it stops
        delay(300)
        latestOnVisiblePagesChange(listOf(shown))
        if (shown != latestState.position.section) {
          lastReported = shown
          latestOnScroll(shown)
        }
      }
  }
  // jumps from a bookmark, a search result or the page bar, and the page read aloud
  LaunchedEffect(page, pdf) {
    if (page == lastReported) return@LaunchedEffect
    if (latestState.readingAloud && listState.isFullyVisible(page)) return@LaunchedEffect
    listState.scrollToItem(page)
  }

  var fingerDown by remember { mutableStateOf(false) }
  val speed = autoScrollSpeed?.takeIf { !fingerDown }
  LaunchedEffect(speed) {
    if (speed == null) return@LaunchedEffect
    val pixelsPerSecond = with(density) { speed.dp.toPx() }
    var carry = 0F
    var last = withFrameNanos { it }
    while (true) {
      val now = withFrameNanos { it }
      carry += pixelsPerSecond * (now - last) / 1_000_000_000F
      last = now
      // a swipe that's still moving the text goes first
      if (listState.isScrollInProgress) {
        carry = 0F
        continue
      }
      val whole = floor(carry)
      if (whole >= 1F) {
        carry -= whole
        val _ = listState.dispatchRawDelta(whole)
        if (!listState.canScrollForward) {
          latestOnAutoScrollEnd()
          return@LaunchedEffect
        }
      }
    }
  }

  val drag = remember { DragDistance() }
  val minVelocity = with(density) { 400.dp.toPx() }
  val snapFling =
    remember(listState, drag, minVelocity, overlap) {
      SnapFling(drag, minVelocity) { screenStep(listState.layoutInfo, overlap) }
    }
  LazyColumn(
    state = listState,
    contentPadding =
      PaddingValues(
        top = state.settings.topMargin?.dp ?: PageVerticalPadding,
        bottom = state.settings.bottomMargin?.dp ?: PageVerticalPadding,
      ),
    flingBehavior =
      if (state.settings.scrollBehavior == ScrollBehavior.Snap) snapFling
      else ScrollableDefaults.flingBehavior(),
    modifier =
      modifier
        .ignoreEdgeTouches(state.settings.edgeMargin.dp)
        .nestedScroll(drag)
        .pointerInput(Unit) {
          awaitPointerEventScope {
            var down: Offset? = null
            var moved = false
            while (true) {
              val finger =
                awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.pressed }
              fingerDown = finger != null
              if (finger == null) {
                down = null
                continue
              }
              val start =
                down
                  ?: finger.position.also {
                    down = it
                    moved = false
                  }
              if (!moved && (finger.position - start).getDistance() > viewConfiguration.touchSlop) {
                moved = true
                latestOnUserScroll()
              }
            }
          }
        }
        .pageTaps { latestOnTap(it) },
  ) {
    items(pdf.pageCount) { index ->
      ScrolledPdfPage(
        pdf = pdf,
        index = index,
        colorFilter =
          state.settings.imageFilter.colorFilter(paper = MaterialTheme.colorScheme.surface),
      )
    }
  }
}

@Composable
private fun ScrolledPdfPage(
  pdf: PdfFile,
  index: Int,
  colorFilter: ColorFilter?,
) {
  val aspectRatio by
    produceState(pdf.knownAspectRatio(index), pdf, index) { value = pdf.aspectRatio(index) }
  ZoomablePdfPage(
    pdf = pdf,
    index = index,
    contentDescription = stringResource(StringsR.string.reader_page, index + 1, pdf.pageCount),
    colorFilter = colorFilter,
    modifier =
      Modifier.fillMaxWidth()
        .padding(horizontal = 8.dp, vertical = 4.dp)
        .aspectRatio(aspectRatio.coerceIn(0.1F, 10F))
        .clipToBounds()
        .background(MaterialTheme.colorScheme.surface),
  )
}

private fun LazyListState.middlePage(): Int {
  val middle = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
  return layoutInfo.visibleItemsInfo.lastOrNull { it.offset <= middle }?.index
    ?: firstVisibleItemIndex
}

private fun LazyListState.isFullyVisible(index: Int): Boolean {
  val info = layoutInfo
  val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return false
  return item.offset >= info.viewportStartOffset &&
    item.offset + item.size <= info.viewportEndOffset
}

/** How far the finger moved the text since the last fling, forward being positive. */
private class DragDistance : NestedScrollConnection {

  private var distance = 0F

  override fun onPostScroll(
    consumed: Offset,
    available: Offset,
    source: NestedScrollSource,
  ): Offset {
    if (source == NestedScrollSource.UserInput) distance -= consumed.y
    return Offset.Zero
  }

  fun take(): Float = distance.also { distance = 0F }
}

/** Ends each swipe on a whole screen, so the text moves a page at a time. */
private class SnapFling(
  private val drag: DragDistance,
  private val minVelocity: Float,
  private val step: () -> Float,
) : FlingBehavior {

  override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
    val distance = snapDistance(drag.take(), step(), initialVelocity, minVelocity)
    var moved = 0F
    animate(0F, distance) { value, _ -> moved += scrollBy(value - moved) }
    return 0F
  }
}
