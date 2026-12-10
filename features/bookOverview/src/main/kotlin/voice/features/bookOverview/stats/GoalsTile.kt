@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package voice.features.bookOverview.stats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import voice.core.strings.R as StringsR
import voice.core.ui.R as UiR

@Composable
internal fun GoalsTile(
  state: GoalsViewState,
  onGoalsChange: (ReadingGoals) -> Unit,
) {
  var editing by rememberSaveable { mutableStateOf(false) }
  val goals = state.goals
  Surface(
    shape = MaterialTheme.shapes.extraLargeIncreased,
    color = MaterialTheme.colorScheme.surfaceContainer,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(Modifier.padding(start = 24.dp, end = 12.dp, top = 8.dp, bottom = 20.dp)) {
      Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
          text = stringResource(StringsR.string.listening_stats_goals_title),
          style = MaterialTheme.typography.titleMedium,
          modifier = Modifier.weight(1F),
        )
        IconButton(onClick = { editing = true }) {
          Icon(
            painterResource(UiR.drawable.ic_edit),
            contentDescription = stringResource(StringsR.string.common_action_edit),
          )
        }
      }
      Column(
        Modifier.padding(end = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        if (goals.dailyMinutes == 0 && goals.yearlyBooks == 0) {
          TextButton(onClick = { editing = true }) {
            Text(stringResource(StringsR.string.listening_stats_goals_set))
          }
        }
        if (goals.dailyMinutes > 0) {
          val minutes = state.today.inWholeMinutes.toInt()
          GoalProgress(
            text =
              stringResource(
                StringsR.string.listening_stats_goals_today,
                minutes,
                goals.dailyMinutes,
              ),
            progress = minutes.toFloat() / goals.dailyMinutes,
          )
        }
        if (goals.yearlyBooks > 0) {
          GoalProgress(
            text =
              stringResource(
                StringsR.string.listening_stats_goals_year,
                state.finishedThisYear,
                goals.yearlyBooks,
              ),
            progress = state.finishedThisYear.toFloat() / goals.yearlyBooks,
          )
        }
      }
    }
    if (editing) {
      GoalsDialog(
        goals = goals,
        onConfirm = {
          editing = false
          onGoalsChange(it)
        },
        onDismiss = { editing = false },
      )
    }
  }
}

@Composable
private fun GoalProgress(
  text: String,
  progress: Float,
) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(text = text, style = MaterialTheme.typography.bodyLarge)
    LinearProgressIndicator(
      progress = { progress.coerceIn(0F, 1F) },
      modifier = Modifier.fillMaxWidth(),
    )
  }
}

@Composable
private fun GoalsDialog(
  goals: ReadingGoals,
  onConfirm: (ReadingGoals) -> Unit,
  onDismiss: () -> Unit,
) {
  var minutes by rememberSaveable { mutableIntStateOf(goals.dailyMinutes) }
  var books by rememberSaveable { mutableIntStateOf(goals.yearlyBooks) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(StringsR.string.listening_stats_goals_title)) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GoalSlider(
          label = stringResource(StringsR.string.listening_stats_goals_daily),
          value = minutes,
          max = MAX_DAILY_MINUTES,
          step = 5,
          onChange = { minutes = it },
        )
        GoalSlider(
          label = stringResource(StringsR.string.listening_stats_goals_yearly),
          value = books,
          max = MAX_YEARLY_BOOKS,
          step = 1,
          onChange = { books = it },
        )
      }
    },
    confirmButton = {
      TextButton(onClick = { onConfirm(ReadingGoals(minutes, books)) }) {
        Text(stringResource(StringsR.string.common_action_save))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text(stringResource(StringsR.string.common_dialog_cancel))
      }
    },
  )
}

@Composable
private fun GoalSlider(
  label: String,
  value: Int,
  max: Int,
  step: Int,
  onChange: (Int) -> Unit,
) {
  val valueText =
    if (value == 0) stringResource(StringsR.string.listening_stats_goals_off) else value.toString()
  Column {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        text = label,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.weight(1F),
      )
      Text(text = valueText, style = MaterialTheme.typography.labelLarge)
    }
    val state = rememberSliderState(value = value.toFloat(), trackRange = 0F..max.toFloat())
    Slider(
      state = state,
      onValueChange = {
        val snapped = (it / step).roundToInt() * step
        state.value = snapped.toFloat()
        onChange(snapped)
      },
    )
  }
}

private const val MAX_DAILY_MINUTES = 180
private const val MAX_YEARLY_BOOKS = 100
