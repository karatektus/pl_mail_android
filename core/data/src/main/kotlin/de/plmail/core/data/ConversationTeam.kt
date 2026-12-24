package de.plmail.core.data

import de.plmail.core.database.AccountEntity
import de.plmail.core.database.PlMailDatabase
import de.plmail.core.database.StoreKey
import de.plmail.jmap.mail.EmailWriters
import de.plmail.jmap.mail.ThreadPresence
import de.plmail.jmap.methods.EmailGet
import de.plmail.jmap.methods.ThreadGet
import de.plmail.jmap.methods.ThreadPatch
import de.plmail.jmap.methods.ThreadSet
import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.EmailId
import de.plmail.jmap.protocol.RequestBuilder
import de.plmail.jmap.protocol.SharedMailboxCapability
import de.plmail.jmap.protocol.ThreadId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Somebody on a shared mailbox (#255). [mayBeAssigned]: a conversation can be given to them. */
@Serializable
data class Teammate(val id: String, val name: String, val mayBeAssigned: Boolean = false)

private val json = Json { ignoreUnknownKeys = true }

internal fun List<SharedMailboxCapability.Person>.encodePeople(): String? = takeIf {
    it.isNotEmpty()
}
    ?.let { people ->
        json.encodeToString(people.map { Teammate(it.id, it.name, it.mayBeAssigned) })
    }

/** Everyone on this mailbox, the owner first. Empty on an account that is nobody else's. */
fun AccountEntity.people(): List<Teammate> =
    peopleJson
        ?.let { runCatching { json.decodeFromString<List<Teammate>>(it) }.getOrNull() }
        .orEmpty()

/**
 * Working together in a shared mailbox (#255): who else has a conversation open, whom it is given
 * to, and who wrote its messages. The rules are the server's; this asks and tells.
 */
@Singleton
class ConversationTeam
@Inject
constructor(
    private val database: PlMailDatabase,
    private val clients: AccountClients,
    /** Leaving is said after the screen that says it is gone. */
    @ApplicationScope private val scope: CoroutineScope,
) {

    /** One word to the server at a time, so leaving never overtakes the beat before it. */
    private val sending = Mutex()

    /**
     * What this device does in each conversation: the reader and the composer can both be in one.
     */
    private val here = mutableMapOf<String, MutableList<String>>()

    /**
     * Says that this person is in the conversation, every [BEAT_MILLIS] until cancelled, and hands
     * [onOthers] who else is. Leaving is told once nothing on this device is in it any more.
     *
     * Returns at once on an account nobody else works in. A beat that fails is skipped: the next
     * one says the same, and presence is not worth an error in front of a message.
     */
    suspend fun hold(
        accountKey: String,
        threadId: String,
        state: String,
        onOthers: (List<ThreadPresence>) -> Unit = {},
    ) {
        if (database.accounts().byUid(accountKey)?.hasTeam != true) return

        val key = StoreKey.objectKey(accountKey, threadId)
        synchronized(here) { here.getOrPut(key) { mutableListOf() }.add(state) }

        try {
            while (true) {
                quietly { beat(accountKey, threadId, key) }?.let(onOthers)
                delay(BEAT_MILLIS)
            }
        } finally {
            synchronized(here) {
                here[key]?.remove(state)
                if (here[key].isNullOrEmpty()) here.remove(key)
            }
            scope.launch { quietly { leave(accountKey, threadId, key) } }
        }
    }

    private suspend fun beat(
        accountKey: String,
        threadId: String,
        key: String,
    ): List<ThreadPresence>? = sending.withLock {
        val doing =
            synchronized(here) { here[key]?.toList() }?.takeIf { it.isNotEmpty() }
                ?: return@withLock null
        val account = database.accounts().byUid(accountKey) ?: return@withLock null
        val client = clients.forAccount(accountKey) ?: return@withLock null
        val accountId = AccountId(account.accountId)
        val state =
            if (ThreadPresence.REPLYING in doing) ThreadPresence.REPLYING
            else ThreadPresence.READING

        val request = RequestBuilder()
        request.add(ThreadSet(accountId, mapOf(ThreadId(threadId) to ThreadPatch.presence(state))))
        val get = request.add(ThreadGet(accountId, ids = listOf(ThreadId(threadId))))
        val thread =
            client.send(request).result(get).list.firstOrNull { it.id.value == threadId }
                ?: return@withLock null

        // Presence is not in the Thread state, but the assignee came with it: a conversation given
        // to somebody else while it is open says so now rather than at the next sync.
        database.threads().setAssignee(key, thread.assigneeId)

        thread.presence.filter { it.name.isNotBlank() }
    }

    private suspend fun leave(accountKey: String, threadId: String, key: String) {
        sending.withLock {
            // The composer opened over the reader is still in it.
            if (synchronized(here) { key in here }) return

            val account = database.accounts().byUid(accountKey) ?: return
            val client = clients.forAccount(accountKey) ?: return
            val request = RequestBuilder()

            request.add(
                ThreadSet(
                    AccountId(account.accountId),
                    mapOf(ThreadId(threadId) to ThreadPatch.presence(null)),
                )
            )
            client.send(request)
        }
    }

    /**
     * Gives the conversation to [personId], or to nobody. Shown at once and taken back if the
     * server refuses, which it says by throwing.
     */
    suspend fun assign(accountKey: String, threadId: String, personId: String?) {
        val account = database.accounts().byUid(accountKey) ?: return
        val key = StoreKey.objectKey(accountKey, threadId)
        val before = database.threads().byUid(key)?.assigneeId

        database.threads().setAssignee(key, personId)

        try {
            sending.withLock {
                val client = clients.forAccount(accountKey) ?: error("Not connected.")
                val request = RequestBuilder()
                val set =
                    request.add(
                        ThreadSet(
                            AccountId(account.accountId),
                            mapOf(ThreadId(threadId) to ThreadPatch.assignee(personId)),
                        )
                    )

                client.send(request).result(set).notUpdated.values.firstOrNull()?.let {
                    error(it.description ?: it.type)
                }
                // Again, over a beat that was on its way with the old answer.
                database.threads().setAssignee(key, personId)
            }
        } catch (failure: Exception) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                database.threads().setAssignee(key, before)
            }
            throw failure
        }
    }

    /** The conversation [emailId] is in, or null for one this device does not have. */
    suspend fun conversationOf(accountKey: String, emailId: String): String? =
        database.emails().byUid(StoreKey.objectKey(accountKey, emailId))?.threadId

    /**
     * Who wrote these messages in plMail, by email id; those that came in are left out. Asked each
     * time rather than kept, because a colleague can go on with a draft. Empty offline.
     */
    suspend fun writers(accountKey: String, emailIds: List<String>): Map<String, EmailWriters> {
        val account = database.accounts().byUid(accountKey) ?: return emptyMap()
        if (!account.hasTeam || emailIds.isEmpty()) return emptyMap()

        return quietly {
            val client = clients.forAccount(accountKey) ?: return@quietly emptyMap()

            emailIds
                .chunked(CHUNK)
                .flatMap { chunk ->
                    val request = RequestBuilder()
                    val get =
                        request.add(
                            EmailGet(
                                accountId = AccountId(account.accountId),
                                ids = chunk.map(::EmailId),
                                properties = listOf("id", "writers"),
                            )
                        )

                    client.send(request).result(get).list
                }
                .mapNotNull { email -> email.writers?.let { email.id.value to it } }
                .toMap()
        }
            .orEmpty()
    }

    private suspend fun <T> quietly(work: suspend () -> T): T? =
        try {
            work()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

    private companion object {
        /** The server holds a beat for 25 seconds, so one lost on the way costs nothing. */
        const val BEAT_MILLIS = 10_000L
        const val CHUNK = 100
    }
}
