package de.plmail.core.data

import de.plmail.core.database.PlMailDatabase
import de.plmail.jmap.methods.AttachmentPreview
import de.plmail.jmap.methods.AttachmentPreviewGet
import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.Capability
import de.plmail.jmap.protocol.RequestBuilder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

/**
 * Asks the server what it can show of an attachment (#285, #286, pl_mail#1404): a page of the web's
 * document viewer, an archive's listing, or nothing. The server reads the files; this app never
 * parses a Word document or a zip itself.
 */
@Singleton
class AttachmentPreviews
@Inject
constructor(private val database: PlMailDatabase, private val clients: AccountClients) {

    /**
     * A page or an archive to show, or null: a server without previews, a file it has no reader
     * for, or a request that failed. Null is always answered the way the app answered before, by
     * handing the file to another app, so a failure here costs nothing but the round trip.
     */
    suspend fun of(accountKey: String, blobId: String): AttachmentPreview? =
        try {
            val client = clients.forAccount(accountKey)
            val accountId = database.accounts().byUid(accountKey)?.accountId

            if (client == null || accountId == null || !client.session().previewsAttachments) null
            else {
                val request = RequestBuilder(using = Capability.USING_ATTACHMENT_PREVIEW)
                val get = request.add(AttachmentPreviewGet(AccountId(accountId), listOf(blobId)))

                client
                    .send(request)
                    .result(get)
                    .list
                    .firstOrNull { it.blobId == blobId }
                    ?.takeIf {
                        (it.kind == AttachmentPreview.KIND_PAGE && it.url != null) ||
                            (it.kind == AttachmentPreview.KIND_ARCHIVE && it.archive != null)
                    }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
}
