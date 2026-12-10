@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package voice.features.readLog

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue.Expanded
import androidx.compose.material3.SheetValue.Hidden
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import voice.core.strings.R as StringsR
import voice.core.ui.R as UiR
import voice.core.ui.bookText

@Composable
internal fun FinishedBookSheet(
  book: FinishedBook,
  isNew: Boolean,
  onChange: (FinishedBook) -> Unit,
  onSave: () -> Unit,
  onRemove: () -> Unit,
  onDismiss: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  var pickDate by rememberSaveable { mutableStateOf(false) }
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState =
      rememberBottomSheetState(
        initialValue = Hidden,
        enabledValues = setOf(Hidden, Expanded),
      ),
  ) {
    Column(
      modifier =
        Modifier.fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 24.dp)
          .padding(bottom = 24.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        BookCover(book.cover, Modifier.width(72.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1F), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            modifier = Modifier.fillMaxWidth(),
            value = book.title,
            onValueChange = { onChange(book.copy(title = it)) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.bookText(),
            label = { Text(stringResource(StringsR.string.book_edit_title_label)) },
            keyboardOptions =
              KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                imeAction = ImeAction.Next,
              ),
          )
          OutlinedTextField(
            modifier = Modifier.fillMaxWidth(),
            value = book.author.orEmpty(),
            onValueChange = { onChange(book.copy(author = it)) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.bookText(),
            label = { Text(stringResource(StringsR.string.book_edit_author_label)) },
            keyboardOptions =
              KeyboardOptions(
                capitalization = KeyboardCapitalization.Words,
                imeAction = ImeAction.Done,
              ),
          )
        }
      }
      FormatChoice(selected = book.format, onSelect = { onChange(book.copy(format = it)) })
      DateRow(finishedAt = book.finishedAt, onClick = { pickDate = true })
      Rating(rating = book.rating, onChange = { onChange(book.copy(rating = it)) })
      Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (!isNew) {
          OutlinedButton(
            onClick = onRemove,
            shapes = ButtonDefaults.shapes(),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error),
            modifier = Modifier.weight(1F).heightIn(min = ButtonDefaults.MediumContainerHeight),
          ) {
            Text(stringResource(StringsR.string.read_log_remove))
          }
        }
        Button(
          onClick = onSave,
          enabled = book.title.isNotBlank(),
          shapes = ButtonDefaults.shapes(),
          modifier = Modifier.weight(1F).heightIn(min = ButtonDefaults.MediumContainerHeight),
        ) {
          Text(stringResource(StringsR.string.common_action_save))
        }
      }
    }
  }
  if (pickDate) {
    FinishedDatePicker(
      finishedAt = book.finishedAt,
      onPick = {
        pickDate = false
        onChange(book.copy(finishedAt = it))
      },
      onDismiss = { pickDate = false },
    )
  }
}

@Composable
private fun FormatChoice(
  selected: ReadFormat,
  onSelect: (ReadFormat) -> Unit,
) {
  val options = ReadFormat.entries
  Row(
    modifier = Modifier.fillMaxWidth().selectableGroup(),
    horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
  ) {
    options.forEachIndexed { index, option ->
      ToggleButton(
        checked = option == selected,
        onCheckedChange = { onSelect(option) },
        shapes =
          when (index) {
            0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
            options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
            else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
          },
        modifier = Modifier.weight(1F).semantics { role = Role.RadioButton },
      ) {
        Text(stringResource(option.label))
      }
    }
  }
}

@Composable
private fun DateRow(
  finishedAt: Long,
  onClick: () -> Unit,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clip(MaterialTheme.shapes.large)
        .clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 56.dp)
        .padding(horizontal = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      painter = painterResource(UiR.drawable.ic_schedule),
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.width(16.dp))
    Column(Modifier.weight(1F)) {
      Text(
        text = stringResource(StringsR.string.read_log_finished_on_label),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(text = formatDate(finishedAt), style = MaterialTheme.typography.bodyLarge)
    }
  }
}

@Composable
private fun Rating(
  rating: Int,
  onChange: (Int) -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.Center,
  ) {
    (1..5).forEach { stars ->
      val description = pluralStringResource(StringsR.plurals.read_log_rating, stars, stars)
      IconButton(
        // a tap on the rating there is takes it away again
        onClick = { onChange(if (stars == rating) 0 else stars) },
        modifier = Modifier.size(56.dp).semantics { selected = stars <= rating },
      ) {
        Icon(
          painter = painterResource(UiR.drawable.ic_star),
          contentDescription = description,
          tint =
            if (stars <= rating) {
              MaterialTheme.colorScheme.primary
            } else {
              MaterialTheme.colorScheme.outlineVariant
            },
          modifier = Modifier.size(36.dp),
        )
      }
    }
  }
}

@Composable
private fun FinishedDatePicker(
  finishedAt: Long,
  onPick: (Long) -> Unit,
  onDismiss: () -> Unit,
) {
  val zone = ZoneId.systemDefault()
  // the picker counts days in UTC
  val state =
    rememberDatePickerState(
      initialSelectedDateMillis =
        Instant.ofEpochMilli(finishedAt)
          .atZone(zone)
          .toLocalDate()
          .atStartOfDay(ZoneOffset.UTC)
          .toInstant()
          .toEpochMilli(),
    )
  DatePickerDialog(
    onDismissRequest = onDismiss,
    confirmButton = {
      TextButton(
        onClick = {
          val picked = state.selectedDateMillis
          if (picked == null) {
            onDismiss()
          } else {
            val day = Instant.ofEpochMilli(picked).atZone(ZoneOffset.UTC).toLocalDate()
            onPick(day.atTime(LocalTime.NOON).atZone(zone).toInstant().toEpochMilli())
          }
        },
      ) {
        Text(stringResource(StringsR.string.common_dialog_confirm))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text(stringResource(StringsR.string.common_dialog_cancel))
      }
    },
  ) {
    DatePicker(state = state)
  }
}

internal val ReadFormat.label: Int
  get() =
    when (this) {
      ReadFormat.Ebook -> StringsR.string.read_log_format_ebook
      ReadFormat.Print -> StringsR.string.read_log_format_print
      ReadFormat.Audiobook -> StringsR.string.read_log_format_audiobook
    }

internal fun formatDate(millis: Long): String =
  Instant.ofEpochMilli(millis)
    .atZone(ZoneId.systemDefault())
    .toLocalDate()
    .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
