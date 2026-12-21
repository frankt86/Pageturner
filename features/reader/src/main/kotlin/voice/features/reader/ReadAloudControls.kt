@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package voice.features.reader

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import voice.core.strings.R as StringsR
import voice.core.ui.R as UiR

@Composable
internal fun ReadAloudControls(
  playing: Boolean,
  onPlayPauseClick: () -> Unit,
  onSkipClick: (forward: Boolean) -> Unit,
  onCloseClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier,
    shape = CircleShape,
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    shadowElevation = 6.dp,
  ) {
    Row(
      modifier = Modifier.padding(4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      IconButton(onClick = { onSkipClick(false) }) {
        Icon(
          painter = painterResource(UiR.drawable.ic_fast_rewind),
          contentDescription = stringResource(StringsR.string.playback_action_rewind),
        )
      }
      FilledIconButton(onClick = onPlayPauseClick, shapes = IconButtonDefaults.shapes()) {
        Icon(
          painter =
            painterResource(if (playing) UiR.drawable.ic_pause else UiR.drawable.ic_play_arrow),
          contentDescription =
            stringResource(
              if (playing) StringsR.string.playback_action_pause
              else StringsR.string.playback_action_play,
            ),
        )
      }
      IconButton(onClick = { onSkipClick(true) }) {
        Icon(
          painter = painterResource(UiR.drawable.ic_fast_forward),
          contentDescription = stringResource(StringsR.string.playback_action_fast_forward),
        )
      }
      IconButton(onClick = onCloseClick) {
        Icon(
          painter = painterResource(UiR.drawable.ic_close),
          contentDescription = stringResource(StringsR.string.reader_stop_reading_aloud),
        )
      }
    }
  }
}
