@file:OptIn(ExperimentalReadiumApi::class)

package voice.features.reader

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentFactory
import androidx.fragment.app.commitNow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import org.readium.r2.navigator.DecorableNavigator
import org.readium.r2.navigator.Decoration
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.epub.EpubPreferences
import org.readium.r2.navigator.epub.css.ColCount
import org.readium.r2.navigator.epub.css.Color as ReadiumCssColor
import org.readium.r2.navigator.epub.css.Length
import org.readium.r2.navigator.epub.css.RsProperties
import org.readium.r2.navigator.html.HtmlDecorationTemplates
import org.readium.r2.navigator.input.InputListener
import org.readium.r2.navigator.input.TapEvent
import org.readium.r2.navigator.preferences.Color as ReadiumColor
import org.readium.r2.navigator.preferences.ColumnCount
import org.readium.r2.navigator.preferences.ImageFilter
import org.readium.r2.navigator.preferences.Spread
import org.readium.r2.navigator.preferences.TextAlign as ReadiumTextAlign
import org.readium.r2.navigator.preferences.Theme as ReadiumTheme
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.toUri
import voice.core.data.HighlightColor
import voice.core.data.MouseWheel
import voice.core.data.PageTransition
import voice.core.data.ProgressVisibility
import voice.core.data.ReaderImageFilter
import voice.core.data.ReaderSettings
import voice.core.data.ReaderTextAlign
import voice.core.data.ReaderTheme
import voice.core.data.ReadingMode
import voice.core.data.ReadingPace
import voice.core.data.ScrollBehavior
import voice.core.logging.api.Logger
import voice.core.strings.R as StringsR
import voice.core.ui.bookText

/**
 * After the activity is recreated, e.g. when folding, Android puts the book's pages back before the
 * reader can open the book again. They come back empty and the reader replaces them.
 */
fun readerFragmentFactory(): FragmentFactory = EpubNavigatorFragment.createDummyFactory()

private const val NAVIGATOR_TAG = "readium_navigator"

@Composable
internal fun ReadiumPages(
  book: ReadiumBook,
  settings: ReaderSettings,
  // gets the key code, whether Ctrl and Shift are held and whether the key went down, returns
  // whether it took the key
  onKey: (keyCode: Int, ctrl: Boolean, shift: Boolean, down: Boolean) -> Boolean,
  transition: PageTransition,
  jumps: Flow<Locator>,
  // each request turns a page, or in the scroll mode scrolls a screen, forward for a positive step
  turnRequests: Flow<Int>,
  // in dp per second while the text scrolls by itself, else null
  autoScrollSpeed: Int?,
  onAutoScrollEnd: () -> Unit,
  onLocatorChange: (Locator) -> Unit,
  onPageTurn: () -> Unit,
  // with where the tap was across the page, from 0 to 1
  onTap: (Float) -> Unit,
  onHighlightAdd: (Locator, HighlightColor) -> Unit,
  onNoteAdd: (Locator) -> Unit,
  onHighlightClick: (LocatedHighlight) -> Unit,
  modifier: Modifier = Modifier,
) {
  // Readium's own choice of two pages needs a screen at least 960 wide, more than an unfolded
  // foldable has
  BoxWithConstraints(modifier) {
    ReadiumSpreadPages(
      book = book,
      settings = settings,
      onKey = onKey,
      transition = transition,
      jumps = jumps,
      turnRequests = turnRequests,
      autoScrollSpeed = autoScrollSpeed,
      onAutoScrollEnd = onAutoScrollEnd,
      onLocatorChange = onLocatorChange,
      onPageTurn = onPageTurn,
      onTap = onTap,
      onHighlightAdd = onHighlightAdd,
      onNoteAdd = onNoteAdd,
      onHighlightClick = onHighlightClick,
      twoPages = settings.showsTwoPages(maxWidth, maxHeight),
      modifier = Modifier.fillMaxSize(),
    )
  }
}

