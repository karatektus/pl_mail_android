package de.plmail.feature.tasks

import android.text.format.DateFormat.is24HourFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.plmail.core.data.TaskEdit
import de.plmail.core.database.TaskEntity
import de.plmail.core.designsystem.PlMailClock
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.jmap.tasks.Task
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * One task, as the web's editor has it (#130): title, steps, due date and time, reminder, repeat,
 * list, notes, and delete.
 *
 * The task's own fields are saved together with Save, as on the web; steps are saved one at a time
 * as they are added, ticked, renamed or deleted, as on the web too, so a step is never lost to a
 * discarded edit of its task. On a read-only list everything is shown and nothing can change.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TaskEditorScreen(
    state: TaskEditorState,
    snackbars: SnackbarHostState,
    onEdit: ((TaskEdit) -> TaskEdit) -> Unit,
    onClose: () -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
    onToggleStep: (TaskEntity, Boolean) -> Unit,
    onAddStep: (String) -> Unit,
    onRenameStep: (TaskEntity, String) -> Unit,
    onDeleteStep: (TaskEntity) -> Unit,
) {
    val theme = PlMailTheme.values
    val draft = state.draft
    val enabled = !state.isReadOnly
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    // The step being typed, held here so Save can add it rather than lose it.
    var newStep by rememberSaveable { mutableStateOf("") }
    val pendingStep = newStep.isNotBlank() && state.task.parentId == null
    val finish = {
        if (pendingStep) {
            onAddStep(newStep)
            newStep = ""
        }
        // Steps are saved as they go, so with nothing else changed this is Done, not Save.
        if (state.isDirty) onSave() else onClose()
    }

    Scaffold(
        modifier = Modifier.fillMaxSize().imePadding(),
        containerColor = theme.colors.surface,
        snackbarHost = { SnackbarHost(snackbars) },
        topBar = {
            TopAppBar(
                colors =
                    TopAppBarDefaults.topAppBarColors(
                        containerColor = theme.colors.surface,
                        scrolledContainerColor = theme.colors.surface,
                        titleContentColor = theme.colors.ink,
                        navigationIconContentColor = theme.colors.inkSoft,
                    ),
                title = {
                    Text(
                        stringResource(
                            if (state.isReadOnly) R.string.tasks_editor_view
                            else R.string.tasks_editor_title
                        )
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Filled.Close, stringResource(R.string.tasks_editor_close))
                    }
                },
                actions = {
                    if (enabled) {
                        TextButton(onClick = finish, enabled = draft.isValid) {
                            Text(
                                stringResource(
                                    if (state.isDirty || pendingStep) R.string.tasks_editor_save
                                    else R.string.tasks_editor_done
                                )
                            )
                        }
                    }
                },
            )
        },
    ) { insets ->
        Column(
            modifier =
                Modifier.fillMaxSize()
                    .padding(insets)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = theme.spacing.gutter, vertical = theme.spacing.small),
            verticalArrangement = Arrangement.spacedBy(theme.spacing.medium),
        ) {
            if (state.isReadOnly) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Outlined.Lock,
                        contentDescription = null,
                        tint = theme.colors.inkMuted,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        stringResource(R.string.tasks_editor_read_only),
                        style = MaterialTheme.typography.bodySmall,
                        color = theme.colors.inkMuted,
                        modifier = Modifier.padding(start = theme.spacing.small),
                    )
                }
            }

            OutlinedTextField(
                value = draft.title,
                onValueChange = { title -> onEdit { it.copy(title = title) } },
                label = { Text(stringResource(R.string.tasks_editor_name)) },
                isError = !draft.isValid,
                enabled = enabled,
                keyboardOptions =
                    KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done,
                    ),
                modifier = Modifier.fillMaxWidth(),
            )

            if (state.task.parentId == null) {
                Steps(
                    state = state,
                    enabled = enabled,
                    newStep = newStep,
                    onNewStep = { newStep = it },
                    onToggle = onToggleStep,
                    onAdd = onAddStep,
                    onRename = onRenameStep,
                    onDelete = onDeleteStep,
                )
            }

            Due(draft, enabled, onEdit)
            Reminder(draft, enabled, onEdit)

            if (state.task.parentId == null) Repeat(draft, enabled, onEdit)

            if (state.moveTargets.size > 1) MoveTo(state, enabled, onEdit)

            OutlinedTextField(
                value = draft.notes,
                onValueChange = { notes -> onEdit { it.copy(notes = notes) } },
                label = { Text(stringResource(R.string.tasks_editor_notes)) },
                enabled = enabled,
                minLines = 3,
                keyboardOptions =
                    KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )

            if (enabled) {
                TextButton(onClick = { confirmDelete = true }) {
                    Icon(
                        Icons.Outlined.Delete,
                        contentDescription = null,
                        tint = theme.colors.danger,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        stringResource(R.string.tasks_editor_delete),
                        color = theme.colors.danger,
                        modifier = Modifier.padding(start = theme.spacing.small),
                    )
                }
            }

            Spacer(Modifier.heightIn(min = theme.spacing.large))
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.tasks_editor_delete_title)) },
            text = {
                Text(
                    stringResource(
                        if (state.steps.isEmpty()) R.string.tasks_editor_delete_body
                        else R.string.tasks_editor_delete_body_steps,
                        state.task.title,
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onDelete()
                    }
                ) {
                    Text(stringResource(R.string.tasks_editor_delete), color = theme.colors.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text(stringResource(R.string.tasks_editor_cancel))
                }
            },
        )
    }
}

