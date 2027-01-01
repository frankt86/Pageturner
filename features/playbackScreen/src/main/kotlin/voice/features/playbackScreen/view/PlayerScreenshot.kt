package voice.features.playbackScreen.view

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import voice.core.data.BookId
import voice.core.data.ChapterId
import voice.core.kioskmode.KioskModeDemoData
import voice.core.playback.history.PlaybackPosition
import voice.core.ui.CoverTheme
import voice.core.ui.VoiceTheme
import voice.features.playbackScreen.BookPlayViewState

// rendered by CI into the screenshots of the README and the docs
@Composable
@Preview(widthDp = 411, heightDp = 891)
private fun PlayerScreenshot() {
  val book = KioskModeDemoData.echoesOfTomorrow
  val viewState =
    BookPlayViewState(
      chapterStart = PlaybackPosition(BookId("book"), ChapterId("chapter"), 0),
      chapterName = "The Signal",
      showPreviousNextButtons = true,
      title = book.title,
      author = book.author,
      sleepTimerState = BookPlayViewState.SleepTimerViewState.Disabled,
      playedTime = 17.minutes,
      duration = 42.minutes,
      playing = true,
      cover = null,
      skipSilence = true,
      playbackSpeed = 1.25F,
      volumeBoostActive = false,
      chapterNumber = 12,
      chapterCount = 18,
      bookPlayedTime = 10.hours + 25.minutes,
      bookDuration = 14.hours + 28.minutes,
      chapterSegments = List(18) { 1F / 18 },
      skipAmount = 20.seconds,
      jumpBack = null,
    )
  VoiceTheme {
    CoverTheme(cover = viewState.cover) {
      BookPlayView(
        viewState = viewState,
        bookId = BookId("screenshot"),
        onPlayClick = {},
        onRewindClick = {},
        onFastForwardClick = {},
        onSeek = { _, _ -> },
        onSleepTimerClick = {},
        onBookmarkClick = {},
        onBookmarkLongClick = {},
        onSpeedChangeClick = {},
        onSkipSilenceClick = {},
        onVolumeBoostClick = {},
        onReadEbookClick = {},
        onSkipToNext = {},
        onSkipToPrevious = {},
        onCloseClick = {},
        onBookActionsClick = {},
        onAuthorClick = {},
        onUpNextClick = {},
        onMoreFromFeedClick = {},
        onCurrentChapterClick = {},
        onJumpBack = {},
        onJumpBackExpire = {},
        onTimesChange = {},
      )
    }
  }
}
