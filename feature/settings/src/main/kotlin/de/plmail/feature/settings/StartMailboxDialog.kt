package de.plmail.feature.settings

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.plmail.core.designsystem.PlMailTheme

/**
 * "Open on" (#282, pl_mail#1403): one list of places, saved as soon as one is tapped, as the web's
 * select saves on change.
 */
@Composable
internal fun StartMailboxDialog(
    onDismiss: () -> Unit,
    viewModel: StartMailboxViewModel = hiltViewModel(),
) {
    val choices by viewModel.choices.collectAsStateWithLifecycle()
    val chosen by viewModel.chosen.collectAsStateWithLifecycle()
    val failed by viewModel.failed.collectAsStateWithLifecycle()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.start_mailbox_title)) },
        text = {
            LazyColumn {
                item {
                    Text(
                        text = stringResource(R.string.start_mailbox_explains),
                        style = MaterialTheme.typography.bodySmall,
                        color = PlMailTheme.colors.inkSoft,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                items(choices, key = { it.value }) { choice ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier =
                            Modifier.fillMaxWidth()
                                .selectable(
                                    selected = choice.value == chosen,
                                    role = Role.RadioButton,
                                    onClick = { viewModel.choose(choice.value) },
                                )
                                .padding(start = (choice.depth * 16).dp),
                    ) {
                        RadioButton(selected = choice.value == chosen, onClick = null)
                        Text(
                            text = choice.label(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 12.dp),
                        )
                    }
                }
                if (failed) {
                    item {
                        Text(
                            text = stringResource(R.string.settings_not_saved),
                            style = MaterialTheme.typography.bodySmall,
                            color = PlMailTheme.colors.danger,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.start_mailbox_done)) }
        },
    )
}

@Composable
private fun StartChoice.label(): String =
    when (kind) {
        StartChoice.Kind.INBOX -> name ?: stringResource(R.string.start_mailbox_inbox)
        StartChoice.Kind.ALL_MAIL -> stringResource(R.string.start_mailbox_all_mail)
        StartChoice.Kind.STARRED -> stringResource(R.string.start_mailbox_starred)
        StartChoice.Kind.LABEL -> name.orEmpty()
    }
