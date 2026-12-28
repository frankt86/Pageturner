package voice.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OpenWebsiteTest {

  @Test
  fun `Pageturner stays open when Android denies a website or no app opens it`() {
    for (failure in listOf(SecurityException(), ActivityNotFoundException())) {
      val context = mockk<Context>()
      every { context.startActivity(any<Intent>()) } throws failure

      context.openWebsite("https://example.com")

      verify(exactly = 1) {
        context.startActivity(match { it.dataString == "https://example.com" })
      }
    }
  }
}