@Composable
private fun ReadiumSpreadPages(
  book: ReadiumBook,
  settings: ReaderSettings,
  // gets the key code, whether Ctrl and Shift are held and whether the key went down, returns
  // whether it took the key
  onKey: (keyCode: Int, ctrl: Boolean, shift: Boolean, down: Boolean) -> Boolean,
  transition: PageTransition,
  jumps: Flow<Locator>,
  // each request turns a page, or in the scroll mode scrolls a screen, forward for a positive step
  turnRequests: Flow<Int>,
  // in dp per second while the text scrolls by itself, else null
  autoScrollSpeed: Int?,
  onAutoScrollEnd: () -> Unit,
  onLocatorChange: (Locator) -> Unit,
  onPageTurn: () -> Unit,
  // with where the tap was across the page, from 0 to 1
  onTap: (Float) -> Unit,
  onHighlightAdd: (Locator, HighlightColor) -> Unit,
  onNoteAdd: (Locator) -> Unit,
  onHighlightClick: (LocatedHighlight) -> Unit,
  twoPages: Boolean,
  modifier: Modifier = Modifier,
) {
  val activity = LocalActivity.current as? FragmentActivity ?: return
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val pageColors = settings.pageColors()
  val preferences = settings.epubPreferences(pageColors, twoPages)
  val latestPreferences by rememberUpdatedState(preferences)
  val latestBook by rememberUpdatedState(book)
  val latestOnTap by rememberUpdatedState(onTap)
  val latestOnKey by rememberUpdatedState(onKey)
  val latestOnLocatorChange by rememberUpdatedState(onLocatorChange)
  val latestOnPageTurn by rememberUpdatedState(onPageTurn)
  val latestOnHighlightAdd by rememberUpdatedState(onHighlightAdd)
  val latestOnNoteAdd by rememberUpdatedState(onNoteAdd)
  val latestOnHighlightClick by rememberUpdatedState(onHighlightClick)
  val latestOnAutoScrollEnd by rememberUpdatedState(onAutoScrollEnd)
  val scroll = settings.readingMode == ReadingMode.Scroll
  val latestScroll by rememberUpdatedState(scroll)
  val latestSmooth by rememberUpdatedState(settings.scrollBehavior != ScrollBehavior.Stepped)
  val selectionLabels by
    rememberUpdatedState(
      HighlightColor.entries.map { highlightColorName(it, settings.highlightNames) } +
        stringResource(StringsR.string.reader_highlight_note) +
        stringResource(StringsR.string.reader_look_up),
    )
  var navigator by remember { mutableStateOf<EpubNavigatorFragment?>(null) }
  var selecting by remember { mutableStateOf(false) }
  val turns = remember { ReadiumTurns(scope) }
  val container = remember(context) { NavigatorContainer(context) }
  val turn: (Int) -> Unit = { step ->
    val current = navigator
    if (!latestScroll) {
      turns.turn(step)
    } else if (current != null) {
      scope.launch { scrollStep(current, step, latestSmooth) }
    }
  }
  val latestTurn by rememberUpdatedState(turn)
  val density = LocalDensity.current
  val wheelTurns = settings.mouseWheel == MouseWheel.Turn
  SideEffect {
    turns.transition = transition
    // Readium slides the pages itself, and scrolled text changes the chapter with a swipe sideways
    container.interceptDrags = !scroll && transition != PageTransition.Slide
    container.onDrag = turns::onDrag
    container.onKey = { keyCode, ctrl, shift, down -> latestOnKey(keyCode, ctrl, shift, down) }
    container.onWheel =
      if (wheelTurns) {
        { step: Int -> latestTurn(step) }
      } else {
        null
      }
    container.minSwipe = with(density) { settings.minSwipe.dp.toPx() }
    container.edgeMargin = with(density) { settings.edgeMargin.dp.toPx() }
    container.onFingerMove = { if (latestScroll) latestOnPageTurn() }
    // guard: the text already moves by itself while it scrolls automatically
    container.onSnap =
      if (scroll && settings.scrollBehavior == ScrollBehavior.Snap && autoScrollSpeed == null) {
        { velocity: Float? ->
          val current = navigator
          if (current != null) scope.launch { snapToScreen(current, velocity) }
        }
      } else {
        null
      }
  }
  Box(modifier) {
    AndroidView(factory = { container }, modifier = Modifier.fillMaxSize())
    turns.cover?.let { TurnCover(it, Modifier.fillMaxSize()) }
    turns.curl?.let { turn ->
      CurlOverlay(
        turn = turn,
        backColor = pageColors?.paper ?: MaterialTheme.colorScheme.surface,
        onDone = turns::onCurlDone,
        onCancel = turns::onCurlCancel,
        modifier = Modifier.fillMaxSize(),
      )
    }
    PaperTexture(
      intensity = settings.paperTexture,
      color = pageColors?.ink ?: MaterialTheme.colorScheme.onSurface,
      modifier = Modifier.fillMaxSize(),
    )
  }
  // Readium takes these only when its pages are made, so changing them makes them anew
  // colors wait until they stop changing, so dragging a color slider doesn't make the pages anew
  // all the time
  val link = settled(pageColors?.link)
  val selectionColor = settled(pageColors?.selection)
  val cssProperties =
    RsProperties(
      // about 65 characters per line
      maxLineLength = if (settings.shortLines) Length.Rem(32.0) else null,
      colGap = settings.pageGap?.let { Length.Px(it.toDouble()) },
      linkColor = link?.let { ReadiumCssColor.Int(it.toArgb()) },
      visitedColor = link?.let { ReadiumCssColor.Int(it.toArgb()) },
      selectionBackgroundColor = selectionColor?.let { ReadiumCssColor.Int(it.toArgb()) },
      // Readium CSS only applies the column count from the preferences on screens at least 960
      // wide, these apply everywhere
      colCount = if (twoPages) ColCount.TWO else ColCount.ONE,
      // its column width of 45 em would leave one column on narrower screens
      overrides = if (twoPages) mapOf("--RS__colWidth" to "auto") else emptyMap(),
    )
  // compat: Readium's own opacity is 0.3, which is what the default setting of 0.45 stands for
  val highlightAlpha = settled(settings.highlightOpacity) * 0.3 / 0.45
  val customFont = settings.customFont
  val extraStyles = settings.extraStyles()
  DisposableEffect(
    book,
    activity,
    container,
    cssProperties,
    customFont,
    highlightAlpha,
    extraStyles,
  ) {
    val fragmentManager = activity.supportFragmentManager
    fragmentManager.findFragmentByTag(NAVIGATOR_TAG)?.let { stale ->
      fragmentManager.commitNow(allowStateLoss = true) { remove(stale) }
    }
    var created: EpubNavigatorFragment? = null
    val selectionCallback =
      object : ActionMode.Callback {
        override fun onCreateActionMode(
          mode: ActionMode,
          menu: Menu,
        ): Boolean {
          selecting = true
          selectionLabels.forEachIndexed { index, label ->
            menu.add(Menu.NONE, index, index, label)
          }
          return true
        }

        override fun onPrepareActionMode(
          mode: ActionMode,
          menu: Menu,
        ): Boolean = false

        override fun onActionItemClicked(
          mode: ActionMode,
          item: MenuItem,
        ): Boolean {
          val action = item.itemId
          scope.launch {
            val selection = created?.currentSelection()
            mode.finish()
            created?.clearSelection()
            val locator = selection?.locator ?: return@launch
            when (val color = HighlightColor.entries.getOrNull(action)) {
              null ->
                if (action == HighlightColor.entries.size) {
                  latestOnNoteAdd(locator)
                } else {
                  locator.text.highlight?.let { lookUp(context, it) }
                }
              else -> latestOnHighlightAdd(locator, color)
            }
          }
          return true
        }

        override fun onDestroyActionMode(mode: ActionMode) {
          selecting = false
        }
      }
    val fragment =
      book.navigatorFactory
        .createFragmentFactory(
          initialLocator = book.locator,
          initialPreferences = latestPreferences,
          listener =
            object : EpubNavigatorFragment.Listener {
              override fun onExternalLinkActivated(url: AbsoluteUrl) {
                openInBrowser(context, url)
              }
            },
          configuration =
            EpubNavigatorFragment.Configuration(
                readiumCssRsProperties = cssProperties,
                decorationTemplates = decorationTemplates(highlightAlpha, extraStyles),
                selectionActionModeCallback = selectionCallback,
                shouldApplyInsetsPadding = false,
              )
              .apply { addReaderFonts(customFont) },
        )
        .instantiate(activity.classLoader, EpubNavigatorFragment::class.java.name)
        as EpubNavigatorFragment
    created = fragment
    fragment.addInputListener(
      object : InputListener {
        override fun onTap(event: TapEvent): Boolean {
          val width = fragment.publicationView.width
          if (width > 0) latestOnTap(event.point.x / width)
          return true
        }
      },
    )
    fragmentManager.commitNow(allowStateLoss = true) {
      add(container.fragments, fragment, NAVIGATOR_TAG)
    }
    // Readium keeps the listener in a view model, which the fragment only has once it is added
    fragment.addDecorationListener(
      HIGHLIGHTS,
      object : DecorableNavigator.Listener {
        override fun onDecorationActivated(event: DecorableNavigator.OnActivatedEvent): Boolean {
          val highlight =
            latestBook.highlights.firstOrNull { it.id == event.decoration.id } ?: return false
          latestOnHighlightClick(highlight)
          return true
        }
      },
    )
    navigator = fragment
    val firstVisible: suspend () -> Locator? = { fragment.firstVisibleElementLocator() }
    book.firstVisible = firstVisible
    turns.navigator = fragment
    turns.view = container
    turns.window = activity.window
    onDispose {
      navigator = null
      if (book.firstVisible === firstVisible) book.firstVisible = null
      turns.navigator = null
      // when the state is saved, the activity is recreated and readerFragmentFactory takes over
      if (!fragmentManager.isStateSaved) {
        fragmentManager.commitNow { remove(fragment) }
      }
    }
  }
  LaunchedEffect(navigator, preferences) {
    navigator?.submitPreferences(preferences)
  }
  LaunchedEffect(navigator) {
    val current = navigator ?: return@LaunchedEffect
    current.currentLocator
      .onEach { latestOnLocatorChange(it) }
      .map { it.locations.totalProgression }
      .distinctUntilChanged()
      .drop(1)
      .collect { if (!latestScroll) latestOnPageTurn() }
  }
  LaunchedEffect(turnRequests) {
    turnRequests.collect { latestTurn(it) }
  }
  val speed = autoScrollSpeed?.takeIf { scroll && !container.fingerDown && !selecting }
  LaunchedEffect(navigator, speed) {
    val current = navigator ?: return@LaunchedEffect
    if (speed == null) {
      val _ = current.evaluateJavascript(autoScrollScript(0))
      return@LaunchedEffect
    }
    while (true) {
      val chapterEnd = current.evaluateJavascript(autoScrollScript(speed)) == "true"
      if (chapterEnd) {
        if (current.locatorAtEnd()) {
          latestOnAutoScrollEnd()
          return@LaunchedEffect
        }
        val _ = current.goForward(animated = false)
        // the next chapter takes a moment to open
        delay(1_000)
      }
      delay(250)
    }
  }
  LaunchedEffect(navigator, jumps) {
    val current = navigator ?: return@LaunchedEffect
    jumps.collect { locator -> current.go(locator) }
  }
  val highlights = book.highlights
  LaunchedEffect(navigator, highlights) {
    navigator?.applyDecorations(
      highlights.map { highlight ->
        Decoration(
          id = highlight.id,
          locator = highlight.locator,
          style = Decoration.Style.Highlight(tint = highlight.color.ink().toArgb()),
        )
      },
      HIGHLIGHTS,
    )
  }
  val markTint = (pageColors?.highlight ?: MaterialTheme.colorScheme.primaryContainer).toArgb()
  val searchMatch = book.searchMatch
  LaunchedEffect(navigator, searchMatch) {
    navigator?.applyDecorations(
      listOfNotNull(
        searchMatch?.let {
          Decoration(
            id = "match",
            locator = it,
            style = Decoration.Style.Highlight(tint = markTint),
          )
        },
      ),
      SEARCH,
    )
  }
  val readingAloud = book.readingAloud
  LaunchedEffect(navigator, readingAloud) {
    val current = navigator ?: return@LaunchedEffect
    current.applyDecorations(
      listOfNotNull(
        readingAloud?.let {
          Decoration(
            id = "spoken",
            locator = it,
            style = Decoration.Style.Highlight(tint = markTint),
          )
        },
      ),
      READ_ALOUD,
    )
    // turns the page when the reading goes on on the next one
    if (readingAloud != null) current.go(readingAloud)
  }
}

