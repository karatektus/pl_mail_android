package de.plmail.core.data

import de.plmail.core.database.AccountEntity
import de.plmail.core.database.PlMailDatabase
import de.plmail.core.datastore.AccountPrefsStore
import de.plmail.core.datastore.CredentialStore
import de.plmail.jmap.client.JmapClient
import de.plmail.jmap.mail.Comparator
import de.plmail.jmap.methods.EmailGet
import de.plmail.jmap.methods.EmailQuery
import de.plmail.jmap.methods.SharedMailboxGet
import de.plmail.jmap.methods.SharedMailboxShowLabels
import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.Capability
import de.plmail.jmap.protocol.RequestBuilder
import de.plmail.jmap.protocol.SharedMailboxCapability
import de.plmail.jmap.protocol.SyncWindow
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * One account, as the settings screen and the From picker see it.
 *
 * [cachedMessages] and [oldestCachedAt] are about *this device*, and the wording everywhere they
 * are drawn has to keep saying so. The app pages backwards as the user scrolls, so "the mail I can
 * search" and "the mail that exists" are different sets and the difference is invisible — which is
 * the whole reason search's empty state has to talk about a sync window at all.
 *
 * [serverWindow] answers the other half of the same question and is not a substitute for either:
 * what the server intends to hold, whatever this phone has caught up on. Both are kept because a
 * mail that is missing because it was never fetched and a mail that is missing because this device
 * has not paged back that far want opposite reactions from the user.
 */
data class AccountSummary(
    val accountKey: String,
    /** The server's id for the account, which its web pages are addressed by. */
    val accountId: String = "",
    val name: String,
    val server: String,
    val lastSyncedAt: Long?,
    val lastError: String?,
    /** Whether this account may raise a notification. Stored as *muted*, so new accounts speak. */
    val isNotifying: Boolean,
    /** How many of this account's messages are on the device. */
    val cachedMessages: Int,
    /** The oldest one's date, or null when the device holds none. */
    val oldestCachedAt: Long?,
    /**
     * What the *server* intends to hold for this account, straight out of the session.
     *
     * Null on an account that publishes no sync capability. This used to be an `Email/query` per
     * account behind a button that said it made requests; the session already carries the answer
     * and carries a better one — a cap and a backfill state rather than a date inferred from the
     * oldest row the server happened to return.
     */
    val serverWindow: SyncWindow? = null,
    /** The account's colour as the web paints it (#132), `#rrggbb`, or null. */
    val color: String? = null,
    /** The same for a dark theme. */
    val darkColor: String? = null,
    /**
     * The oldest message the *server* holds for this account (#218), or null until asked.
     *
     * The left end of the screen's time bar. While [SyncWindow.backfillPending] is true it is only
     * the oldest the server has fetched *so far*, which is why the bar draws a hatched end then
     * rather than presenting this as where the mailbox begins.
     */
    val serverOldestAt: Long? = null,
    /**
     * Whose mailbox this is, when it is not the person's own (#225): its owner, or none for an
     * organisation mailbox, and their rights. Null for their own, and until the session is read.
     */
    val shared: SharedMailboxCapability? = null,
    /** Whether the person may share it with somebody else, on the web (#226). */
    val shareable: Boolean = false,
    /** A shared mailbox's "Show its labels" (#293), or null where there is none to show. */
    val showLabels: Boolean? = null,
) {
    /** Where its problem is fixed on the web for this person, or null when not by them (#225). */
    val repairPage: String?
        get() = WebPages.repair(shared, serverWindow?.attentionKind)
}

/**
 * The account list, in the order the user arranged it.
 *
 * The order is a *local preference* and lives in DataStore rather than in the account row — see
 * [AccountPrefsStore] for the argument, which is short: the database is a cache that may be thrown
 * away and rebuilt at any schema change, and an ordering nobody can reconstruct would go with it.
 *
 * This is the one place that joins the two, so every list of accounts in the app agrees. That
 * matters beyond the settings screen: the first account in the order is the one a new label is
 * created in and the one the composer opens with, so "put my main mailbox at the top" has to mean
 * something everywhere, not just in a list of rows with arrows beside them.
 */
