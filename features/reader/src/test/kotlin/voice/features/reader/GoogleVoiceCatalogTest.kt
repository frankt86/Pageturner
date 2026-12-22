package voice.features.reader

import android.app.Application
import android.content.pm.PackageInfo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import voice.core.common.DispatcherProvider

/** Runs the real ML Kit, on a phone where Google's speech service can't answer. */
@RunWith(AndroidJUnit4::class)
class GoogleVoiceCatalogTest {

  private val application: Application = ApplicationProvider.getApplicationContext()
  private val catalog = GoogleVoiceCatalog(application, DispatcherProvider())

  @Test
  fun `a phone without the speech service can install it`() = traced {
    assertEquals(expected = emptyList(), actual = catalog.voices(Locale.US))

    val problem = catalog.problem(Locale.US)

    assertEquals(expected = VoiceProblem.Cause.SpeechServiceTooOld, actual = problem.cause)
    assertContains(problem.detail, "Reason 6")
    assertContains(problem.detail, "Google speech missing")
  }

  @Test
  fun `a phone with an old speech service can update it`() = traced {
    shadowOf(application.packageManager)
      .installPackage(
        PackageInfo().apply {
          packageName = GOOGLE_SPEECH_SERVICE
          versionName = "20260316"
          longVersionCode = 210_600_000
        },
      )

    val problem = catalog.problem(Locale.US)

    assertEquals(expected = VoiceProblem.Cause.SpeechServiceTooOld, actual = problem.cause)
    assertContains(problem.detail, "Reason 7")
    assertContains(problem.detail, "Google speech 210600000 (20260316)")
  }

  private fun traced(block: suspend () -> Unit) = runBlocking {
    try {
      block()
    } catch (e: Throwable) {
      error(e.stackTraceToString().lines().take(40).joinToString(" < ") { it.trim() })
    }
  }
}
