package de.plmail.feature.mail

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.plmail.core.database.AttachmentEntity
import de.plmail.core.database.ThreadEntity
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.feature.mail.reader.AttachmentPreviewDialog
import de.plmail.feature.mail.reader.Attachments
import de.plmail.feature.mail.reader.DEFAULT_SAVE_NAME
import de.plmail.feature.mail.reader.openExternally
import de.plmail.jmap.methods.Integration

/** Which files of a list row to show: those called [name], or all of them. */
data class RowFiles(
    val accountKey: String,
    val threadId: String,
    /** The one email the row is, in a list with a row per email (#106). */
    val emailId: String?,
    val name: String?,
) {
    companion object {
        val Saver: Saver<RowFiles?, Any> =
            listSaver(
                save = { it?.run { listOf(accountKey, threadId, emailId, name) } ?: emptyList() },
                restore = { (account, thread, email, name) ->
                    RowFiles(account!!, thread!!, email, name)
                },
            )
    }
}

fun ThreadEntity.files(name: String?): RowFiles =
    RowFiles(accountKey = accountKey, threadId = threadId, emailId = rowEmailId, name = name)

/**
 * A row's attachments, from the bottom of the list: what a tap on one of its chips opens (#271).
 *
 * The reader's own rows, so a file can be opened, saved to the phone and sent to a connection here
 * exactly as under the message, without opening the conversation and marking it read.
 */
@Composable
fun AttachmentSheet(
    files: RowFiles,
    onDismiss: () -> Unit,
    viewModel: AttachmentSheetViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(files) { viewModel.show(files) }
    LaunchedEffect(viewModel) { viewModel.open.collect { context.openExternally(it) } }

    // The picker hands back a place and nothing else, so what is being saved is
    // remembered here: by uid, which survives the activity being recreated
    // while the picker is in front of it.
    var saving by rememberSaveable { mutableStateOf<String?>(null) }
    val savePicker =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/octet-stream")
        ) { destination ->
            val uid = saving
            saving = null

            // Null is backing out of the picker, which is no failure.
            if (destination != null && uid != null) viewModel.save(files, uid, destination)
        }

    val preview by viewModel.preview.collectAsStateWithLifecycle()

    preview?.let { shown ->
        AttachmentPreviewDialog(
            shown = shown,
            onClose = viewModel::closePreview,
            onOpenWith = { viewModel.openWith(shown.attachment) },
            onSave = {
                saving = shown.attachment.uid
                savePicker.launch(shown.attachment.name ?: DEFAULT_SAVE_NAME)
            },
        )
    }

    AttachmentSheet(
        state = state,
        onOpen = viewModel::openFile,
        onSave = {
            saving = it.uid
            savePicker.launch(it.name ?: DEFAULT_SAVE_NAME)
        },
        onSaveTo = viewModel::saveTo,
        onDismiss = {
            viewModel.close()
            onDismiss()
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AttachmentSheet(
    state: AttachmentSheetState,
    onOpen: (AttachmentEntity) -> Unit,
    onSave: (AttachmentEntity) -> Unit,
    onSaveTo: (AttachmentEntity, Integration) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        // Every file at once, and one Back to leave: with a half-open stop, Back
        // on a full sheet only lowered it.
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = PlMailTheme.colors.surface,
    ) {
        AttachmentSheetContent(state, onOpen, onSave, onSaveTo)
    }
}

@Composable
internal fun AttachmentSheetContent(
    state: AttachmentSheetState,
    onOpen: (AttachmentEntity) -> Unit,
    onSave: (AttachmentEntity) -> Unit,
    onSaveTo: (AttachmentEntity, Integration) -> Unit,
) {
    val theme = PlMailTheme

    Column(
        modifier =
            Modifier.fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = theme.spacing.large)
    ) {
        if (state.files.isNotEmpty()) {
            Text(
                text =
                    pluralStringResource(
                        R.plurals.attachments_title,
                        state.files.size,
                        state.files.size,
                    ),
                style = MaterialTheme.typography.titleMedium,
                color = theme.colors.ink,
                modifier = Modifier.padding(horizontal = theme.spacing.gutter),
            )
        }

        // In the sheet and not in a snackbar: the list's own is behind it.
        state.notice?.let { notice ->
            Text(
                text = notice.text(),
                style = MaterialTheme.typography.bodyMedium,
                color =
                    if (notice is AttachmentNotice.SavedTo) theme.colors.inkMuted
                    else MaterialTheme.colorScheme.error,
                modifier =
                    Modifier.padding(horizontal = theme.spacing.gutter)
                        .padding(top = theme.spacing.small)
                        .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }

        when {
            state.files.isNotEmpty() ->
                Attachments(
                    attachments = state.files,
                    busy = state.busy,
                    onOpen = onOpen,
                    onSave = onSave,
                    saveTargets = state.saveTargets,
                    onSaveTo = onSaveTo,
                )

            state.isLoading ->
                Box(
                    modifier = Modifier.fillMaxWidth().padding(theme.spacing.xLarge),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = theme.colors.accent)
                }

            else ->
                Text(
                    text = stringResource(R.string.attachments_missing),
                    style = MaterialTheme.typography.bodyMedium,
                    color = theme.colors.inkMuted,
                    modifier = Modifier.padding(theme.spacing.gutter),
                )
        }
    }
}

@Composable
private fun AttachmentNotice.text(): String =
    when (this) {
        is AttachmentNotice.SavedTo -> stringResource(R.string.attachment_saved_to, name)
        is AttachmentNotice.OpenFailed ->
            withDetail(stringResource(R.string.attachment_download_failed), detail)
        is AttachmentNotice.SaveFailed ->
            withDetail(stringResource(R.string.attachment_save_failed), detail)
        is AttachmentNotice.SaveToFailed ->
            withDetail(stringResource(R.string.attachment_save_to_failed), detail)
    }

/** The server's own words after ours, as in the reader: this audience runs the server. */
private fun withDetail(message: String, detail: String?): String =
    detail?.takeIf { it.isNotBlank() }?.let { "$message $it" } ?: message
