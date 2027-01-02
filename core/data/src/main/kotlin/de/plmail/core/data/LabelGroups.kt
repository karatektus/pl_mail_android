package de.plmail.core.data

import androidx.room.withTransaction
import de.plmail.core.database.MailboxEntity
import de.plmail.core.database.PlMailDatabase
import de.plmail.core.database.StoreKey
import de.plmail.core.datastore.CredentialStore
import de.plmail.jmap.client.JmapClient
import de.plmail.jmap.methods.LabelGroup
import de.plmail.jmap.methods.LabelGroupGet
import de.plmail.jmap.protocol.Capability
import de.plmail.jmap.protocol.RequestBuilder
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The one method of [LabelGroups] the sync paths need (#293). */
fun interface LabelGroupRefresh {
    suspend fun refresh()
}

/**
 * The rows of the merged label list, as the server draws them (#293, pl_mail#1347).
 *
 * Every mailbox owns its labels now, so the same "Invoices" in two accounts is two labels, and the
 * `labelId` the drawer used to merge on no longer says they belong together. `LabelGroup/get` does:
 * each row names its Mailboxes. The row is written onto those mailbox rows ([MailboxEntity.groupId]
 * and the rest), so everything that reads labels, from the drawer to a list row's chips, merges on
 * it through [labelKey] with no second table to join.
 *
 * A row the server leaves out is not guessed at. A mailbox in no row keeps its `labelId` key, which
 * is what a server without label groups gives too, and one whose labels the person turned off
 * (`SharedMailboxSettings.showLabels`) is simply in no row.
 */
@Singleton
class LabelGroups
@Inject
constructor(
    private val database: PlMailDatabase,
    private val clients: AccountClients,
    private val credentials: CredentialStore,
) : LabelGroupRefresh {
    private val refreshing = Mutex()

    /** Reads the rows again: after a Mailbox change, which is what moves them. */
    override suspend fun refresh() {
        val server = credentials.connection.first()?.address?.origin ?: return
        val client = clients.current() ?: return

        fetch(client, server)
    }

    /** One `LabelGroup/get` against the first account that serves it. Never fails a sync. */
    suspend fun fetch(client: JmapClient, server: String) = refreshing.withLock {
        val session = runCatching { client.session() }.getOrNull() ?: return@withLock
        val asked = session.accountIds.firstOrNull { session.supportsLabelGroups(it) }

        val rows =
            if (asked == null) {
                emptyList()
            } else {
                val request = RequestBuilder(using = Capability.USING_LABEL_GROUPS)
                val get = request.add(LabelGroupGet(asked))

                runCatching { client.send(request).result(get) }.getOrNull()?.list
                    ?: return@withLock
            }

        store(server, rows)
    }

    /**
     * Writes [rows] onto [server]'s mailbox rows, and re-keys what they moved.
     *
     * Internal for the test. A mailbox that changed row changed the key its conversations carry:
     * their chips and the lists they are projected into would go on naming the old one. So the
     * conversations of those accounts are re-keyed here from the rows alone, with no network, and
     * the lists of the keys that came and went are emptied, so they page themselves afresh.
     */
    internal suspend fun store(server: String, rows: List<LabelGroup>) {
        val byBinding = mutableMapOf<String, Pair<Int, LabelGroup>>()
        rows.forEachIndexed { index, row ->
            row.mailboxes.forEach { member ->
                byBinding[
                    StoreKey.objectKey(
                        StoreKey.account(server, member.accountId),
                        member.mailboxId,
                    )] = index to row
            }
        }

        database.withTransaction {
            val accounts = database.accounts().all().filter { it.serverId == server }.map { it.uid }
            val held = accounts.flatMap { database.mailboxes().forAccount(it) }

            val changed = held.mapNotNull { mailbox ->
                val found = byBinding[mailbox.uid]
                val next =
                    mailbox.copy(
                        groupId = found?.second?.id,
                        groupOrder = found?.first,
                        groupColor = found?.second?.shownColor,
                        groupHidden = found?.second?.isHidden ?: false,
                    )

                (mailbox to next).takeIf { next != mailbox }
            }

            if (changed.isEmpty()) return@withTransaction

            database.mailboxes().upsert(changed.map { it.second })

            val moved = changed.filter { (before, after) -> before.labelKey() != after.labelKey() }
            if (moved.isEmpty()) return@withTransaction

            moved.map { it.first.accountKey }.toSet().forEach { accountKey -> rekey(accountKey) }

            moved
                .flatMap { (before, after) -> listOf(before.labelKey(), after.labelKey()) }
                .toSet()
                .forEach { key ->
                    database.feed().clearFeedsStartingWith(labelFeedId(key))
                }
        }
    }

    /** Every labelled conversation of [accountKey], its keys read again from its messages. */
    private suspend fun rekey(accountKey: String) {
        val bindings = database.mailboxes().bindingKeys(accountKey)

        val updated =
            database.threads().labelledIn(accountKey).mapNotNull { thread ->
                val keys =
                    database
                        .emails()
                        .inThread(accountKey, thread.threadId)
                        .flatMap { it.mailboxIds.split(",") }
                        .filter { it.isNotBlank() }
                        .mapNotNull { bindings[it] }
                        .distinct()
                        .sorted()
                        .joinToString(",")

                thread.copy(labelKeys = keys).takeIf { keys != thread.labelKeys }
            }

        if (updated.isNotEmpty()) database.threads().upsert(updated)
    }
}
