package de.plmail.core.data

import de.plmail.core.database.PlMailDatabase
import de.plmail.jmap.client.JmapClient
import de.plmail.jmap.methods.Integration
import de.plmail.jmap.methods.IntegrationBrowse
import de.plmail.jmap.methods.IntegrationBrowseResult
import de.plmail.jmap.methods.IntegrationFetch
import de.plmail.jmap.methods.IntegrationGet
import de.plmail.jmap.methods.IntegrationUpload
import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.Capability
import de.plmail.jmap.protocol.RequestBuilder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

/**
 * Files a connection handed over (#176), ready to attach, and the reasons any others did not come.
 */
data class FetchedFiles(val attachments: List<StagedAttachment>, val failures: List<String>)

/** What a "Save to" came to: saved, or the reason it was not. */
sealed interface IntegrationSave {
    data object Saved : IntegrationSave

    data class Failed(val reason: String?) : IntegrationSave
}

/**
 * The web's "Save to…" on the phone (#24): an attachment saved to Paperless-ngx, Nextcloud, a photo
 * library — any connection the user made on the web that takes uploads (pl_mail#936).
 *
 * **The server uploads, not the phone.** The app names the connection and the attachment, and the
 * server sends the file it already holds, the way the web's reader does: a scan does not travel
 * down to the phone and back up over a metered link, the connection's credentials never leave the
 * server, and every provider the web can save to works here with no code of its own.
 */
@Singleton
class IntegrationsRepository
@Inject
constructor(private val clients: AccountClients, private val database: PlMailDatabase) {

    /**
     * The connections to offer, asked when the menu opens rather than kept: they change on the web,
     * and a list read an hour ago would offer one that was paused since. Empty on a server without
     * the extension, or one that cannot be reached.
     */
    suspend fun targets(): List<Integration> =
        try {
            val client = clients.current()

            if (client == null || !client.session().hasIntegrations) {
                emptyList()
            } else {
                val request = RequestBuilder(using = Capability.USING_INTEGRATIONS)
                val get = request.add(IntegrationGet())

                client.send(request).result(get).list
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            emptyList()
        }

    /** Whether this server can save attachments to connections at all: whether to look. */
    suspend fun isAvailable(): Boolean =
        try {
            clients.current()?.session()?.hasIntegrations == true
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            false
        }

    /** Has the server save [blobId], an attachment in [accountKey], to [integration]. */
    suspend fun save(
        accountKey: String,
        blobId: String,
        integration: Integration,
    ): IntegrationSave {
        val client = clients.current() ?: return IntegrationSave.Failed(null)
        val accountId =
            database.accounts().byUid(accountKey)?.accountId ?: return IntegrationSave.Failed(null)

        val request = RequestBuilder(using = Capability.USING_INTEGRATIONS)
        val upload =
            request.add(IntegrationUpload(AccountId(accountId), integration.id, listOf(blobId)))

        val result = client.send(request).result(upload)

        return if (blobId in result.uploaded) IntegrationSave.Saved
        else IntegrationSave.Failed(result.notUploaded[blobId]?.description)
    }

    /**
     * One folder of [integration] (#176), its root for a null [folderId]. Throws with the service's
     * reason when it cannot be read, for the picker to show where the files would have been.
     */
    suspend fun browse(
        integration: Integration,
        folderId: String?,
        cursor: String? = null,
        query: String? = null,
    ): IntegrationBrowseResult {
        val client = clients.current() ?: error("There is no connection to this server.")
        val request = RequestBuilder(using = Capability.USING_INTEGRATIONS)
        val browse = request.add(IntegrationBrowse(integration.id, folderId, cursor, query))

        return client.send(request).result(browse)
    }

    /**
     * A file's preview in [integrationId] (#182), or null when it has none. The server fetches it
     * from the service with the connection's credential, which never reaches the phone.
     */
    suspend fun thumbnail(integrationId: String, fileId: String): JmapClient.Thumbnail? =
        clients.current()?.integrationThumbnail(integrationId, fileId)

    /**
     * Has the server fetch [fileIds] from [integration] into [accountKey] (#176): each comes back
     * as an attachment already on the server, as one read back from a saved draft is, so nothing is
     * downloaded to the phone to be uploaded again.
     */
    suspend fun fetch(
        accountKey: String,
        integration: Integration,
        fileIds: List<String>,
    ): FetchedFiles {
        val client = clients.current() ?: error("There is no connection to this server.")
        val accountId =
            database.accounts().byUid(accountKey)?.accountId ?: error("This account is not known.")

        val request = RequestBuilder(using = Capability.USING_INTEGRATIONS)
        val fetch = request.add(IntegrationFetch(AccountId(accountId), integration.id, fileIds))
        val result = client.send(request).result(fetch)

        return FetchedFiles(
            attachments =
                fileIds.mapNotNull { id ->
                    result.created[id]?.let { file ->
                        StagedAttachment(
                            name = file.name.ifBlank { id.substringAfterLast('/') },
                            type = file.type,
                            size = file.size,
                            blobId = file.blobId,
                        )
                    }
                },
            failures =
                fileIds.mapNotNull { id ->
                    result.notCreated[id]?.let { it.description ?: it.type }
                },
        )
    }
}
