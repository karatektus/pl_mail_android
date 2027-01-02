package de.plmail.feature.mail.reader

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import de.plmail.core.data.AttachmentPreviews
import de.plmail.core.data.BlobStore
import de.plmail.core.data.IntegrationSave
import de.plmail.core.data.IntegrationsRepository
import de.plmail.core.database.AttachmentEntity
import de.plmail.feature.mail.R
import de.plmail.jmap.methods.AttachmentPreview
import de.plmail.jmap.methods.Integration
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What can be done with an attachment, for the reader and for the list's chips alike: one place, so
 * a file opens and saves the same way wherever it was tapped.
 */
class AttachmentTransfers
@Inject
constructor(
    private val blobs: BlobStore,
    private val integrations: IntegrationsRepository,
    private val previews: AttachmentPreviews,
    @param:ApplicationContext private val context: Context,
) {

    /**
     * What the server can show of [attachment] in the app (#285, #286), or null to hand it to
     * another app as before.
     *
     * Pictures, sound, video and PDFs are not asked about: this app shows or hands those on itself,
     * the server has no reader for them, and asking would only put a round trip in front of every
     * photo.
     */
    suspend fun preview(attachment: AttachmentEntity): AttachmentPreview? {
        val type = attachment.type.lowercase()

        if (NOT_ASKED.any { type.startsWith(it) }) return null

        return previews.of(attachment.accountKey, attachment.blobId)
    }

    /** The file on this phone, downloaded first if it is not there yet. */
    suspend fun file(attachment: AttachmentEntity): File =
        blobs.file(
            accountKey = attachment.accountKey,
            blobId = attachment.blobId,
            name = attachment.name ?: DEFAULT_NAME,
            type = attachment.type,
        )

    /** [file] with the type another app is asked to open it as. */
    fun openable(attachment: AttachmentEntity, file: File): OpenableFile =
        OpenableFile(
            file = file,
            type =
                openableType(attachment.type, attachment.name ?: file.name) {
                    MimeTypeMap.getSingleton().getMimeTypeFromExtension(it)
                },
        )

    /**
     * Copies [file] to where the user pointed the system file picker.
     *
     * A copy rather than a move: the cached file stays, so opening the attachment again after
     * saving it does not go back to the server. The picker's own Uri is written through the content
     * resolver because the destination is very often a provider — Drive, a USB stick, a NAS mount —
     * rather than a path this process could open.
     */
    suspend fun copy(file: File, destination: Uri) {
        withContext(Dispatchers.IO) {
            context.contentResolver.openOutputStream(destination)?.use { sink ->
                file.inputStream().use { it.copyTo(sink) }
            } ?: error("The place you chose could not be written to.")
        }
    }

    /** The connections an attachment can be saved to on the server (#24); empty for none. */
    suspend fun saveTargets(): List<Integration> = integrations.targets().filter { it.canUpload }

    /** Has the server save [attachment] to [integration]; the file never passes the phone. */
    suspend fun saveTo(attachment: AttachmentEntity, integration: Integration): IntegrationSave =
        try {
            integrations.save(attachment.accountKey, attachment.blobId, integration)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            IntegrationSave.Failed(failure.message)
        }

    private companion object {
        /** Used when a part arrived with no filename, which happens more often than it should. */
        const val DEFAULT_NAME = "attachment"

        /** The types [preview] does not ask about. */
        val NOT_ASKED = listOf("image/", "audio/", "video/", "application/pdf")
    }
}

/** A downloaded file the screen is being asked to hand to another app. */
data class OpenableFile(val file: File, val type: String)

/** What the save picker suggests for an attachment that arrived without a name. */
internal const val DEFAULT_SAVE_NAME = "attachment"

/**
 * Hands a downloaded file to whatever the user has installed for it.
 *
 * A `content://` URI from the app's own FileProvider, never a `file://` one: since Android 7 the
 * latter is a `FileUriExposedException` rather than a permission failure, so there is no version of
 * this that "mostly works". The grant travels on the intent and expires with it.
 *
 * A chooser rather than the default handler, deliberately. Attachments are frequently the one thing
 * in this product that leaves the user's own server, and silently launching whichever app claimed
 * `application/pdf` first is the moment to give them the choice.
 */
internal fun Context.openExternally(openable: OpenableFile) {
    val uri = FileProvider.getUriForFile(this, "$packageName.blobs", openable.file)

    val view =
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, openable.type)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

    val chooser =
        Intent.createChooser(view, getString(R.string.attachment_open_with)).apply {
            // The chooser is started from a non-Activity context here, and
            // without this it is a "Calling startActivity() from outside of an
            // Activity context" crash rather than a chooser.
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    // A device with nothing installed for the type is a real outcome -- a
    // `.eml` or a `.ics` on a stripped-down phone -- and it must not take the
    // app down. The chooser itself reports "no apps can perform this action".
    runCatching { startActivity(chooser) }
}
