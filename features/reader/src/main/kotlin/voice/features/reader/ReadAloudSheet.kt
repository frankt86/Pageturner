@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package voice.features.reader

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import kotlin.math.roundToInt
import voice.core.strings.R as StringsR

@Composable
internal fun ReadAloudSheet(
  // the size of the reader's controls
  scale: Float,
  voice: VoiceState,
  onVoiceSelect: (NaturalVoice) -> Unit,
  onVoiceDownloadClick: () -> Unit,
  onSpeechRateChange: (Float) -> Unit,
  onSleepTimerSelect: (ReadAloudTimer?) -> Unit,
  onStartClick: () -> Unit,
  onDismiss: () -> Unit,
) {
  ModalBottomSheet(onDismissRequest = onDismiss) {
    ScaledControls(scale) {
      Column(
        Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
      ) {
        Text(
          text = stringResource(StringsR.string.reader_read_aloud),
          style = MaterialTheme.typography.titleLarge,
        )
        VoiceStatusInfo(voice.choice.status)
        if (voice.choice.voices.size > 1) {
          VoicePicker(
            voices = voice.choice.voices,
            selected = voice.choice.selected,
            onSelect = onVoiceSelect,
          )
        }
        val speedTitle = stringResource(StringsR.string.reader_voice_speed)
        val speedText =
          NumberFormat.getNumberInstance()
            .apply { maximumFractionDigits = 1 }
            .format(voice.speechRate) + "×"
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = speedTitle,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1F),
          )
          Text(
            text = speedText,
            style = MaterialTheme.typography.labelLarge,
          )
        }
        val sliderState = rememberSliderState(value = voice.speechRate, trackRange = 0.6F..1.8F)
        Slider(
          state = sliderState,
          onValueChange = {
            sliderState.value = it
            onSpeechRateChange((it * 10).roundToInt() / 10F)
          },
          modifier =
            Modifier.semantics {
              // TalkBack skips a content description that Compose moves to a child of the slider
              text = AnnotatedString(speedTitle)
              stateDescription = speedText
            },
        )
        SleepTimerPicker(selected = voice.sleepTimer, onSelect = onSleepTimerSelect)
        val downloads =
          when (voice.choice.status) {
            VoiceStatus.NotDownloaded,
            VoiceStatus.DownloadFailed,
            VoiceStatus.Unavailable -> true
            VoiceStatus.Checking,
            VoiceStatus.Ready,
            is VoiceStatus.Downloading -> false
          }
        Button(
          onClick = if (downloads) onVoiceDownloadClick else onStartClick,
          enabled = downloads || voice.choice.status == VoiceStatus.Ready,
          shapes = ButtonDefaults.shapes(),
          modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
        ) {
          Text(
            stringResource(
              when (voice.choice.status) {
                VoiceStatus.NotDownloaded -> StringsR.string.book_download_action
                VoiceStatus.DownloadFailed,
                VoiceStatus.Unavailable -> StringsR.string.common_action_try_again
                VoiceStatus.Checking,
                VoiceStatus.Ready,
                is VoiceStatus.Downloading -> StringsR.string.reader_voice_start
              },
            ),
          )
        }
      }
    }
  }
}

@Composable
private fun SleepTimerPicker(
  selected: ReadAloudTimer?,
  onSelect: (ReadAloudTimer?) -> Unit,
) {
  Column {
    Text(
      text = stringResource(StringsR.string.sleep_timer_dialog_title),
      style = MaterialTheme.typography.titleMedium,
      modifier = Modifier.padding(top = 8.dp),
    )
    Row(
      modifier = Modifier.horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      val timers = SLEEP_MINUTES.map { ReadAloudTimer.Minutes(it) } + ReadAloudTimer.EndOfChapter
      timers.forEach { timer ->
        FilterChip(
          selected = timer == selected,
          onClick = { onSelect(timer.takeIf { it != selected }) },
          label = {
            Text(
              when (timer) {
                is ReadAloudTimer.Minutes ->
                  pluralStringResource(
                    StringsR.plurals.duration_minutes,
                    timer.minutes,
                    timer.minutes,
                  )
                ReadAloudTimer.EndOfChapter ->
                  stringResource(StringsR.string.sleep_timer_end_of_chapter)
              },
            )
          },
        )
      }
    }
  }
}

private val SLEEP_MINUTES = listOf(15, 30, 45, 60)

@Composable
private fun VoicePicker(
  voices: List<NaturalVoice>,
  selected: NaturalVoice?,
  onSelect: (NaturalVoice) -> Unit,
) {
  val genders =
    voices.withIndex().groupBy { (_, voice) -> voice.gender }.toList().sortedBy { it.first }
  Column(Modifier.padding(bottom = 8.dp)) {
    genders.forEach { (gender, voicesOfGender) ->
      val title =
        when (gender) {
          NaturalVoice.Gender.Female -> StringsR.string.reader_voice_female
          NaturalVoice.Gender.Male -> StringsR.string.reader_voice_male
          NaturalVoice.Gender.Unknown -> null
        }
      if (title != null) {
        Text(
          text = stringResource(title),
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(top = 4.dp),
        )
      }
      Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        voicesOfGender.forEach { (index, voice) ->
          FilterChip(
            selected = voice == selected,
            onClick = { onSelect(voice) },
            // ux: Google only names its voices "star02" and the like
            label = { Text(stringResource(StringsR.string.reader_voice_number, index + 1)) },
          )
        }
      }
    }
  }
}

@Composable
private fun VoiceStatusInfo(status: VoiceStatus) {
  Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
    Text(
      text = stringResource(StringsR.string.reader_voice_natural),
      style = MaterialTheme.typography.titleMedium,
    )
    val progress = (status as? VoiceStatus.Downloading)?.progress
    val info =
      when (status) {
        VoiceStatus.Checking,
        VoiceStatus.Ready -> null
        VoiceStatus.Unavailable -> stringResource(StringsR.string.reader_read_aloud_unavailable)
        VoiceStatus.NotDownloaded -> stringResource(StringsR.string.reader_voice_natural_summary)
        VoiceStatus.DownloadFailed -> stringResource(StringsR.string.reader_voice_natural_failed)
        is VoiceStatus.Downloading ->
          if (progress == null) {
            stringResource(StringsR.string.download_notification_title)
          } else {
            stringResource(
              StringsR.string.reader_voice_natural_downloading,
              (progress * 100).toInt(),
            )
          }
      }
    if (info != null) {
      Text(
        text = info,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    if (status is VoiceStatus.Downloading) {
      val modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
      if (progress == null) {
        LinearProgressIndicator(modifier = modifier, gapSize = 0.dp)
      } else {
        LinearProgressIndicator(
          progress = { progress },
          modifier = modifier,
          gapSize = 0.dp,
          drawStopIndicator = {},
        )
      }
    }
  }
}
