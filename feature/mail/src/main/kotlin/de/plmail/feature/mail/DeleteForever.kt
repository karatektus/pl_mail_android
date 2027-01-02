package de.plmail.feature.mail

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import de.plmail.core.data.PurgeOutcome
import de.plmail.core.designsystem.PlMailTheme

/**
 * The question before Delete forever (#257, pl_mail#1401). Always asked, as on the web: it is the
 * one change in the app with no Undo, and it reaches the mail server too.
 */
@Composable
internal fun DeleteForeverDialog(count: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(pluralStringResource(R.plurals.delete_forever_title, count, count)) },
        text = { Text(stringResource(R.string.delete_forever_explains)) },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onConfirm()
                }
            ) {
                Text(stringResource(R.string.delete_forever), color = PlMailTheme.colors.danger)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.delete_forever_cancel)) }
        },
    )
}

/** What the last Delete forever came to, once. */
@Composable
internal fun PurgeSnackbar(
    notice: PurgeNotice?,
    snackbars: SnackbarHostState,
    onShown: (Long) -> Unit,
) {
    val message =
        when (val outcome = notice?.outcome) {
            null -> ""
            is PurgeOutcome.Purged ->
                pluralStringResource(R.plurals.deleted_forever, outcome.count, outcome.count)
            is PurgeOutcome.Failed ->
                stringResource(R.string.delete_forever_failed) +
                    outcome.reason?.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
        }

    LaunchedEffect(notice?.id) {
        val shown = notice ?: return@LaunchedEffect

        snackbars.showSnackbar(message, duration = SnackbarDuration.Short)
        onShown(shown.id)
    }
}