/** The task's steps, each saved as it changes, and a field for one more. */
@Composable
private fun Steps(
    state: TaskEditorState,
    enabled: Boolean,
    newStep: String,
    onNewStep: (String) -> Unit,
    onToggle: (TaskEntity, Boolean) -> Unit,
    onAdd: (String) -> Unit,
    onRename: (TaskEntity, String) -> Unit,
    onDelete: (TaskEntity) -> Unit,
) {
    val theme = PlMailTheme.values
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    val add = {
        if (newStep.isNotBlank()) {
            onAdd(newStep)
            onNewStep("")
        }
    }

    Column {
        Label(stringResource(R.string.tasks_editor_steps))

        state.steps.forEach { step ->
            val tickLabel =
                stringResource(
                    if (step.isDone) R.string.tasks_mark_open else R.string.tasks_mark_done,
                    step.title,
                )

            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = theme.spacing.touchTarget),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = { onToggle(step, !step.isDone) },
                    enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = tickLabel },
                ) {
                    Icon(
                        if (step.isDone) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
                        contentDescription = null,
                        tint = if (step.isDone) theme.colors.accent else theme.colors.inkMuted,
                    )
                }

                Text(
                    text = step.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (step.isDone) theme.colors.inkMuted else theme.colors.ink,
                    textDecoration = if (step.isDone) TextDecoration.LineThrough else null,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier =
                        Modifier.weight(1f)
                            .clickable(
                                enabled = enabled,
                                onClickLabel = stringResource(R.string.tasks_editor_rename_step),
                            ) {
                                renaming = step.uid
                            }
                            .padding(vertical = theme.spacing.small),
                )

                if (enabled) {
                    IconButton(onClick = { onDelete(step) }) {
                        Icon(
                            Icons.Filled.Close,
                            stringResource(R.string.tasks_editor_delete_step, step.title),
                            tint = theme.colors.inkMuted,
                        )
                    }
                }
            }
        }

        if (enabled) {
            OutlinedTextField(
                value = newStep,
                onValueChange = onNewStep,
                singleLine = true,
                placeholder = { Text(stringResource(R.string.tasks_editor_add_step)) },
                keyboardOptions =
                    KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done,
                    ),
                keyboardActions = KeyboardActions(onDone = { add() }),
                trailingIcon = {
                    if (newStep.isNotBlank()) {
                        TextButton(onClick = add) { Text(stringResource(R.string.tasks_add)) }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    state.steps
        .firstOrNull { it.uid == renaming }
        ?.let { step ->
            RenameDialog(
                title = step.title,
                onDismiss = { renaming = null },
                onRename = {
                    onRename(step, it)
                    renaming = null
                },
            )
        }
}

@Composable
private fun RenameDialog(title: String, onDismiss: () -> Unit, onRename: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(title) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tasks_editor_rename_step)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                keyboardOptions =
                    KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done,
                    ),
                keyboardActions =
                    KeyboardActions(onDone = { if (text.isNotBlank()) onRename(text) }),
            )
        },
        confirmButton = {
            TextButton(onClick = { onRename(text) }, enabled = text.isNotBlank()) {
                Text(stringResource(R.string.tasks_editor_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.tasks_editor_cancel)) }
        },
    )
}

