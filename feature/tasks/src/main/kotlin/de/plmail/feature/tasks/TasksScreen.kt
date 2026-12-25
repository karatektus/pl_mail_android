package de.plmail.feature.tasks

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.plmail.core.database.TaskEntity
import de.plmail.core.designsystem.PlMailEmptyState
import de.plmail.core.designsystem.PlMailTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Tasks (#130): My Day and the lists, as on the web. A task's steps hang under it; a tick finishes
 * it; the field at the foot adds one to the list on screen, or due today from My Day.
 */
@Composable
fun TasksScreen(
    /** Null when this is its own app: no arrow, and back from the first page leaves the app. */
    onBack: (() -> Unit)?,
    /** A task to open, from a tapped reminder; [onTaskShown] clears it once asked for. */
    taskRequest: TaskRequest? = null,
    onTaskShown: () -> Unit = {},
    viewModel: TasksViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbars = remember { SnackbarHostState() }
    val gone = stringResource(R.string.tasks_reminder_gone)

    LaunchedEffect(taskRequest) {
        val request = taskRequest ?: return@LaunchedEffect
        viewModel.openTask(request.taskId)
        onTaskShown()
    }
    val offline = stringResource(R.string.tasks_offline)

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                TasksEvent.Offline -> snackbars.showSnackbar(offline)
                TasksEvent.TaskGone -> snackbars.showSnackbar(gone)
                is TasksEvent.Failed -> snackbars.showSnackbar(event.message)
            }
        }
    }

    // Back from a list goes to My Day first, as the web's pane does.
    BackHandler(enabled = state.view != TaskView.MyDay) { viewModel.show(TaskView.MyDay) }

    val editor = state.editor
    if (editor != null) {
        var discarding by rememberSaveable { mutableStateOf(false) }
        // Unsaved changes are asked about rather than dropped; nothing changed, it just closes.
        val leave = { if (editor.isDirty) discarding = true else viewModel.close() }

        BackHandler(onBack = leave)

        TaskEditorScreen(
            state = editor,
            snackbars = snackbars,
            onEdit = viewModel::edit,
            onClose = leave,
            onSave = viewModel::save,
            onDelete = viewModel::delete,
            onToggleStep = viewModel::setCompleted,
            onAddStep = viewModel::addStep,
            onRenameStep = viewModel::renameStep,
            onDeleteStep = viewModel::deleteStep,
        )

        if (discarding) {
            AlertDialog(
                onDismissRequest = { discarding = false },
                title = { Text(stringResource(R.string.tasks_editor_discard_title)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            discarding = false
                            viewModel.close()
                        }
                    ) {
                        Text(stringResource(R.string.tasks_editor_discard))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { discarding = false }) {
                        Text(stringResource(R.string.tasks_editor_keep_editing))
                    }
                },
            )
        }
        return
    }

    TasksContent(
        state = state,
        snackbars = snackbars,
        onBack = onBack,
        onShow = viewModel::show,
        onRefresh = viewModel::refresh,
        onToggle = viewModel::setCompleted,
        onToggleDone = viewModel::toggleDone,
        onToggleSteps = viewModel::toggleSteps,
        onAdd = viewModel::add,
        onOpen = viewModel::open,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TasksContent(
    state: TasksUiState,
    snackbars: SnackbarHostState,
    onBack: (() -> Unit)?,
    onShow: (TaskView) -> Unit,
    onRefresh: () -> Unit,
    onToggle: (TaskEntity, Boolean) -> Unit,
    onToggleDone: () -> Unit,
    onToggleSteps: (TaskEntity) -> Unit,
    onAdd: (String) -> Unit,
    onOpen: (TaskEntity) -> Unit = {},
) {
    val theme = PlMailTheme.values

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
                title = { Text(state.title ?: stringResource(R.string.tasks_my_day)) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                stringResource(R.string.tasks_back),
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            state.addTarget?.let { target ->
                QuickAdd(
                    hint =
                        if (state.view == TaskView.MyDay) stringResource(R.string.tasks_add_today)
                        else stringResource(R.string.tasks_add_to, target.name),
                    onAdd = onAdd,
                )
            }
        },
    ) { insets ->
        Column(modifier = Modifier.fillMaxSize().padding(insets)) {
            ViewChips(state, onShow)

            PullToRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                if (state.sections.isEmpty()) {
                    // A LazyColumn even when empty, so the pull still reaches the refresh.
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        item {
                            if (state.isLoaded) {
                                PlMailEmptyState(
                                    icon =
                                        if (state.view == TaskView.MyDay) Icons.Outlined.WbSunny
                                        else Icons.Outlined.TaskAlt,
                                    title =
                                        stringResource(
                                            if (state.view == TaskView.MyDay)
                                                R.string.tasks_my_day_empty
                                            else R.string.tasks_list_empty
                                        ),
                                    modifier = Modifier.padding(top = theme.spacing.xxLarge),
                                )
                            }
                        }
                    }
                } else {
                    TaskSections(state, onToggle, onToggleDone, onToggleSteps, onOpen)
                }
            }
        }
    }
}