private fun EpubNavigatorFragment.locatorAtEnd(): Boolean =
  (currentLocator.value.locations.totalProgression ?: 0.0) >= 0.999

/**
 * Scrolls the text a screen less a line, or goes on to the next or previous chapter at its end.
 * Readium only turns whole chapters in the scroll mode.
 */
private suspend fun scrollStep(
  navigator: EpubNavigatorFragment,
  step: Int,
  smooth: Boolean,
) {
  val behavior = if (smooth) "smooth" else "auto"
  val script =
    """
    (function() {
      var s = document.scrollingElement;
      var line = parseFloat(getComputedStyle(document.body).lineHeight) || 24;
      if ($step > 0 && s.scrollTop + s.clientHeight >= s.scrollHeight - 1) return false;
      if ($step < 0 && s.scrollTop <= 0) return false;
      s.scrollBy({ top: $step * Math.max(s.clientHeight - line, line), behavior: '$behavior' });
      return true;
    })();
  """
      .trimIndent()
  if (navigator.evaluateJavascript(script) != "true") {
    val _ =
      if (step > 0) navigator.goForward(animated = false)
      else navigator.goBackward(animated = false)
  }
}

/**
 * Without a [velocity] a touch starts and the web view remembers where. With one, in dp a second
 * and positive down the book, the touch ended and the text scrolls on so it moved whole screens.
 */
