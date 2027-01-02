package de.plmail.feature.mail

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import de.plmail.core.data.IntegrationSave
import de.plmail.core.data.MailRepository
import de.plmail.core.data.MessageLoader
import de.plmail.core.database.AttachmentEntity
import de.plmail.feature.mail.reader.AttachmentTransfers
import de.plmail.feature.mail.reader.OpenableFile
import de.plmail.feature.mail.reader.ShownPreview
import de.plmail.feature.mail.reader.canSaveTo
import de.plmail.jmap.methods.Integration
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AttachmentSheetState(
    val files: List<AttachmentEntity> = emptyList(),
    /** Whether messages that may hold more files are still being asked for. */
    val isLoading: Boolean = true,
    /** The files being fetched or saved, by uid. */
    val busy: Set<String> = emptySet(),
    val saveTargets: List<Integration> = emptyList(),
    /** What the last action came to, until the next one starts. */
    val notice: AttachmentNotice? = null,
)

sealed interface AttachmentNotice {
    /** Saved to the connection called [name]. */
    data class SavedTo(val name: String) : AttachmentNotice

    data class OpenFailed(val detail: String?) : AttachmentNotice

    data class SaveFailed(val detail: String?) : AttachmentNotice

    data class SaveToFailed(val detail: String?) : AttachmentNotice
}

/** The attachments of one list row, and what the reader can do with them. */
@HiltViewModel
class AttachmentSheetViewModel
@Inject
constructor(
    private val mail: MailRepository,
    private val loader: MessageLoader,
    private val transfers: AttachmentTransfers,
) : ViewModel() {

    private val _state = MutableStateFlow(AttachmentSheetState())
    val state: StateFlow<AttachmentSheetState> = _state.asStateFlow()

    /** Files ready to hand to another app: events, so a rotation does not open one again. */
    private val _open = MutableSharedFlow<OpenableFile>(extraBufferCapacity = 4)
    val open: SharedFlow<OpenableFile> = _open.asSharedFlow()

    private var shown: RowFiles? = null
    private var loading: Job? = null

    fun show(files: RowFiles) {
        if (files == shown) return

        close()
        shown = files

        loading = viewModelScope.launch {
            launch {
                val targets = transfers.saveTargets()
                _state.update { it.copy(saveTargets = targets) }
            }

            val known = read(files)
            _state.update { it.copy(files = known) }

            // "All" is all of the conversation's, and the list may hold only
            // its newest message. Costs nothing where the phone has them;
            // offline, what it has is what there is.
            if (files.name == null || known.isEmpty()) {
                try {
                    loader.prefetch(files.accountKey, listOf(files.threadId))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Log.w(TAG, "Could not load the rest of the conversation", failure)
                }

                val all = read(files)
                _state.update { it.copy(files = all) }
            }

            _state.update { it.copy(isLoading = false) }
        }
    }

    /** The sheet is gone; what is still downloading goes on, and is on the phone next time. */
    fun close() {
        loading?.cancel()
        shown = null
        _state.value = AttachmentSheetState()
    }

    private val _preview = MutableStateFlow<ShownPreview?>(null)

    /** The file shown in the app's viewer (#285, #286), or null. */
    val preview: StateFlow<ShownPreview?> = _preview.asStateFlow()

    fun closePreview() {
        _preview.value = null
    }

    /**
     * Shows the file in the app where the server can (#285, #286); hands it to another app
     * otherwise, as [openWith] does.
     */
    fun openFile(attachment: AttachmentEntity) {
        if (!begin(attachment)) return
        val from = shown

        viewModelScope.launch {
            val preview = transfers.preview(attachment)

            end(attachment, null)

            if (shown != from) return@launch
            if (preview != null) _preview.value = ShownPreview(attachment, preview)
            else openWith(attachment)
        }
    }

    fun openWith(attachment: AttachmentEntity) {
        val from = shown

        work(attachment, AttachmentNotice::OpenFailed) { file ->
            // Not over whatever the user went on to after closing the sheet.
            if (shown == from) _open.tryEmit(transfers.openable(attachment, file))
        }
    }

    /**
     * Saves the file with [uid], one of [files], to [destination], where the system's file picker
     * pointed. Told the row as well as the file, because Android may have recreated the app behind
     * the picker, and nothing is shown yet then.
     */
    fun save(files: RowFiles, uid: String, destination: Uri) {
        viewModelScope.launch {
            val attachment =
                _state.value.files.find { it.uid == uid }
                    ?: read(files).find { it.uid == uid }
                    ?: return@launch

            work(attachment, AttachmentNotice::SaveFailed) { transfers.copy(it, destination) }
        }
    }

    fun saveTo(attachment: AttachmentEntity, integration: Integration) {
        if (!canSaveTo(attachment) || !begin(attachment)) return

        viewModelScope.launch {
            val notice =
                when (val outcome = transfers.saveTo(attachment, integration)) {
                    IntegrationSave.Saved -> AttachmentNotice.SavedTo(integration.name)
                    is IntegrationSave.Failed -> AttachmentNotice.SaveToFailed(outcome.reason)
                }

            end(attachment, notice)
        }
    }

    private fun work(
        attachment: AttachmentEntity,
        failed: (String?) -> AttachmentNotice,
        then: suspend (File) -> Unit,
    ) {
        if (!begin(attachment)) return

        viewModelScope.launch {
            val notice =
                try {
                    then(transfers.file(attachment))
                    null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Log.w(TAG, "Could not fetch attachment ${attachment.uid}", failure)
                    failed(failure.message)
                }

            end(attachment, notice)
        }
    }

    /** False for a file already being worked on: a second tap means "did that work?". */
    private fun begin(attachment: AttachmentEntity): Boolean {
        if (attachment.uid in _state.value.busy) return false

        _state.update { it.copy(busy = it.busy + attachment.uid, notice = null) }
        return true
    }

    /** Only while the file is still on the sheet: another row's sheet is not told about it. */
    private fun end(attachment: AttachmentEntity, notice: AttachmentNotice?) {
        _state.update {
            if (attachment.uid !in it.busy) it
            else it.copy(busy = it.busy - attachment.uid, notice = notice ?: it.notice)
        }
    }

    private suspend fun read(files: RowFiles): List<AttachmentEntity> =
        mail.rowAttachments(files.accountKey, files.threadId, files.emailId).called(files.name)

    private companion object {
        const val TAG = "plMail.Files"
    }
}

/**
 * The files a chip saying [name] stands for: more than one where a conversation holds several of
 * that name, which nothing on the chip tells apart. All of them for null.
 */
internal fun List<AttachmentEntity>.called(name: String?): List<AttachmentEntity> =
    if (name == null) this
    // Every line of a name is a chip of its own, so either half finds the file.
    else filter { file -> file.name == name || file.name?.replace('\n', ' ') == name }