@Composable
private fun ViewChips(state: TasksUiState, onShow: (TaskView) -> Unit) {
    val theme = PlMailTheme.values

    Row(
        modifier =
            Modifier.fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = theme.spacing.gutter, vertical = theme.spacing.small),
        horizontalArrangement = Arrangement.spacedBy(theme.spacing.small),
    ) {
        FilterChip(
            selected = state.view == TaskView.MyDay,
            onClick = { onShow(TaskView.MyDay) },
            label = { Text(stringResource(R.string.tasks_my_day)) },
            leadingIcon = { Icon(Icons.Outlined.WbSunny, null, Modifier.size(18.dp)) },
        )

        state.lists.forEach { list ->
            FilterChip(
                selected = (state.view as? TaskView.InList)?.listId == list.listId,
                onClick = { onShow(TaskView.InList(list.listId)) },
                label = { Text(list.name) },
            )
        }
    }
}

@Composable
private fun TaskSections(
    state: TasksUiState,
    onToggle: (TaskEntity, Boolean) -> Unit,
    onToggleDone: () -> Unit,
    onToggleSteps: (TaskEntity) -> Unit,
    onOpen: (TaskEntity) -> Unit,
) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        state.sections.forEach { section ->
            when (section.kind) {
                SectionKind.DONE -> {
                    item(key = "done-header") {
                        DoneHeader(section.rows.size, state.showDone, onToggleDone)
                    }
                    if (!state.showDone) return@forEach
                }
                SectionKind.OVERDUE ->
                    item(key = "overdue-header") { Heading(stringResource(R.string.tasks_overdue)) }
                SectionKind.TODAY ->
                    if (state.sections.any { it.kind == SectionKind.OVERDUE }) {
                        item(key = "today-header") { Heading(stringResource(R.string.tasks_today)) }
                    }
                SectionKind.OPEN -> Unit
            }

            items(section.rows, key = { it.task.uid }) { row ->
                TaskRowItem(
                    row = row,
                    stepsFolded = row.task.uid in state.foldedSteps,
                    onToggle = onToggle,
                    onToggleSteps = onToggleSteps,
                    onOpen = onOpen,
                )
            }
        }
    }
}

@Composable
private fun Heading(text: String) {
    val theme = PlMailTheme.values

    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = theme.colors.inkMuted,
        modifier =
            Modifier.padding(
                start = theme.spacing.gutter,
                end = theme.spacing.gutter,
                top = theme.spacing.large,
                bottom = theme.spacing.tiny,
            ),
    )
}

@Composable
private fun DoneHeader(count: Int, open: Boolean, onToggle: () -> Unit) {
    val theme = PlMailTheme.values
    val label = pluralStringResource(R.plurals.tasks_done_count, count, count)
    val shown = stringResource(if (open) R.string.tasks_expanded else R.string.tasks_collapsed)

    Row(
        modifier =
            Modifier.fillMaxWidth()
                .heightIn(min = theme.spacing.touchTarget)
                .clickable(onClick = onToggle, role = Role.Button)
                .semantics { stateDescription = shown }
                .padding(horizontal = theme.spacing.gutter),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
            contentDescription = null,
            tint = theme.colors.inkMuted,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = theme.colors.inkMuted,
            modifier = Modifier.padding(start = theme.spacing.small),
        )
    }
}