private suspend fun snapToScreen(
  navigator: EpubNavigatorFragment,
  velocity: Float?,
) {
  val script =
    if (velocity == null) {
      "window.pageturnerTouchTop = document.scrollingElement.scrollTop;"
    } else {
      snapScript(velocity)
    }
  val _ = navigator.evaluateJavascript(script)
}

/** Mirrors [snapDistance], which does the same for a PDF. */
private fun snapScript(velocity: Float): String {
  val round =
    when {
      velocity > MIN_SNAP_VELOCITY -> "ceil"
      velocity < -MIN_SNAP_VELOCITY -> "floor"
      else -> "round"
    }
  return """
    (function() {
      var s = document.scrollingElement;
      var start = window.pageturnerTouchTop;
      if (start === undefined) return;
      var line = parseFloat(getComputedStyle(document.body).lineHeight) || 24;
      var screen = Math.max(s.clientHeight - line, line);
      var screens = Math.$round((s.scrollTop - start) / screen);
      s.scrollTo({ top: start + screens * screen, behavior: 'smooth' });
    })();
  """
    .trimIndent()
}

/**
 * Scrolls the text [speed] CSS pixels, which are dp, a second in the web view, and says whether
 * it's at the end of the chapter. It stops when it isn't called again within a second, so a chapter
 * that's no longer shown stops too.
 */
