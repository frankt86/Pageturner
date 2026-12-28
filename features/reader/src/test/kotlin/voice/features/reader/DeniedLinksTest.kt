package voice.features.reader

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import kotlin.test.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.util.AbsoluteUrl

@RunWith(AndroidJUnit4::class)
class DeniedLinksTest {

  private val context = mockk<Context>(relaxUnitFun = true)

  @Test
  fun `the reader stays open when Android denies a link in a book`() {
    every { context.startActivity(any()) } throws SecurityException()

    openInBrowser(context, AbsoluteUrl("https://example.com/note")!!)

    verify(exactly = 1) {
      context.startActivity(match { it.dataString == "https://example.com/note" })
    }
  }

  @Test
  fun `the reader stays open when Android denies the store and the browser`() {
    every { context.startActivity(match { it.data?.scheme == "market" }) } throws
      ActivityNotFoundException()
    every { context.startActivity(match { it.data?.scheme == "https" }) } throws SecurityException()

    openSpeechServiceInStore(context)

    verifyOrder {
      context.startActivity(match { it.data?.scheme == "market" })
      context.startActivity(match { it.data?.scheme == "https" })
    }
  }

  @Test
  fun `a denied dictionary falls back to a web search`() {
    every { context.startActivity(match { it.action == Intent.ACTION_PROCESS_TEXT }) } throws
      SecurityException()

    lookUp(context, "word")

    verifyOrder {
      context.startActivity(match { it.action == Intent.ACTION_PROCESS_TEXT })
      context.startActivity(match { it.action == Intent.ACTION_WEB_SEARCH })
    }
  }
}
