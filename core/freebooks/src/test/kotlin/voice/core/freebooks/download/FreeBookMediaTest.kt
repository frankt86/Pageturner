package voice.core.freebooks.download

import androidx.core.net.toUri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FreeBookMediaTest {

  private val server = MockWebServer()
  private val episode = "rss://berlin/one"
  private val addresses = mutableMapOf<String, String>()
  private val media =
    FreeBookMedia(
      context = ApplicationProvider.getApplicationContext(),
      okHttpClient = OkHttpClient(),
      rss = { addresses[it] },
    )

  @Before
  fun setUp() {
    server.start()
  }

  @After
  fun tearDown() {
    media.cache.release()
    server.close()
  }

  @Test
  fun `an episode of a feed streams from its current address`() {
    addresses[episode] = server.url("/first.mp3").toString()
    server.enqueue(MockResponse(body = "first"))
    assertEquals(expected = "first", actual = play(episode))

    addresses[episode] = server.url("/second.mp3").toString()
    server.enqueue(MockResponse(body = "second"))
    assertEquals(expected = "second", actual = play(episode))

    assertEquals(
      expected = listOf("/first.mp3", "/second.mp3"),
      actual = List(2) { server.takeRequest().url.encodedPath },
    )
  }

  @Test
  fun `a downloaded episode plays from the device after the feed changed its address`() {
    addresses[episode] = server.url("/first.mp3").toString()
    server.enqueue(MockResponse(body = "first"))
    media
      .downloader(DownloadRequest.Builder(episode, episode.toUri()).build(), Runnable::run)
      .download(null)

    addresses[episode] = server.url("/second.mp3").toString()

    assertEquals(expected = "first", actual = play(episode))
    assertEquals(expected = 1, actual = server.requestCount)
  }

  @Test
  fun `an episode that is gone from its feed fails`() {
    val _ = assertFailsWith<IOException> { play(episode) }
  }

  @Test
  fun `a chapter of a free book plays from its own address`() {
    server.enqueue(MockResponse(body = "chapter"))

    assertEquals(
      expected = "chapter",
      actual = play(server.url("/emma.mp3").toString()),
    )
  }

  private fun play(id: String): String {
    val source = media.playbackDataSourceFactory.createDataSource()
    val _ = source.open(DataSpec(id.toUri()))
    return source.readText().also { source.close() }
  }

  private fun DataSource.readText(): String {
    val text = StringBuilder()
    val buffer = ByteArray(1024)
    while (true) {
      val read = read(buffer, 0, buffer.size)
      if (read < 0) return text.toString()
      text.append(String(buffer, 0, read))
    }
  }
}