private fun autoScrollScript(speed: Int): String =
  """
  (function() {
    var s = document.scrollingElement;
    var a = window.pageturnerAutoScroll || (window.pageturnerAutoScroll = { running: false });
    a.speed = $speed;
    a.until = Date.now() + 1000;
    if (!a.running && a.speed > 0) {
      a.running = true;
      a.last = 0;
      a.carry = 0;
      var frame = function(time) {
        if (a.speed <= 0 || Date.now() > a.until) {
          a.running = false;
          return;
        }
        if (a.last) {
          a.carry += a.speed * (time - a.last) / 1000;
          var whole = Math.floor(a.carry);
          if (whole >= 1) {
            s.scrollTop += whole;
            a.carry -= whole;
          }
        }
        a.last = time;
        requestAnimationFrame(frame);
      };
      requestAnimationFrame(frame);
    }
    return s.scrollTop + s.clientHeight >= s.scrollHeight - 1;
  })();
"""
    .trimIndent()

private const val MIN_SNAP_VELOCITY = 400F
private const val HIGHLIGHTS = "highlights"
private const val SEARCH = "search"
private const val READ_ALOUD = "read_aloud"

/**
 * What Readium has no setting for, as CSS. Like its own settings, it gives way to the publisher.
 */
internal fun ReaderSettings.extraStyles(): String {
  if (publisherStyles) return ""
  return buildString {
    if (textAlign == ReaderTextAlign.Center) {
      appendLine("body, body p, body li { text-align: center !important; }")
    }
    if (!ligatures) {
      appendLine("body, body * { font-variant-ligatures: none !important; }")
    }
  }
}

