package de.plmail.core.data

import de.plmail.core.database.CollectionStateDao
import de.plmail.core.database.PlMailDatabase
import de.plmail.core.database.StoreKey
import de.plmail.jmap.protocol.AccountId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Turns "something moved on the server" into a sync of the accounts it moved in.
 *
 * One applier for two channels. A Web Push payload and an EventSource `state` event are the *same*
 * JMAP `StateChange` — a map of account id to the state tokens that changed — and the only thing
 * that differs is how it reached the device. Two copies of this decision is how the two paths come
 * to disagree about when a sync is worth making, on a product where one of them only runs while the
 * app is on screen and the other only while it is not.
 *
 * Lifted out of [PushRepository] rather than left there: the stream has no subscription id, no
 * verification handshake and no endpoint, and would have had to reach through all three to get at
 * four lines.
 */
@Singleton
class StateChangeApplier
@Inject
constructor(
    private val database: PlMailDatabase,
    private val deltaSync: DeltaSync,
    /**
     * What makes a tapped notification open a conversation rather than fetch one.
     *
     * The sync above stores list-row properties only, so without this the push path ends with the
     * message on the device and its body still on the server — and the reader the user reaches from
     * the notification shade is the one screen guaranteed to be about mail that arrived seconds
     * ago.
     */
    private val bodies: BodyPrefetcher,
    /**
     * What re-reads the inbox tabs when a push says they moved.
     *
     * A tab made, renamed, switched off or reordered on the web changes nothing in `Email/changes`,
     * so without this a phone left open would draw yesterday's strip until somebody switched list.
     * Defaulted to nothing for the tests that are about mail and not about tabs.
     */
    private val tabs: InboxTabRefresh = InboxTabRefresh {},
    /**
     * Hands the server decrypted copies of mail that arrived encrypted, for accounts that keep them
     * (#9). Null where nothing needs it — the suites that drive this class are about the mail
     * cursor, not about end-to-end encryption.
     */
    private val decryptedMail: DecryptedMailKeeper? = null,
    private val inboxes: UnifiedInboxRefresh = UnifiedInboxRefresh {},
    /**
     * Reads the tasks again when a push says a `Task` or `TaskList` moved (#130). Compared against
     * the stored cursors inside the refresh, which asks `/changes` before it reads anything.
     */
    private val tasks: TasksPushRefresh = TasksPushRefresh {},
) {

    /**
     * Syncs every announced account this device has not already caught up with.
     *
     * **The comparison is the reason this class is worth having.** An announcement says where the
     * server's Email state *now* is; the account row says where this device's cursor is. Equal
     * means the sync that would be started has already been made, and `Email/changes` would answer
     * with an empty list. Without the check a chatty stream — one bulk label edit in the browser is
     * dozens of events within a few seconds — becomes one `Email/changes` per event against a
     * machine that advertises four concurrent requests and is frequently a Raspberry Pi.
     *
     * It only became safe to skip on that comparison once `AccountDao.setEmailStateIfAbsent`
     * existed. While page loads wrote the cursor unconditionally, the stored token meant "wherever
     * the last page happened to be read at", which could sit *ahead* of changes that had never been
     * fetched — so this would have answered "up to date" for an account that was missing mail and
     * skipped the one sync that could have found it. The column only became a claim about what has
     * been applied when page loads stopped stepping over it.
     *
     * Tokens other than `Email` and `Thread` are neither compared nor required. A `Mailbox` state
     * moving on its own is rare and cheap to act on, and refusing to sync for it would leave a
     * label renamed in the browser waiting for the next unrelated message; only the mail cursor can
     * prove there is nothing to fetch, so only it may skip — unless a `Thread` state the device has
     * not reached is announced beside it, which is a conversation moved between tabs (#131).
     */
    suspend fun apply(changed: Map<String, Map<String, String>>) {
        if (changed.isEmpty()) return

        // Read once for the whole announcement rather than per named account. A
        // StateChange names every account behind one credential, and this runs on
        // the push path -- a query per account is a query per mailbox on every
        // notification, for a table that fits in a screenful.
        val accounts = database.accounts().all()

        // Once for the whole push: every account names the type when the
        // inboxes move, and every one of them answers with the same list.
        if (changed.values.any { UNIFIED_INBOX_TYPE in it }) runCatching { inboxes.refresh() }

        // Once as well: the refresh reads every account that serves tasks (#158), mail or not.
        // Before the mail loop, whose early returns skip whatever follows them.
        // Compared with the stored cursors like the mail one, so a server that repeats every
        // state on every push costs nothing here. The cursors are kept under the account key,
        // which an account without mail (`local`, `c<id>`) has no row to borrow the origin from,
        // so it is tried under every origin this device knows.
        val origins = accounts.map { it.uid.substringBeforeLast('/') }.distinct()
        val cursors = database.collectionStates()

        suspend fun held(accountId: String, type: String): String? = origins.firstNotNullOfOrNull {
            cursors.get(StoreKey.account(it, accountId), type)
        }

        val tasksMoved = changed.any { (accountId, states) ->
            states[TASK_TYPE]?.let { it != held(accountId, CollectionStateDao.TASK) } == true ||
                states[TASK_LIST_TYPE]?.let {
                    it != held(accountId, CollectionStateDao.TASK_LIST)
                } == true
        }
        if (tasksMoved) runCatching { tasks.refreshTasks() }

        changed.forEach { (accountId, states) ->
            accounts
                .filter { it.accountId == accountId }
                .forEach { account ->
                    // Before the mail check, which may skip the rest. Compared like
                    // the Email token is, so a chatty stream does not re-read the
                    // tabs once per event; swallowed, because the strip is never
                    // worth failing a mail sync over and the next directory
                    // refresh reads it anyway.
                    states[INBOX_TAB_TYPE]
                        ?.takeIf { it != account.inboxTabState }
                        ?.let { runCatching { tabs.refresh(account.uid) } }

                    val announced = states[EMAIL_TYPE]

                    // A Thread state of its own is a conversation that changed
                    // with none of its messages changing -- above all one moved
                    // between inbox tabs on the web (#131), which the server
                    // records against the Thread alone. Skipping on the mail
                    // cursor then left it in Primary on this phone. Only where
                    // this device follows threads at all, so an account paged
                    // before the cursor existed is not synced on every push.
                    val threadMoved =
                        states[THREAD_TYPE]?.let {
                            account.threadState != null && it != account.threadState
                        } == true

                    // And folders that changed with no mail in them: a label made or
                    // renamed on the web is in the sidebar without waiting for the
                    // next message.
                    val foldersMoved =
                        states[MAILBOX_TYPE]?.let {
                            account.mailboxState != null && it != account.mailboxState
                        } == true

                    if (
                        announced != null &&
                            announced == account.emailState &&
                            !threadMoved &&
                            !foldersMoved
                    ) {
                        return@forEach
                    }

                    deltaSync.sync(account.uid)

                    // After the sync, because the sync is what puts the message
                    // rows there for this to find. Swallowed: a body that could
                    // not be fetched now is fetched when the conversation is
                    // opened, which is what happened before this existed at all.
                    runCatching { bodies.prefetch(account.uid) }

                    // Mail that just arrived encrypted, for an account that keeps
                    // a readable copy on the server (#9). Right away rather than at
                    // the next periodic sync, so a search a minute later finds it.
                    runCatching { decryptedMail?.keep(AccountId(account.accountId)) }
                }
        }
    }

    private companion object {
        /** The JMAP type name a `StateChange` keys the mail cursor under. */
        const val EMAIL_TYPE = "Email"

        /** The type a conversation that changed without its messages is announced under. */
        const val THREAD_TYPE = "Thread"

        /** The type a folder or label made, renamed or deleted is announced under. */
        const val MAILBOX_TYPE = "Mailbox"

        /** The type a change to the reader's inbox tabs is announced under. */
        const val INBOX_TAB_TYPE = "InboxTab"

        const val UNIFIED_INBOX_TYPE = "UnifiedInbox"

        const val TASK_TYPE = "Task"

        const val TASK_LIST_TYPE = "TaskList"
    }
}