@Singleton
class AccountsRepository
@Inject
constructor(
    private val database: PlMailDatabase,
    private val prefs: AccountPrefsStore,
    private val clients: AccountClients,
    credentials: CredentialStore,
    /** The label rows, which the switch above moves (#293). */
    private val labelGroups: LabelGroupRefresh = LabelGroupRefresh {},
) {

    /**
     * The host the app would be talking to, or null before pairing.
     *
     * The bare host rather than the origin, because it is going into a sentence: "Could not reach
     * nas.local" reads and "Could not reach https://nas.local:8443" does not. Exposed from here
     * rather than read out of the credential store by the UI, so no feature module has to depend on
     * the thing that holds the token to find out the name of a machine.
     */
    val serverHost: Flow<String?> = credentials.connection.map { it?.address?.host }

    /**
     * Where the web app lives — origin and any path prefix, no trailing slash — or null before
     * pairing. For a notification that links to a page there, such as Admin → Updates.
     */
    val webAppBase: Flow<String?> =
        credentials.connection.map {
            it?.address?.let { address -> address.origin + address.pathPrefix }
        }

    /** The account rows, ordered, with nothing else joined onto them. */
    val ordered: Flow<List<AccountEntity>> =
        combine(database.accounts().observeAll(), prefs.prefs) { rows, stored ->
            ordered(rows, stored.order)
        }

    /** Everything the accounts screen draws, apart from what it has to ask the server for. */
    val summaries: Flow<List<AccountSummary>> =
        combine(
            database.accounts().observeAll(),
            prefs.prefs,
            database.accounts().observeCachedWindows(),
        ) { rows, stored, windows ->
            val byAccount = windows.associateBy { it.accountKey }

            ordered(rows, stored.order).map { account ->
                AccountSummary(
                    accountKey = account.uid,
                    accountId = account.accountId,
                    name = account.name,
                    server = account.serverId,
                    lastSyncedAt = account.lastSyncedAt,
                    lastError = account.lastSyncError,
                    isNotifying = account.uid !in stored.muted,
                    cachedMessages = byAccount[account.uid]?.messages ?: 0,
                    oldestCachedAt = byAccount[account.uid]?.oldestReceivedAt,
                    color = account.color,
                    darkColor = account.darkColor,
                )
            }
        }

    /** The same order, once, for the callers that are not composing a screen. */
    suspend fun all(): List<AccountEntity> =
        ordered(database.accounts().all(), prefs.prefs.first().order)

    /** The account a new label, or a new message, belongs to when nobody has said. */
    suspend fun primary(): AccountEntity? = all().firstOrNull()

    /** Whether an account is allowed to interrupt. Read on the sync path, so it takes no flow. */
    suspend fun isNotifying(accountKey: String): Boolean = accountKey !in prefs.prefs.first().muted

    suspend fun setNotifying(accountKey: String, notifying: Boolean) {
        prefs.setMuted(accountKey, muted = !notifying)
    }

    /**
     * Moves one account one place in the user's order.
     *
     * Takes the list the caller is looking at rather than reading it back, because the stored order
     * may not mention every account — a mailbox added on the server has never been ordered — and
     * resolving that here would mean writing an order the user never arranged. Moving the *first*
     * unordered account is what would otherwise silently reorder every other one.
     */
    suspend fun move(accountKey: String, by: Int) {
        val current = all().map { it.uid }
        val from = current.indexOf(accountKey)
        val to = from + by

        // Both guards matter. `from < 0` is an account that has been deleted
        // under the screen; an out-of-range target is the arrow at the end of
        // the list, which is disabled in the UI and reachable by TalkBack's own
        // actions, so it has to be harmless rather than merely unlikely.
        if (from < 0 || to !in current.indices) return

        prefs.setOrder(current.toMutableList().apply { add(to, removeAt(from)) })
    }

    /**
     * What the server says it holds for each account, keyed by the account's local uid.
     *
     * A **session read**, not a request: `urn:plmail:params:jmap:sync` sits in each account's
     * `accountCapabilities`, and the session is already fetched and cached before anything is
     * drawn. That is what replaced the old probe — one `Email/query` per account, ascending, limit
     * one — which cost a round trip each, had to sit behind a button that admitted it, and could
     * only ever report the oldest message the server *happened to have fetched* rather than the
     * window it intends to keep. The two look the same on a mailbox that has finished backfilling
     * and disagree on every mailbox that has not, which is exactly the one somebody is asking
     * about.
     *
     * An empty map means there is no connection, or a server without the extension. Neither is an
     * error and neither has anything to say.
     */
    /**
     * The accounts the server says have stopped working, from a **fresh** session (#121).
     *
     * Fresh because the cached one goes stale on exactly this: the session's state token is a hash
     * of the account ids, so it does not move when a grant dies and nothing would make the app ask
     * again. One GET of the session, made when the mail list opens and on a pull.
     *
     * Empty with no connection, or when the session cannot be read — no banner is better than a
     * banner about a failure to find out.
     */
    suspend fun attention(): List<AccountAttention> {
        val client = clients.current() ?: return emptyList()

        runCatching { client.invalidateSession() }

        val session = runCatching { client.session() }.getOrNull() ?: return emptyList()

        return all().mapNotNull { account ->
            session
                .syncWindow(AccountId(account.accountId))
                ?.takeIf { it.needsAttention }
                ?.let {
                    AccountAttention(
                        accountKey = account.uid,
                        accountId = account.accountId,
                        name = account.name,
                        kind = it.attentionKind,
                        severity = it.attentionSeverity,
                        shared = session.sharedMailbox(AccountId(account.accountId)),
                    )
                }
        }
    }

    /**
     * The oldest message the server holds, per account key (#218).
     *
     * As few requests as the server's call limit allows (#233): per account an oldest-first
     * `Email/query` with `limit: 1` and an `Email/get` of its `receivedAt`, by reference, so the
     * two always travel together. An account the server answers nothing for, or whose request
     * fails, is simply missing from the map; the screen then draws no bar rather than a wrong one.
     */
    suspend fun serverOldest(): Map<String, Long> {
        val client = clients.current() ?: return emptyMap()
        val accounts = database.accounts().all()
        if (accounts.isEmpty()) return emptyMap()

        val limit =
            attempt { client.session().core.maxCallsInRequest }?.coerceAtLeast(CALLS_FOR_OLDEST)
                ?: return emptyMap()

        return accounts
            .chunked(limit / CALLS_FOR_OLDEST)
            .mapNotNull { chunk -> attempt { oldestOf(client, chunk, limit) } }
            .fold(emptyMap()) { all, some -> all + some }
    }

    private suspend fun oldestOf(
        client: JmapClient,
        accounts: List<AccountEntity>,
        limit: Int,
    ): Map<String, Long> {
        val request = RequestBuilder(maxCallsInRequest = limit)
        val gets = accounts.associate { account ->
            val id = AccountId(account.accountId)
            val query =
                request.add(EmailQuery(id, sort = listOf(Comparator.OLDEST_FIRST), limit = 1))
            account.uid to
                request.add(
                    EmailGet(
                        id,
                        idsReference = query.reference("/ids"),
                        properties = listOf("id", "receivedAt"),
                    )
                )
        }

        val results = client.send(request)

        return gets
            .mapNotNull { (key, get) ->
                results.resultOrNull(get)?.list?.firstOrNull()?.receivedAt.toEpochMillis()?.let {
                    key to it
                }
            }
            .toMap()
    }

    /** Null for a request that failed; a cancelled one still cancels. */
    private suspend fun <T> attempt(block: suspend () -> T): T? =
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

    /**
     * The accounts shared with this person (#225), keyed by local uid: whose each is, and what they
     * may do in it. A session read like [serverWindows]; their own accounts are not in the map.
     */
    /**
     * Each shared mailbox's "Show its labels" (#293), by local uid; empty on a server without label
     * groups, where there is no such switch.
     */
    suspend fun sharedLabelSwitches(): Map<String, Boolean> {
        val client = clients.current() ?: return emptyMap()
        val session = runCatching { client.session() }.getOrNull() ?: return emptyMap()
        if (session.accountIds.none { session.supportsLabelGroups(it) }) return emptyMap()

        val request = RequestBuilder(using = Capability.USING_SHARED_MAILBOXES)
        val get = request.add(SharedMailboxGet())
        val answer =
            runCatching { client.send(request).result(get) }.getOrNull() ?: return emptyMap()
        val byId = database.accounts().all().filter { it.isShared }.associateBy { it.accountId }

        return answer.list
            .mapNotNull { row -> row.showLabels?.let { show -> byId[row.id]?.uid?.to(show) } }
            .toMap()
    }

    /** Switches a shared mailbox's labels into or out of the person's rows (#293). */
    suspend fun setShowLabels(accountKey: String, show: Boolean) {
        val account = database.accounts().byUid(accountKey) ?: return
        val client = clients.current() ?: return

        val request = RequestBuilder(using = Capability.USING_SHARED_MAILBOXES)
        val set = request.add(SharedMailboxShowLabels(account.accountId, show))
        val answer = client.send(request).result(set)

        answer.notUpdated[account.accountId]?.let { error(it.description ?: it.type) }
        labelGroups.refresh()
    }

    suspend fun sharedMailboxes(): Map<String, SharedMailboxCapability> {
        val client = clients.current() ?: return emptyMap()
        val session = runCatching { client.session() }.getOrNull() ?: return emptyMap()

        return database
            .accounts()
            .all()
            .mapNotNull { account ->
                session.sharedMailbox(AccountId(account.accountId))?.let { account.uid to it }
            }
            .toMap()
    }

    /**
     * The local uids of the accounts this person may share (#226): see `Session.mayShareOwn`. A
     * session read like [serverWindows].
     */
    suspend fun shareable(): Set<String> {
        val client = clients.current() ?: return emptySet()
        val session = runCatching { client.session() }.getOrNull() ?: return emptySet()

        return database
            .accounts()
            .all()
            .filter { session.mayShareOwn(AccountId(it.accountId)) }
            .mapTo(mutableSetOf()) { it.uid }
    }

    suspend fun serverWindows(): Map<String, SyncWindow> {
        val client = clients.current() ?: return emptyMap()
        val session = runCatching { client.session() }.getOrNull() ?: return emptyMap()

        return database
            .accounts()
            .all()
            .mapNotNull { account ->
                session.syncWindow(AccountId(account.accountId))?.let { account.uid to it }
            }
            .toMap()
    }
}