/**
 * Readium adds the style sheets of its decorations to every page, which is the one way to add CSS
 * to the book without changing its files.
 */
private fun decorationTemplates(
  highlightAlpha: Double,
  extraStyles: String,
): HtmlDecorationTemplates {
  val templates = HtmlDecorationTemplates.defaultTemplates(alpha = highlightAlpha)
  val highlight = templates[Decoration.Style.Highlight::class]
  if (highlight != null && extraStyles.isNotEmpty()) {
    templates[Decoration.Style.Highlight::class] =
      highlight.copy(stylesheet = highlight.stylesheet.orEmpty() + "\n" + extraStyles)
  }
  return templates
}

@Composable
private fun <T> settled(value: T): T {
  var settled by remember { mutableStateOf(value) }
  LaunchedEffect(value) {
    delay(600)
    settled = value
  }
  return settled
}

@Composable
private fun ReaderSettings.epubPreferences(
  colors: PageColors?,
  twoPages: Boolean,
): EpubPreferences {
  val paper = colors?.paper ?: MaterialTheme.colorScheme.surface
  val ink = colors?.ink ?: MaterialTheme.colorScheme.onSurface
  val sepia = shownTheme() == ReaderTheme.Sepia
  return EpubPreferences(
    backgroundColor = ReadiumColor(paper.toArgb()),
    textColor = ReadiumColor(ink.toArgb()),
    theme =
      when {
        sepia -> ReadiumTheme.SEPIA
        paper.luminance() < 0.5F -> ReadiumTheme.DARK
        else -> ReadiumTheme.LIGHT
      },
    // only applies to dark pages
    imageFilter =
      when (imageFilter) {
        ReaderImageFilter.Original -> null
        ReaderImageFilter.Dimmed -> ImageFilter.DARKEN
        ReaderImageFilter.Inverted -> ImageFilter.INVERT
      },
    fontFamily = readiumFontFamily(),
    // the web view's text is 16 px at 100 %
    fontSize = textSize / 16.0,
    // Readium's weight is a multiple of the regular one
    fontWeight = fontWeight?.takeUnless { publisherStyles }?.let { it / 400.0 },
    // the settings below only apply without the publisher's styles
    lineHeight = lineSpacing.toDouble(),
    // Readium halves it
    letterSpacing = letterSpacing?.let { it * 2.0 },
    wordSpacing = wordSpacing?.toDouble(),
    paragraphSpacing = paragraphSpacing?.let { it * lineSpacing.toDouble() },
    paragraphIndent = paragraphIndent?.toDouble(),
    textAlign =
      when (textAlign) {
        ReaderTextAlign.Left -> ReadiumTextAlign.LEFT
        ReaderTextAlign.Right -> ReadiumTextAlign.RIGHT
        ReaderTextAlign.Justify -> ReadiumTextAlign.JUSTIFY
        // see extraStyles
        ReaderTextAlign.Center,
        null -> null
      },
    // at their defaults, these leave it to the book
    hyphens = hyphens.takeIf { it },
    ligatures = ligatures.takeUnless { it },
    // Readium's margins are 20 px at 1
    pageMargins = margin / 20.0,
    publisherStyles = publisherStyles,
    scroll = readingMode == ReadingMode.Scroll,
    columnCount = if (twoPages) ColumnCount.TWO else ColumnCount.ONE,
    // the same choice for books with fixed pages
    spread = if (twoPages) Spread.ALWAYS else Spread.NEVER,
  )
}

