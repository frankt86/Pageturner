package voice.app.reader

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
import org.robolectric.annotation.Config
import voice.core.common.DispatcherProvider
import voice.features.reader.GoogleVoiceCatalog
import voice.features.reader.VoiceProblem

/** Runs the real ML Kit, which starts from the manifest of the app. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class GoogleVoiceCatalogTest {

  private val application: Application = ApplicationProvider.getApplicationContext()
  private val catalog = GoogleVoiceCatalog(application, DispatcherProvider())

  private fun problem() = runBlocking {
    assertEquals(expected = emptyList(), actual = catalog.voices(Locale.US))
    catalog.problem(Locale.US)
  }

  @Test
  fun `a phone without the speech service can install it`() {
    val problem = problem()

    assertContains(problem.detail, "Reason 6\nGoogle speech missing")
    assertEquals(expected = VoiceProblem.Cause.SpeechServiceTooOld, actual = problem.cause)
  }

  @Test
  fun `a phone with an old speech service can update it`() {
    shadowOf(application.packageManager)
      .installPackage(
        PackageInfo().apply {
          packageName = "com.google.android.tts"
          versionName = "20260316"
          longVersionCode = 210_600_000
        },
      )

    val problem = problem()

    assertContains(problem.detail, "Reason 7\nGoogle speech 210600000 (20260316)")
    assertEquals(expected = VoiceProblem.Cause.SpeechServiceTooOld, actual = problem.cause)
  }
}
