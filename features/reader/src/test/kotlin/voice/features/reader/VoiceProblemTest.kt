package voice.features.reader

import android.app.Application
import android.content.Intent
import android.content.pm.PackageInfo
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class VoiceProblemTest {

  private val application: Application = ApplicationProvider.getApplicationContext()

  @Test
  fun `an old or missing speech service can be updated, the rest can't`() {
    assertEquals(
      expected =
        listOf(
          VoiceProblem.Cause.Unsupported,
          VoiceProblem.Cause.Temporary,
          VoiceProblem.Cause.Temporary,
          VoiceProblem.Cause.Unsupported,
          VoiceProblem.Cause.Unsupported,
          VoiceProblem.Cause.Unsupported,
          VoiceProblem.Cause.SpeechServiceTooOld,
          VoiceProblem.Cause.SpeechServiceTooOld,
          VoiceProblem.Cause.Unsupported,
        ),
      actual = (0..8).map(::voiceProblemCause),
    )
  }

  @Test
  fun `the version of the speech service, if there is one`() {
    assertNull(speechServiceVersion(application.packageManager))

    shadowOf(application.packageManager)
      .installPackage(
        PackageInfo().apply {
          packageName = GOOGLE_SPEECH_SERVICE
          versionName = "20260316"
          longVersionCode = 210_600_000
        },
      )

    assertEquals(
      expected = "210600000 (20260316)",
      actual = speechServiceVersion(application.packageManager),
    )
  }

  @Test
  fun `the last problem of the log, without the stack`() {
    val log =
      listOf(
        "Failed to query voice availability",
        "a.b: old",
        "Failed to query voice availability",
        "a.b: UNAVAILABLE",
        "\tat a.b.c(Unknown Source:1)",
        "Caused by: java.lang.SecurityException: Not allowed",
        "\tat a.b.d(Unknown Source:2)",
        "\t... 3 more",
      )

    assertEquals(
      expected =
        "Failed to query voice availability\na.b: UNAVAILABLE\n" +
          "Caused by: java.lang.SecurityException: Not allowed",
      actual = lastProblem(log),
    )
    assertNull(lastProblem(listOf("--------- beginning of main")))
  }

  @Test
  fun `an exception names its causes`() {
    assertEquals(
      expected = "java.lang.IllegalStateException: No voice\njava.io.IOException",
      actual = IllegalStateException("No voice", IOException()).causes(),
    )
  }

  @Test
  fun `the update opens the speech service in the Play Store`() {
    openSpeechServiceInStore(application)

    val intent = shadowOf(application).nextStartedActivity
    assertEquals(expected = Intent.ACTION_VIEW, actual = intent.action)
    assertEquals(
      expected = "market://details?id=com.google.android.tts".toUri(),
      actual = intent.data,
    )
  }
}
