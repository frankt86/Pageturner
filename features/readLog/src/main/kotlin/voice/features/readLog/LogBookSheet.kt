@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package voice.features.readLog

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material3.LoadingIndicator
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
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
internal fun LogBookSheet(
  book: LogBook,
  isNew: Boolean,
  onChange: (LogBook) -> Unit,
  onSave: () -> Unit,
  onRemove: () -> Unit,
  onDismiss: () -> Unit,
  coverChoices: CoverChoices?,
  onCoverClick: () -> Unit,
  onCoverChoose: (String) -> Unit,
  onPhotoPicked: (Uri) -> Unit,
  onCoverSearchClick: () -> Unit,
  onCoverDismiss: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  var pickDate by rememberSaveable { mutableStateOf(false) }
  val photoPicker =
    rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
      if (uri != null) onPhotoPicked(uri)
    }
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
        CoverButton(
          cover = book.cover,
          onClick = if (coverChoices == null) onCoverClick else onCoverDismiss,
        )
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
      if (coverChoices != null) {
        CoverChoice(
          choices = coverChoices,
          onChoose = onCoverChoose,
          onSearchClick = onCoverSearchClick,
          onPhotoClick = {
            photoPicker.launch(
              PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
          },
        )
      }
      ConnectedChoice(
        options = Shelf.entries,
        selected = book.shelf,
        label = { it.label },
        onSelect = { shelf ->
          onChange(
            if (shelf == Shelf.Finished && book.shelf != Shelf.Finished) {
              book.copy(shelf = shelf, finishedAt = System.currentTimeMillis())
            } else {
              book.copy(shelf = shelf)
            },
          )
        },
      )
      if (book.shelf == Shelf.Finished) {
        DateRow(
          finishedAt = book.finishedAt,
          onClick = { pickDate = true },
          onClear = { onChange(book.copy(finishedAt = null)) },
        )
      }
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
internal fun <T> ConnectedChoice(
  options: List<T>,
  selected: T,
  label: (T) -> Int,
  onSelect: (T) -> Unit,
) {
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
        Text(
          text = stringResource(label(option)),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

@Composable
private fun DateRow(
  finishedAt: Long?,
  onClick: () -> Unit,
  onClear: () -> Unit,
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
      Text(
        text =
          if (finishedAt == null) {
            stringResource(StringsR.string.read_log_no_date)
          } else {
            formatDate(finishedAt)
          },
        style = MaterialTheme.typography.bodyLarge,
      )
    }
    if (finishedAt != null) {
      IconButton(onClick = onClear) {
        Icon(
          painter = painterResource(UiR.drawable.ic_close),
          contentDescription = stringResource(StringsR.string.read_log_date_clear),
        )
      }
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
  finishedAt: Long?,
  onPick: (Long) -> Unit,
  onDismiss: () -> Unit,
) {
  val zone = ZoneId.systemDefault()
  // the picker counts days in UTC
  val state =
    rememberDatePickerState(
      initialSelectedDateMillis =
        Instant.ofEpochMilli(finishedAt ?: System.currentTimeMillis())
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

internal const val COVER_CHOICE_TAG = "readLogCoverChoice"

internal val Shelf.label: Int
  get() =
    when (this) {
      Shelf.Finished -> StringsR.string.read_log_shelf_finished
      Shelf.InProgress -> StringsR.string.read_log_shelf_in_progress
      Shelf.ForLater -> StringsR.string.read_log_shelf_for_later
    }

internal fun formatDate(millis: Long): String =
  Instant.ofEpochMilli(millis)
    .atZone(ZoneId.systemDefault())
    .toLocalDate()
    .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))

@Composable
private fun CoverButton(
  cover: String?,
  onClick: () -> Unit,
) {
  Box(
    modifier =
      Modifier.width(72.dp)
        .clip(MaterialTheme.shapes.small)
        .clickable(
          role = Role.Button,
          onClickLabel = stringResource(StringsR.string.read_log_cover_change),
          onClick = onClick,
        ),
  ) {
    BookCover(cover, Modifier.fillMaxWidth())
    Icon(
      painter = painterResource(UiR.drawable.ic_edit),
      contentDescription = stringResource(StringsR.string.read_log_cover_change),
      tint = MaterialTheme.colorScheme.onPrimaryContainer,
      modifier =
        Modifier.align(Alignment.BottomEnd)
          .padding(4.dp)
          .background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
          .padding(4.dp)
          .size(16.dp),
    )
  }
}

@Composable
private fun CoverChoice(
  choices: CoverChoices,
  onChoose: (String) -> Unit,
  onSearchClick: () -> Unit,
  onPhotoClick: () -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    when (choices) {
      CoverChoices.Loading ->
        Box(Modifier.fillMaxWidth().height(108.dp), contentAlignment = Alignment.Center) {
          LoadingIndicator()
        }
      CoverChoices.Error ->
        Text(
          text = stringResource(StringsR.string.read_log_search_error),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      is CoverChoices.Found ->
        if (choices.covers.isEmpty()) {
          Text(
            text = stringResource(StringsR.string.read_log_cover_none),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        } else {
          LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(choices.covers) { cover ->
              BookCover(
                cover = cover,
                modifier =
                  Modifier.width(72.dp)
                    .testTag(COVER_CHOICE_TAG)
                    .clip(MaterialTheme.shapes.small)
                    .clickable(role = Role.Button) { onChoose(cover) },
              )
            }
          }
        }
    }
    CoverActionButton(
      icon = UiR.drawable.ic_image_search,
      text = stringResource(StringsR.string.book_edit_cover_internet),
      onClick = onSearchClick,
    )
    CoverActionButton(
      icon = UiR.drawable.ic_image,
      text = stringResource(StringsR.string.read_log_cover_photo),
      onClick = onPhotoClick,
    )
  }
}

@Composable
private fun CoverActionButton(
  @DrawableRes icon: Int,
  text: String,
  onClick: () -> Unit,
) {
  OutlinedButton(onClick = onClick, shapes = ButtonDefaults.shapes()) {
    Icon(
      painter = painterResource(icon),
      contentDescription = null,
      modifier = Modifier.size(ButtonDefaults.IconSize),
    )
    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
    Text(text)
  }
}