/**
 * An account that has stopped working, as the session reports it (pl_mail's
 * `AccountHealthInspector`).
 *
 * [kind] and [severity] are the server's tokens — `account_reconnect`, `critical` — never parsed
 * into enums, so a kind this build does not know still reaches the screen as "needs attention".
 */
data class AccountAttention(
    val accountKey: String,
    val accountId: String,
    val name: String,
    val kind: String?,
    val severity: String?,
    /** Whose mailbox it is, when not the person's own (#225); null for their own. */
    val shared: SharedMailboxCapability? = null,
) {
    /** Where to fix it on the web, or null when somebody else has to (#225). */
    val repairPage: String?
        get() = WebPages.repair(shared, kind)

    /**
     * Whether it is worth a banner over the mail list. Critical — no new mail until it is fixed —
     * or no severity at all, which an unknown problem is treated as. Warnings and notices stay on
     * the Accounts screen, where the user goes looking.
     */
    val interrupts: Boolean
        get() = severity == null || severity == "critical"
}

/**
 * The stored order applied to the rows that actually exist.
 *
 * Pure, and separate from the repository, because every interesting case is a disagreement between
 * two lists that were written at different times and neither of them is wrong:
 *
 * - **An account in the order that no longer exists** — a mailbox removed on the server, or the
 *   user re-paired against a different one. Dropped silently; keeping it would put a row in the
 *   list for mail nobody can reach.
 * - **An account that exists and was never ordered** — a mailbox added on the server since the last
 *   time anybody touched this screen. Appended, in the *server's* own order, rather than sorted
 *   into the middle: the user's arrangement is about the accounts they arranged, and a newcomer
 *   inserting itself above them is the kind of surprise that makes people distrust a setting.
 * - **No stored order at all**, which is every user until they open the screen. Falls through to
 *   the session's order, which is what the account row's `sortIndex` already holds.
 */
internal fun ordered(rows: List<AccountEntity>, order: List<String>): List<AccountEntity> {
    if (order.isEmpty()) return rows

    val byUid = rows.associateBy { it.uid }

    // `distinct()` on the *keys*, before the lookup. A uid appearing twice in
    // the stored list would otherwise put the same account in the result twice
    // — which draws two rows for one mailbox, and makes the arrows move
    // whichever copy `indexOf` happens to find. Nothing in the app writes a
    // duplicate today; that is exactly the kind of thing that stops being true
    // quietly.
    val arranged = order.distinct().mapNotNull { byUid[it] }
    val known = arranged.mapTo(mutableSetOf()) { it.uid }

    return arranged + rows.filterNot { it.uid in known }
}

/**
 * An `Email/query` and the `Email/get` that reads its answer: see
 * `AccountsRepository.serverOldest`.
 */
private const val CALLS_FOR_OLDEST = 2
