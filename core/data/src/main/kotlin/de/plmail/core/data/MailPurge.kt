package de.plmail.core.data

import de.plmail.core.database.PlMailDatabase
import de.plmail.core.database.StoreKey
import de.plmail.jmap.methods.EmailPurge
import de.plmail.jmap.methods.ThreadGet
import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.Capability
import de.plmail.jmap.protocol.EmailId
import de.plmail.jmap.protocol.RequestBuilder
import de.plmail.jmap.protocol.ThreadId
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

/** What became of a Delete forever. */
sealed interface PurgeOutcome {
    /** [count] messages are gone, here and on the server. */
    data class Purged(val count: Int) : PurgeOutcome

    /** Nothing was deleted; [reason] is the server's words where it gave any. */
    data class Failed(val reason: String?) : PurgeOutcome
}

/**
 * Delete forever (#257, pl_mail#1401): the one change in the app that cannot be undone.
 *
 * Not a [MailAction], because every one of those has an inverse and goes through the [Outbox], to
 * be replayed when the phone is back online. This has neither: nothing brings the mail back, and a
 * deletion queued on a phone in a drawer could happen days after the person changed their mind. So
 * it is sent now, and only once the server has answered does anything leave this phone.
 *
 * Every message of a conversation is sent: the server deletes those in the bin or in Spam and
 * leaves the rest where they are (`notDiscarded`), which is what the web does with a conversation
 * only part of which was thrown away.
 */
@Singleton
class MailPurge
@Inject
constructor(
    private val database: PlMailDatabase,
    private val clients: AccountClients,
    private val mail: MailRepository,
    private val projection: FeedProjection,
) {

    /**
     * Whether Delete forever may be offered: see
     * [de.plmail.jmap.protocol.Session.mayDeleteForever].
     */
    suspend fun offered(): Boolean = runCatching {
        clients.current()?.session()?.mayDeleteForever == true
    }
        .getOrDefault(false)

    suspend fun purge(targets: List<ActionTarget>): PurgeOutcome {
        var purged = 0

        try {
            targets
                .groupBy { it.accountKey }
                .forEach { (accountKey, forAccount) ->
                    val account = database.accounts().byUid(accountKey) ?: return@forEach
                    val client = clients.forAccount(accountKey) ?: return@forEach

                    if (!client.session().mayDeleteForever) {
                        return PurgeOutcome.Failed(null)
                    }

                    val accountId = AccountId(account.accountId)
                    val ids = idsOf(accountKey, accountId, forAccount)

                    ids.chunked(EmailPurge.MAX_IDS).forEach { chunk ->
                        val request = RequestBuilder(using = Capability.USING_DISPOSAL)
                        val handle = request.add(EmailPurge(accountId, chunk))
                        val result = client.send(request).result(handle)

                        forget(accountKey, result.purged.map { it.value })
                        purged += result.purged.size
                    }
                }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // What was deleted before the failure is gone from this phone too, and says so.
            return if (purged > 0) PurgeOutcome.Purged(purged)
            else PurgeOutcome.Failed(failure.message)
        }

        return PurgeOutcome.Purged(purged)
    }

    /**
     * The messages the targets name: a message-scoped target its own, a conversation every message
     * the server and this phone know of it. Asked of the server, as a trash is: the list pages one
     * message per conversation, so the cache may hold only the newest.
     */
    private suspend fun idsOf(
        accountKey: String,
        accountId: AccountId,
        targets: List<ActionTarget>,
    ): List<EmailId> {
        val conversations = targets.filter { it.emailId == null }.map { it.threadId }.distinct()

        val members =
            if (conversations.isEmpty()) emptyMap()
            else {
                val client = clients.forAccount(accountKey) ?: return emptyList()
                val lookup = RequestBuilder()
                val get = lookup.add(ThreadGet(accountId, ids = conversations.map(::ThreadId)))

                client.send(lookup).result(get).list.associate { thread ->
                    thread.id.value to thread.emailIds.map { it.value }
                }
            }

        return targets
            .flatMap { target ->
                target.emailId?.let { listOf(it) }
                    ?: (members[target.threadId].orEmpty() +
                        database.emails().inThread(accountKey, target.threadId).map { it.emailId })
            }
            .distinct()
            .map(::EmailId)
    }

    /**
     * Takes what the server deleted off this phone at once, as the next sync would: the messages, a
     * conversation left with none, and every list the rest now belong in.
     */
    private suspend fun forget(accountKey: String, emailIds: List<String>) {
        if (emailIds.isEmpty()) return

        val uids = emailIds.map { StoreKey.objectKey(accountKey, it) }
        val threads = database.emails().threadIdsOf(uids).toSet()

        database.emails().delete(uids)

        val (empty, left) =
            threads.partition { database.emails().inThread(accountKey, it).isEmpty() }

        mail.forgetThreads(accountKey, empty)
        left.forEach { mail.refreshLabelsOf(accountKey, it) }
        projection.reconcile(accountKey, left)
    }
}