/** The due day, and a time on it if the user wants one. */
@Composable
private fun Due(draft: TaskEdit, enabled: Boolean, onEdit: ((TaskEdit) -> TaskEdit) -> Unit) {
    val theme = PlMailTheme.values
    var pickingDay by rememberSaveable { mutableStateOf(false) }
    var pickingTime by rememberSaveable { mutableStateOf(false) }
    val day = draft.dueDay

    Column {
        Label(stringResource(R.string.tasks_editor_due))

        Row(horizontalArrangement = Arrangement.spacedBy(theme.spacing.small)) {
            if (day == null) {
                AssistChip(
                    onClick = { pickingDay = true },
                    enabled = enabled,
                    label = { Text(stringResource(R.string.tasks_editor_add_due)) },
                    leadingIcon = { Icon(Icons.Outlined.Event, null, Modifier.size(18.dp)) },
                )
            } else {
                ClearableChip(
                    text = day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)),
                    icon = { Icon(Icons.Outlined.Event, null, Modifier.size(18.dp)) },
                    enabled = enabled,
                    clearLabel = stringResource(R.string.tasks_editor_clear_due),
                    onClick = { pickingDay = true },
                    onClear = { onEdit { it.copy(dueDay = null, dueTime = null) } },
                )

                val time = draft.dueTime
                if (time == null) {
                    AssistChip(
                        onClick = { pickingTime = true },
                        enabled = enabled,
                        label = { Text(stringResource(R.string.tasks_editor_add_time)) },
                        leadingIcon = { Icon(Icons.Outlined.Schedule, null, Modifier.size(18.dp)) },
                    )
                } else {
                    ClearableChip(
                        text = time.format(PlMailClock.time()),
                        icon = { Icon(Icons.Outlined.Schedule, null, Modifier.size(18.dp)) },
                        enabled = enabled,
                        clearLabel = stringResource(R.string.tasks_editor_clear_time),
                        onClick = { pickingTime = true },
                        onClear = { onEdit { it.copy(dueTime = null) } },
                    )
                }
            }
        }
    }

    if (pickingDay) {
        DateDialog(
            date = day ?: LocalDate.now(),
            onDismiss = { pickingDay = false },
            onPicked = { picked -> onEdit { it.copy(dueDay = picked) } },
        )
    }

    if (pickingTime) {
        TimeDialog(
            time = draft.dueTime ?: LocalTime.of(9, 0),
            onDismiss = { pickingTime = false },
            onPicked = { picked -> onEdit { it.copy(dueTime = picked) } },
        )
    }
}

/** The one reminder: a day and a time, chosen one after the other. */
@Composable
private fun Reminder(draft: TaskEdit, enabled: Boolean, onEdit: ((TaskEdit) -> TaskEdit) -> Unit) {
    val zone = ZoneId.systemDefault()
    val at = draft.remindAt?.atZone(zone)?.toLocalDateTime()
    var pickingDay by rememberSaveable { mutableStateOf(false) }
    var pickedDay by rememberSaveable { mutableStateOf<String?>(null) }

    Column {
        Label(stringResource(R.string.tasks_editor_reminder))

        if (at == null) {
            AssistChip(
                onClick = { pickingDay = true },
                enabled = enabled,
                label = { Text(stringResource(R.string.tasks_editor_add_reminder)) },
                leadingIcon = { Icon(Icons.Outlined.Alarm, null, Modifier.size(18.dp)) },
            )
        } else {
            ClearableChip(
                text = at.format(PlMailClock.dateTime()),
                icon = { Icon(Icons.Outlined.Alarm, null, Modifier.size(18.dp)) },
                enabled = enabled,
                clearLabel = stringResource(R.string.tasks_editor_clear_reminder),
                onClick = { pickingDay = true },
                onClear = { onEdit { it.copy(remindAt = null) } },
            )
        }
    }

    if (pickingDay) {
        DateDialog(
            date = at?.toLocalDate() ?: draft.dueDay ?: LocalDate.now(),
            onDismiss = { pickingDay = false },
            onPicked = { pickedDay = it.toString() },
        )
    }

    pickedDay?.let { day ->
        TimeDialog(
            time = at?.toLocalTime() ?: LocalTime.of(9, 0),
            onDismiss = { pickedDay = null },
            onPicked = { time ->
                val instant = LocalDateTime.of(LocalDate.parse(day), time).atZone(zone).toInstant()
                onEdit { it.copy(remindAt = instant) }
            },
        )
    }
}

