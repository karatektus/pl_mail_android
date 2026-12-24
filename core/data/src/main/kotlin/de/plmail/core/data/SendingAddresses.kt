package de.plmail.core.data

import de.plmail.core.database.PlMailDatabase
import de.plmail.jmap.methods.IdentityGet
import de.plmail.jmap.methods.IdentityPatch
import de.plmail.jmap.methods.IdentitySet
import de.plmail.jmap.methods.NewIdentity
import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.IdentityId
import de.plmail.jmap.protocol.RequestBuilder
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** One address an account sends as, as its settings show it (#119). */
data class SendingAddress(
    val identityId: String,
    val name: String,
    val email: String,
    val htmlSignature: String,
    /** False for the account's own address, which the server will not remove. */
    val mayDelete: Boolean,
    /** Whom mail from it always copies: its Always Bcc (#692). */
    val bcc: List<String> = emptyList(),
    /**
     * Whether [bcc] is the account's list rather than the address's own; null when the server
     * cannot change it from here (#931), and it is shown, not edited.
     */
    val bccInherited: Boolean? = null,
    /** Where replies to mail from it go (#264); empty for the address itself. */
    val replyTo: List<String> = emptyList(),
    /** As [bccInherited]; null on a server without default Reply-Tos. */
    val replyToInherited: Boolean? = null,
)

/** The server said no, in its own words when it gave any. */
class SendingAddressRefused(message: String?) : IllegalStateException(message)

/**
 * The sending addresses of each account, and editing them with `Identity/set` (#119).
 *
 * Every write reads `Identity/get` back in the same request and replaces the cache with it, so the
 * composer's From menu and its signatures change the moment the edit is saved, and what is shown is
 * what the server kept rather than what was asked for.
 */
@Singleton
class SendingAddresses
@Inject
constructor(
    private val database: PlMailDatabase,
    private val clients: AccountClients,
    private val mail: MailRepository,
) {

    /** Whether [accountKey]'s signatures may be edited here (#193). */
    fun maySign(accountKey: String): Flow<Boolean> =
        database.accounts().observeAll().map { all ->
            all.firstOrNull { it.uid == accountKey }?.maySign != false
        }

    fun of(accountKey: String): Flow<List<SendingAddress>> =
        database.identities().observeForAccount(accountKey).map { rows ->
            rows.map {
                SendingAddress(
                    identityId = it.identityId,
                    name = it.name.orEmpty(),
                    email = it.email,
                    htmlSignature = it.htmlSignature,
                    mayDelete = it.mayDelete,
                    bcc = it.bcc.split(',').filter(String::isNotBlank),
                    bccInherited = it.bccInherited,
                    replyTo = it.replyTo.split(',').filter(String::isNotBlank),
                    replyToInherited = it.replyToInherited,
                )
            }
        }

    suspend fun update(accountKey: String, identityId: String, patch: IdentityPatch) {
        if (patch.isEmpty) return

        write(accountKey) { IdentitySet(it, update = mapOf(IdentityId(identityId) to patch)) }
    }

    suspend fun add(accountKey: String, new: NewIdentity) =
        write(accountKey) { IdentitySet(it, create = mapOf("new" to new)) }

    suspend fun remove(accountKey: String, identityId: String) =
        write(accountKey) { IdentitySet(it, destroy = listOf(IdentityId(identityId))) }

    private suspend fun write(accountKey: String, set: (AccountId) -> IdentitySet) {
        val account =
            database.accounts().byUid(accountKey) ?: error("This account is no longer connected.")
        val client =
            clients.forAccount(accountKey) ?: error("There is no connection to this server.")
        val accountId = AccountId(account.accountId)

        val request = RequestBuilder()
        val written = request.add(set(accountId))
        val read = request.add(IdentityGet(accountId))
        val results = client.send(request)

        // The list first, whatever the write did: a refusal can come with
        // another change the same call made, and the cache should show both.
        results.resultOrNull(read)?.let { mail.replaceIdentities(accountKey, it.list) }

        results.result(written).firstError?.let { throw SendingAddressRefused(it.description) }
    }
}
