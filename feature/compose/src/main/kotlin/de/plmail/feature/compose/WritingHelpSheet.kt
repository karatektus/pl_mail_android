package de.plmail.feature.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import de.plmail.core.designsystem.AiLabel
import de.plmail.core.designsystem.AiPendingDots
import de.plmail.core.designsystem.AiSheet
import de.plmail.core.designsystem.PlMailTheme

/**
 * "Help me write" (#184): the web composer's writing help as a sheet. The tasks the server offers,
 * this attempt's instructions, and the model's answer in the AI look, which goes into the message
 * only on Insert or Replace.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WritingHelpSheet(
    help: WritingHelp,
    tasks: List<String>,
    onTask: (String) -> Unit,
    onNote: (String) -> Unit,
    onStop: () -> Unit,
    onAccept: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
        containerColor = PlMailTheme.colors.surface,
    ) {
        WritingHelpContent(
            help = help,
            tasks = tasks,
            onTask = onTask,
            onNote = onNote,
            onStop = onStop,
            onAccept = onAccept,
            onDiscard = onDismiss,
        )
    }
}

/** The sheet's inside, apart from the sheet so a screenshot test can draw it. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun WritingHelpContent(
    help: WritingHelp,
    tasks: List<String>,
    onTask: (String) -> Unit,
    onNote: (String) -> Unit,
    onStop: () -> Unit,
    onAccept: () -> Unit,
    onDiscard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = PlMailTheme.spacing
    var showsNote by rememberSaveable { mutableStateOf(help.isNoteEdited) }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.medium)
                .padding(bottom = spacing.medium)
                .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(spacing.small),
    ) {
        AiLabel(
            text = stringResource(R.string.compose_ai_label),
            style = MaterialTheme.typography.titleMedium,
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(spacing.tiny),
            verticalArrangement = Arrangement.spacedBy(spacing.tiny),
        ) {
            tasks.forEach { task ->
                FilterChip(
                    selected = help.task == task,
                    onClick = { onTask(task) },
                    enabled = !help.isRunning,
                    label = { Text(taskLabel(task)) },
                )
            }
        }

        TextButton(onClick = { showsNote = !showsNote }) {
            Text(stringResource(R.string.compose_ai_prompt_toggle))
        }

        if (showsNote) {
            OutlinedTextField(
                value = help.note,
                onValueChange = onNote,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.compose_ai_prompt_label)) },
                placeholder = { Text(stringResource(R.string.compose_ai_prompt_placeholder)) },
                supportingText = { Text(stringResource(R.string.compose_ai_prompt_hint)) },
                minLines = 2,
            )
        }

        if (help.status != null) {
            Answer(help)
        }

        // Wrapping rather than squeezing: "Meinen Text ersetzen" beside "Nochmal versuchen" does
        // not fit a phone's width, and a squeezed button breaks its label mid-word.
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing.small, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(spacing.tiny),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                help.isRunning ->
                    OutlinedButton(onClick = onStop) {
                        Text(stringResource(R.string.compose_ai_stop))
                    }

                help.task != null -> {
                    TextButton(onClick = onDiscard) {
                        Text(stringResource(R.string.compose_ai_discard))
                    }
                    OutlinedButton(onClick = { help.task.let(onTask) }) {
                        Text(stringResource(R.string.compose_ai_again))
                    }
                    if (help.text.isNotBlank()) {
                        Button(onClick = onAccept) {
                            Text(
                                stringResource(
                                    if (help.replacesDraft) R.string.compose_ai_replace
                                    else R.string.compose_ai_insert
                                )
                            )
                        }
                    }
                }
            }
        }

        Text(
            text = stringResource(R.string.compose_ai_disclaimer),
            style = MaterialTheme.typography.bodySmall,
            color = PlMailTheme.colors.inkMuted,
        )
    }
}

/** The model's answer so far, in the AI sheet, or why there is none. */
@Composable
private fun Answer(help: WritingHelp) {
    val muted = PlMailTheme.colors.inkMuted

    if (help.isFailed && help.text.isBlank()) {
        Text(
            text = errorText(help.error),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
        return
    }

    Text(
        text = stringResource(R.string.compose_ai_preview),
        style = MaterialTheme.typography.labelMedium,
        color = muted,
    )

    AiSheet(tag = stringResource(R.string.compose_ai_tag)) {
        if (help.text.isNotEmpty()) {
            Text(text = help.text.trim(), style = MaterialTheme.typography.bodyLarge)
        }

        if (help.isRunning) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.small),
            ) {
                AiPendingDots()
                Text(
                    text = stringResource(R.string.compose_ai_working),
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                )
            }
        }
    }

    // The model loads on the first request after a while; said, so a silent half-minute is not
    // read as broken.
    if (help.isWaiting) {
        Text(
            text = stringResource(R.string.compose_ai_waiting),
            style = MaterialTheme.typography.bodySmall,
            color = muted,
        )
    }
}

@Composable
private fun taskLabel(task: String): String =
    when (task) {
        "reply" -> stringResource(R.string.compose_ai_task_reply)
        "shorten" -> stringResource(R.string.compose_ai_task_shorten)
        "formal" -> stringResource(R.string.compose_ai_task_formal)
        "proofread" -> stringResource(R.string.compose_ai_task_proofread)
        // A task added on the server after this app: its own name beats hiding it.
        else -> task
    }

@Composable
private fun errorText(kind: String?): String =
    when (kind) {
        "timeout" -> stringResource(R.string.compose_ai_timeout)
        "http_404" -> stringResource(R.string.compose_ai_not_pulled)
        "http_status" -> stringResource(R.string.compose_ai_refused)
        "no_answer",
        "bad_response" -> stringResource(R.string.compose_ai_no_answer)
        "tooShort",
        "empty" -> stringResource(R.string.compose_ai_nothing)
        else -> stringResource(R.string.compose_ai_failed)
    }