/** None, or one of the web's four; a rule set elsewhere shows as Custom and is left alone. */
@Composable
private fun Repeat(draft: TaskEdit, enabled: Boolean, onEdit: ((TaskEdit) -> TaskEdit) -> Unit) {
    val theme = PlMailTheme.values
    val choices = buildList {
        add(null)
        addAll(Task.REPEATS)
        if (draft.repeat == Task.REPEAT_CUSTOM) add(Task.REPEAT_CUSTOM)
    }

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Outlined.Repeat,
                contentDescription = null,
                tint = theme.colors.inkMuted,
                modifier = Modifier.size(16.dp),
            )
            Label(stringResource(R.string.tasks_editor_repeat), Modifier.padding(start = 4.dp))
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(theme.spacing.small),
        ) {
            choices.forEach { choice ->
                FilterChip(
                    selected = draft.repeat == choice,
                    onClick = { onEdit { it.copy(repeat = choice) } },
                    enabled = enabled && choice != Task.REPEAT_CUSTOM,
                    label = { Text(stringResource(repeatLabel(choice))) },
                )
            }
        }
    }
}

private fun repeatLabel(choice: String?): Int =
    when (choice) {
        null -> R.string.tasks_repeat_none
        "daily" -> R.string.tasks_repeat_daily
        "weekly" -> R.string.tasks_repeat_weekly
        "monthly" -> R.string.tasks_repeat_monthly
        "yearly" -> R.string.tasks_repeat_yearly
        else -> R.string.tasks_repeat_custom
    }

/** Which list the task is on. */
@Composable
private fun MoveTo(
    state: TaskEditorState,
    enabled: Boolean,
    onEdit: ((TaskEdit) -> TaskEdit) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val current = state.moveTargets.firstOrNull { it.listId == state.draft.listId }

    Column {
        Label(stringResource(R.string.tasks_editor_list))

        AssistChip(
            onClick = { open = true },
            enabled = enabled,
            label = { Text(current?.name ?: stringResource(R.string.tasks_editor_choose_list)) },
        )

        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            state.moveTargets.forEach { list ->
                DropdownMenuItem(
                    text = { Text(list.name) },
                    onClick = {
                        open = false
                        onEdit { it.copy(listId = list.listId) }
                    },
                )
            }
        }
    }
}

@Composable
private fun ClearableChip(
    text: String,
    icon: @Composable () -> Unit,
    enabled: Boolean,
    clearLabel: String,
    onClick: () -> Unit,
    onClear: () -> Unit,
) {
    InputChip(
        selected = true,
        onClick = onClick,
        enabled = enabled,
        label = { Text(text) },
        leadingIcon = icon,
        trailingIcon =
            if (enabled) {
                {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = clearLabel,
                        modifier = Modifier.size(18.dp).clickable(onClick = onClear),
                    )
                }
            } else null,
    )
}

@Composable
private fun Label(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = PlMailTheme.values.colors.inkMuted,
        modifier = modifier.padding(bottom = 4.dp),
    )
}

/**
 * Material's date picker, which speaks epoch milliseconds, converted through UTC both ways: the
 * picker's value is a calendar date with no zone, as the calendar's editor explains.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateDialog(date: LocalDate, onDismiss: () -> Unit, onPicked: (LocalDate) -> Unit) {
    val state =
        rememberDatePickerState(
            initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        )

    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    state.selectedDateMillis?.let {
                        onPicked(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate())
                    }
                    onDismiss()
                }
            ) {
                Text(stringResource(R.string.tasks_editor_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.tasks_editor_cancel)) }
        },
    ) {
        DatePicker(state = state)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(time: LocalTime, onDismiss: () -> Unit, onPicked: (LocalTime) -> Unit) {
    val state =
        rememberTimePickerState(
            initialHour = time.hour,
            initialMinute = time.minute,
            is24Hour = PlMailClock.is24Hour(is24HourFormat(LocalContext.current)),
        )

    AlertDialog(
        onDismissRequest = onDismiss,
        text = { TimePicker(state = state) },
        confirmButton = {
            TextButton(
                onClick = {
                    onPicked(LocalTime.of(state.hour, state.minute))
                    onDismiss()
                }
            ) {
                Text(stringResource(R.string.tasks_editor_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.tasks_editor_cancel)) }
        },
    )
}
