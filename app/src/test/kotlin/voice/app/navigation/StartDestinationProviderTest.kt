package voice.app.navigation

import android.app.Application
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.Json
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import voice.navigation.Destination

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class StartDestinationProviderTest {

  @Test
  fun `a new listener starts with the onboarding`() {
    assertEquals(
      expected = listOf<Destination.Compose>(Destination.OnboardingWelcome),
      actual = newListenerProvider()(Intent()),
    )
  }

  @Test
  fun `a listener whose only book is a free audiobook, a free ebook or from a feed starts in the library`() {
    listOf(
        newListenerProvider(hasFreeBooks = true),
        newListenerProvider(hasFreeEbooks = true),
        newListenerProvider(feeds = mapOf("one" to "Stories")),
      )
      .forEach { provider ->
        assertEquals(
          expected = listOf<Destination.Compose>(Destination.BookOverview),
          actual = provider(Intent()),
        )
      }
  }

  private fun newListenerProvider(
    hasFreeBooks: Boolean = false,
    hasFreeEbooks: Boolean = false,
    feeds: Map<String, String> = emptyMap(),
  ) =
    StartDestinationProvider(
      onboardingCompletedStore = mockk { every { data } returns flowOf(false) },
      audiobookFolders = mockk { coEvery { hasAnyFolders() } returns false },
      currentBookStore = mockk(),
      playerController = mockk(),
      freeBookLibrary =
        mockk {
          every { hasBooks } returns flowOf(hasFreeBooks)
          every { rssSources } returns flowOf(feeds)
        },
      freeEbookLibrary = mockk { every { hasBooks } returns flowOf(hasFreeEbooks) },
      json = Json,
    )
}
