package voice.features.reader

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import org.junit.runner.RunWith
import voice.core.common.DispatcherProvider

@RunWith(AndroidJUnit4::class)
class OldVoiceFilesTest {

  private val application: Application = ApplicationProvider.getApplicationContext()

  @Test
  fun `the voice of earlier versions is deleted, other files stay`() {
    val model = File(application.filesDir, "voices/kokoro-int8-multi-lang-v1_0/model.int8.onnx")
    val archive = File(application.cacheDir, "kokoro-int8-multi-lang-v1_0.tar.bz2")
    val font = File(application.filesDir, "fonts/serif.ttf")
    listOf(model, archive, font).forEach {
      it.parentFile!!.mkdirs()
      it.writeText("content")
    }

    OldVoiceFiles(DispatcherProvider(io = Dispatchers.Unconfined)).onAppStart(application)

    assertFalse(File(application.filesDir, "voices").exists())
    assertFalse(archive.exists())
    assertTrue(font.exists())
  }
}
