package voice.features.reader

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performTouchInput
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.Rule
import org.junit.runner.RunWith
import voice.core.data.ProgressBarStyle
import voice.core.ui.VoiceTheme

@RunWith(AndroidJUnit4::class)
class ReaderSliderTest {

  @get:Rule val compose = createComposeRule()

  @Test
  fun `TalkBack on a slider of the display sheet says its name, and a swipe moves it`() {
    lateinit var view: View
    var changedTo: Float? = null
    compose.setContent {
      view = LocalView.current
      VoiceTheme {
        SettingSlider(
          label = "Line spacing",
          value = 1.4F,
          range = 1F..2F,
          onValueChange = { changedTo = it },
        )
      }
    }

    val provider = ViewCompat.getAccessibilityDelegate(view)!!.getAccessibilityNodeProvider(view)!!
    val id =
      compose
        .onNode(
          SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo),
          useUnmergedTree = true,
        )
        .fetchSemanticsNode()
        .id
    assertEquals("Line spacing", provider.createAccessibilityNodeInfo(id)!!.text.toString())

    provider.performAction(id, AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD, null)
    compose.waitForIdle()
    assertNotNull(changedTo)
  }

  @Test
  fun `a TalkBack swipe on the page slider of a short book goes one page on`() {
    assertEquals(expected = 2, actual = swipe(AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD))
  }

  @Test
  fun `a TalkBack swipe back on the page slider of a short book goes one page back`() {
    assertEquals(expected = 0, actual = swipe(AccessibilityNodeInfoCompat.ACTION_SCROLL_BACKWARD))
  }

  @Test
  fun `a TalkBack swipe on the page slider of a long book goes on by 5 percent`() {
    assertEquals(
      expected = 51,
      actual = swipe(AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD, pageCount = 1001),
    )
  }

  @Test
  fun `the page turns while the slider is dragged, it still goes to the page picked`() {
    var currentIndex by mutableIntStateOf(0)
    var jumpedTo: Int? = null
    compose.setContent {
      VoiceTheme { Pages(pageCount = 9, currentIndex = currentIndex) { jumpedTo = it } }
    }
    val log = mutableListOf<String>()
    fun note(what: String) {
      val node = slider.fetchSemanticsNode()
      log +=
        "$what: ${shownPage()} ${node.boundsInRoot} ${node.touchBoundsInRoot} " +
          "${node.config[SemanticsProperties.ProgressBarRangeInfo]} jumped=$jumpedTo"
    }
    note("start")
    dragToMiddle()
    note("dragged")
    slider.performTouchInput { up() }
    note("up")
    slider.performTouchInput { down(center) }
    note("down in the middle")
    slider.performTouchInput { moveBy(Offset(60F, 0F)) }
    note("moved 60")
    slider.performTouchInput { moveBy(Offset(60F, 0F)) }
    note("moved 120")
    slider.performTouchInput { up() }
    note("up")
    assertEquals("", log.joinToString(" || "))
    val picked = shownPage()
    assertNotEquals("1 of 9", picked)

    currentIndex = 1
    assertEquals(picked, shownPage())
    slider.performTouchInput { up() }

    compose.waitForIdle()
    assertEquals(picked, "${jumpedTo!! + 1} of 9")
  }

  @Test
  fun `the pages are laid out anew while the slider is dragged, the current page shows again`() {
    var pageCount by mutableIntStateOf(9)
    var jumpedTo: Int? = null
    compose.setContent {
      VoiceTheme { Pages(pageCount = pageCount, currentIndex = 0) { jumpedTo = it } }
    }
    dragToMiddle()
    assertNotEquals("1 of 9", shownPage())

    pageCount = 4
    assertEquals("1 of 4", shownPage())
    slider.performTouchInput { up() }

    compose.waitForIdle()
    assertNull(jumpedTo)
  }

  private val slider
    get() =
      compose.onNode(
        SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo),
        useUnmergedTree = true,
      )

  private fun dragToMiddle() {
    slider.performTouchInput {
      down(centerLeft)
      // platform: the slider only starts to move once the finger moved a bit
      repeat(DRAG_STEPS) { moveBy(Offset(centerX / DRAG_STEPS, 0F)) }
    }
  }

  private fun shownPage(): String =
    slider.fetchSemanticsNode().config[SemanticsProperties.StateDescription]

  private fun swipe(
    action: Int,
    pageCount: Int = 4,
  ): Int? {
    lateinit var view: View
    var jumpedTo: Int? = null
    compose.setContent {
      view = LocalView.current
      VoiceTheme {
        Pages(pageCount = pageCount, currentIndex = 1) { jumpedTo = it }
      }
    }
    val provider = ViewCompat.getAccessibilityDelegate(view)!!.getAccessibilityNodeProvider(view)!!
    provider.performAction(slider.fetchSemanticsNode().id, action, null)
    compose.waitForIdle()
    return jumpedTo
  }

  @Composable
  private fun Pages(
    pageCount: Int,
    currentIndex: Int,
    onJump: (Int) -> Unit,
  ) {
    PageBar(
      pageCount = pageCount,
      currentIndex = currentIndex,
      chapterTitle = { "Launch" },
      progress = {
        ReadingProgress(
          page = currentIndex + 1,
          pageCount = pageCount,
          bookFraction = 0.5F,
          pagesLeftInBook = 1,
        )
      },
      style = ProgressBarStyle.Bar,
      chapters = emptyList(),
      marks = null,
      confirmJumpPages = null,
      onJump = onJump,
    )
  }

  private companion object {
    const val DRAG_STEPS = 10
  }
}