@Composable
private fun TaskRowItem(
    row: TaskRow,
    stepsFolded: Boolean,
    onToggle: (TaskEntity, Boolean) -> Unit,
    onToggleSteps: (TaskEntity) -> Unit,
    onOpen: (TaskEntity) -> Unit,
) {
    val theme = PlMailTheme.values
    val task = row.task
    val openLabel = stringResource(R.string.tasks_open)

    Column {
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .heightIn(min = theme.spacing.touchTarget)
                    .padding(start = theme.spacing.small, end = theme.spacing.gutter),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Tick(task, onToggle)

            Column(
                modifier =
                    Modifier.weight(1f)
                        .clickable(onClickLabel = openLabel) { onOpen(task) }
                        .padding(vertical = theme.spacing.small)
            ) {
                Text(
                    text = task.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (task.isDone) theme.colors.inkMuted else theme.colors.ink,
                    textDecoration = if (task.isDone) TextDecoration.LineThrough else null,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Details(row)
            }

            if (row.steps.isNotEmpty()) {
                IconButton(onClick = { onToggleSteps(task) }) {
                    Icon(
                        if (stepsFolded) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess,
                        stringResource(
                            if (stepsFolded) R.string.tasks_show_steps
                            else R.string.tasks_hide_steps
                        ),
                        tint = theme.colors.inkMuted,
                    )
                }
            }
        }

        if (!stepsFolded) {
            row.steps.forEach { step ->
                Row(
                    modifier =
                        Modifier.fillMaxWidth()
                            .heightIn(min = theme.spacing.touchTarget)
                            .padding(start = theme.spacing.xxLarge, end = theme.spacing.gutter),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Tick(step, onToggle)
                    // A step opens its task: steps are edited there, as on the web.
                    Text(
                        modifier =
                            Modifier.weight(1f)
                                .clickable(onClickLabel = openLabel) { onOpen(task) }
                                .padding(vertical = theme.spacing.small),
                        text = step.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (step.isDone) theme.colors.inkMuted else theme.colors.inkSoft,
                        textDecoration = if (step.isDone) TextDecoration.LineThrough else null,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** The line under a title: due day, list, steps, repeat. Nothing at all when there is nothing. */
@Composable
private fun Details(row: TaskRow) {
    val theme = PlMailTheme.values
    val parts = buildList {
        row.dueDay?.let { add(dueLabel(it, row.isOverdue)) }
        row.listName?.let { add(it) }
        if (row.steps.isNotEmpty()) {
            add(
                pluralStringResource(
                    R.plurals.tasks_steps_progress,
                    row.steps.size,
                    row.stepsDone,
                    row.steps.size,
                )
            )
        }
    }

    if (parts.isEmpty() && !row.task.isRepeating) return

    Row(verticalAlignment = Alignment.CenterVertically) {
        if (row.task.isRepeating) {
            Icon(
                Icons.Outlined.Repeat,
                stringResource(R.string.tasks_repeats),
                modifier = Modifier.size(14.dp).padding(end = 2.dp),
                tint = theme.colors.inkMuted,
            )
        }
        Text(
            text = parts.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = if (row.isOverdue) theme.colors.danger else theme.colors.inkMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun dueLabel(day: LocalDate, overdue: Boolean): String {
    val today = LocalDate.now()

    return when (day) {
        today -> stringResource(R.string.tasks_due_today)
        today.plusDays(1) -> stringResource(R.string.tasks_due_tomorrow)
        else -> {
            val date = day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
            if (overdue) stringResource(R.string.tasks_overdue_since, date)
            else stringResource(R.string.tasks_due_on, date)
        }
    }
}

@Composable
private fun Tick(task: TaskEntity, onToggle: (TaskEntity, Boolean) -> Unit) {
    val theme = PlMailTheme.values
    val label =
        stringResource(
            if (task.isDone) R.string.tasks_mark_open else R.string.tasks_mark_done,
            task.title,
        )

    IconButton(
        onClick = { onToggle(task, !task.isDone) },
        modifier = Modifier.semantics { contentDescription = label },
    ) {
        Icon(
            if (task.isDone) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
            contentDescription = null,
            tint = if (task.isDone) theme.colors.accent else theme.colors.inkMuted,
        )
    }
}

@Composable
private fun QuickAdd(hint: String, onAdd: (String) -> Unit) {
    val theme = PlMailTheme.values
    var text by rememberSaveable { mutableStateOf("") }
    val send = {
        if (text.isNotBlank()) {
            onAdd(text)
            text = ""
        }
    }

    // Above the navigation bar (#279): a Scaffold's bottomBar gets no insets of its own (only a
    // BottomAppBar pads itself), so with edge to edge the field sat under the gesture handle and
    // the three buttons. ReaderActionBar pads itself the same way. The Scaffold's imePadding() has
    // consumed the bar's height by the time the keyboard is open, so this adds nothing then and the
    // field stays on the keyboard.
    Box(
        modifier =
            Modifier.fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = theme.spacing.gutter, vertical = theme.spacing.small)
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            placeholder = { Text(hint) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { send() }),
            trailingIcon = {
                if (text.isNotBlank()) {
                    IconButton(onClick = send) {
                        Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.tasks_add))
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * A task to open, from a tapped reminder. [serial] tells two taps on the same task apart, so the
 * second opens it again after the first was closed.
 */
data class TaskRequest(val taskId: String, val serial: Int)