internal fun openInBrowser(
  context: Context,
  url: AbsoluteUrl,
) {
  val intent = Intent(Intent.ACTION_VIEW, url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
  try {
    context.startActivity(intent)
  } catch (e: ActivityNotFoundException) {
    // not the exception, its message holds the link
    Logger.w("No app opens the link")
  } catch (_: SecurityException) {
    Logger.w("Android denied opening the link")
  }
}

/** The page bar of an EPUB, with Readium's positions as the pages. */
@Composable
internal fun BoxScope.ReadiumPageBar(
  book: ReadiumBook,
  settings: ReaderSettings,
  characters: Int,
  pace: ReadingPace,
  visible: Boolean,
  readAloudControls: @Composable () -> Unit,
  onJump: (Locator) -> Unit,
) {
  if (book.positions.isEmpty()) return
  BottomBar(
    visible = visible,
    settings = settings,
    readAloudControls = readAloudControls,
  ) {
    val current = book.positionIndex(book.locator)
    val chapters = remember(book) { book.chapterStarts.map { fractionOf(it, book.positions.size) } }
    val marks =
      if (settings.progressMarks) {
        val bookmarks = book.bookmarks
        val highlights = book.highlights
        remember(book, chapters, bookmarks, highlights) {
          BarMarks(
            chapters = chapters,
            bookmarks = bookmarks.map { fractionOf(book.positionIndex(it), book.positions.size) },
            highlights =
              highlights.map { fractionOf(book.positionIndex(it.locator), book.positions.size) },
          )
        }
      } else {
        null
      }
    PageBar(
      pageCount = book.positions.size,
      currentIndex = current,
      chapterTitle = { index -> book.chapterTitle(book.positions[index]).orEmpty() },
      progress = { index ->
        book.readingProgress(
          index = index,
          locator = book.locator.takeIf { index == current },
          bodyOnly = settings.progressBodyOnly,
          characters = characters,
          pace = pace,
        )
      },
      style = settings.progressBar,
      chapters = chapters,
      marks = marks,
      confirmJumpPages = settings.confirmJumpPages,
      onJump = { index -> onJump(book.positions[index]) },
    )
  }
}

/**
 * The chapter and what [ReaderSettings.footer] picks under the pages, and with
 * [ProgressVisibility.Always] a thin line of the book's progress.
 */
@Composable
internal fun ReadiumFooter(
  book: ReadiumBook,
  settings: ReaderSettings,
  characters: Int,
  pace: ReadingPace,
  modifier: Modifier = Modifier,
) {
  if (book.positions.isEmpty()) return
  val current = book.positionIndex(book.locator)
  val progress =
    book.readingProgress(
      index = current,
      locator = book.locator,
      bodyOnly = settings.progressBodyOnly,
      characters = characters,
      pace = pace,
    )
  val chapters = remember(book) { book.chapterStarts.map { fractionOf(it, book.positions.size) } }
  ReaderPageTheme(settings.pageColors()) {
    Column(
      modifier
        .background(MaterialTheme.colorScheme.surface)
        .padding(horizontal = settings.margin.dp),
    ) {
      val always = settings.progressVisibility == ProgressVisibility.Always
      PageFooter(
        chapter = book.locator?.let { book.chapterTitle(it) }.orEmpty(),
        footer = if (always) footerText(settings.footer, progress) else null,
        settings = settings,
        modifier = Modifier.height(28.dp),
      )
      if (always) {
        ProgressLine(
          fraction = progress.bookFraction,
          style = settings.progressBar,
          chapters = chapters,
          color = MaterialTheme.colorScheme.onSurface,
          modifier = Modifier.padding(bottom = 6.dp),
        )
      }
    }
  }
}

@Composable
internal fun ReadiumContentsSheet(
  // the size of the reader's controls
  scale: Float,
  book: ReadiumBook,
  onJump: (Locator) -> Unit,
  onBookmarkDelete: (Locator) -> Unit,
  onHighlightDelete: (LocatedHighlight) -> Unit,
  highlightOpacity: Float,
  onDismiss: () -> Unit,
) {
  val tabs = ContentsTab.entries
  var selectedTab by rememberSaveable { mutableStateOf(ContentsTab.Contents) }
  ModalBottomSheet(onDismissRequest = onDismiss) {
    ScaledControls(scale) {
      PrimaryTabRow(selectedTabIndex = tabs.indexOf(selectedTab).coerceAtLeast(0)) {
        tabs.forEach { tab ->
          Tab(
            selected = tab == selectedTab,
            onClick = { selectedTab = tab },
            text = { Text(tabTitle(tab)) },
          )
        }
      }
      when (selectedTab) {
        ContentsTab.Contents -> ReadiumChapters(book, onJump)
        ContentsTab.Bookmarks -> ReadiumBookmarks(book, onJump, onBookmarkDelete)
        ContentsTab.Highlights ->
          ReadiumHighlights(book, highlightOpacity, onJump, onHighlightDelete)
      }
    }
  }
}

@Composable
private fun ReadiumChapters(
  book: ReadiumBook,
  onJump: (Locator) -> Unit,
) {
  val currentChapter = book.locator?.let { book.chapterTitle(it) }
  LazyColumn {
    itemsIndexed(book.tableOfContents) { index, entry ->
      val depth = entry.first
      val link = entry.second
      val current = link.title != null && link.title == currentChapter
      Text(
        text = link.title ?: stringResource(StringsR.string.reader_chapter, index + 1),
        style = MaterialTheme.typography.bodyLarge.bookText(),
        fontWeight = if (current) FontWeight.Bold else null,
        modifier =
          Modifier.fillMaxWidth()
            .clickable { book.publication.locatorFromLink(link)?.let(onJump) }
            .background(
              if (current) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
            )
            .padding(start = 24.dp + 16.dp * depth, end = 24.dp, top = 14.dp, bottom = 14.dp),
      )
    }
  }
}

@Composable
private fun ReadiumBookmarks(
  book: ReadiumBook,
  onJump: (Locator) -> Unit,
  onBookmarkDelete: (Locator) -> Unit,
) {
  if (book.bookmarks.isEmpty()) {
    EmptyMarks(stringResource(StringsR.string.reader_bookmarks_empty))
    return
  }
  val deleteLabel = stringResource(StringsR.string.reader_bookmark_delete)
  val pageCount = book.positions.size
  LazyColumn {
    items(book.bookmarks) { bookmark ->
      val page = book.positionIndex(bookmark) + 1
      MarkRow(
        title =
          book.chapterTitle(bookmark)
            ?: stringResource(StringsR.string.reader_page, page, pageCount),
        text = AnnotatedString(stringResource(StringsR.string.reader_page, page, pageCount)),
        deleteLabel = deleteLabel,
        onClick = { onJump(bookmark) },
        onDelete = { onBookmarkDelete(bookmark) },
      )
    }
  }
}

@Composable
private fun ReadiumHighlights(
  book: ReadiumBook,
  opacity: Float,
  onJump: (Locator) -> Unit,
  onHighlightDelete: (LocatedHighlight) -> Unit,
) {
  if (book.highlights.isEmpty()) {
    EmptyMarks(stringResource(StringsR.string.reader_highlights_empty))
    return
  }
  val deleteLabel = stringResource(StringsR.string.reader_highlight_delete)
  LazyColumn {
    item {
      ShareHighlightsButton(book.publication.metadata.title.orEmpty()) {
        book.highlights.map { highlight ->
          ExportedHighlight(
            chapter = book.chapterTitle(highlight.locator),
            quote = highlight.locator.text.highlight.orEmpty(),
            note = highlight.note,
          )
        }
      }
    }
    items(book.highlights) { highlight ->
      val quote = highlight.locator.text.highlight.orEmpty().replace('\n', ' ')
      MarkRow(
        title = book.chapterTitle(highlight.locator).orEmpty(),
        text =
          buildAnnotatedString {
            withStyle(SpanStyle(background = highlight.color.background(opacity))) { append(quote) }
          },
        note = highlight.note,
        deleteLabel = deleteLabel,
        onClick = { onJump(highlight.locator) },
        onDelete = { onHighlightDelete(highlight) },
      )
    }
  }
}
