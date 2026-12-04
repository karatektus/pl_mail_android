package de.plmail.core.data

import de.plmail.core.database.PlMailDatabase
import de.plmail.jmap.methods.Integration
import de.plmail.jmap.methods.IntegrationGet
import de.plmail.jmap.methods.IntegrationUpload
import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.Capability
import de.plmail.jmap.protocol.RequestBuilder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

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
}
