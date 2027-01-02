package de.plmail.core.data

import androidx.paging.ExperimentalPagingApi
import androidx.paging.InvalidatingPagingSourceFactory
import androidx.paging.LoadType
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingState
import androidx.paging.RemoteMediator
import de.plmail.core.database.PlMailDatabase
import de.plmail.core.database.StoreKey
import de.plmail.core.database.ThreadEntity
import de.plmail.core.datastore.CredentialStore
import de.plmail.jmap.client.JmapClient
import de.plmail.jmap.mail.EmailFilter
import de.plmail.jmap.mail.Keyword
import de.plmail.jmap.methods.IdentityGet
import de.plmail.jmap.methods.InboxTabGet
import de.plmail.jmap.methods.MailboxGet
import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.Capability
import de.plmail.jmap.protocol.MailboxId
import de.plmail.jmap.protocol.RequestBuilder
import de.plmail.jmap.protocol.Session
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The lists the app can show. Ids are stable, because they key the feed table. */
enum class Feed(val id: String) {
    /** Every account's inbox, merged. The product's default view. */
    UNIFIED_INBOX("unified.inbox"),

    /**
     * The current search. One at a time, cleared as each new query starts.
     *
     * Shares the feed table so results page and draw exactly like the inbox, but never shows its
     * rows before a refresh: they answer the previous query. See [SearchRepository].
     */
    SEARCH("search.results"),
}

/**
 * Told that an account has just answered.
 *
 * One method rather than the whole of [FeedRepository], for the same reason [KnownLabels] is one
 * method rather than the whole of `LabelRepository`: [DeltaSync] has no business holding a class
 * that builds pagers and opens sockets, and a seam this narrow cannot quietly grow into one.
 */
fun interface ReachableAccounts {
    fun answered(accountKey: String)
}

/**
 * The unified inbox, as pages.
 *
 * Builds one [AccountPager] per JMAP account behind the stored credential — one credential reaches
 * several mailboxes — and hands them to a [FeedMediator] that fills the table Paging reads.
 */
@Singleton
class FeedRepository
@Inject
constructor(
    private val database: PlMailDatabase,
    private val credentials: CredentialStore,
    private val clients: AccountClients,
    private val mail: MailRepository,
    /**
     * Where the directory refresh runs when a cached list is already on screen.
     *
     * Process-lifetime rather than the caller's, because the refresh outlives the flow that started
     * it by construction: the point of doing it here is that nobody is waiting for it, and a scope
     * tied to the screen would cancel it the moment the user switched view — which is the exact
     * moment it was started.
     */
    @ApplicationScope private val scope: CoroutineScope,
    private val repages: RepageSignal,
    private val unifiedInboxes: UnifiedInboxRepository,
    /** The rows of the merged label list, read with the folders (#293). */
    private val labelGroups: LabelGroupRefresh,
) : ReachableAccounts {

    private val _failures = MutableStateFlow<List<SourceFailure>>(emptyList())

    /**
     * Serialises the directory refresh, and remembers when the last one finished.
     *
     * Both halves are one guard. The lock single-flights — flipping between Inbox, Promotions and a
     * label in three seconds starts three refreshes, and a server advertising four concurrent
     * requests that is frequently a Raspberry Pi should see one. The timestamp is what makes the
     * queued callers *cheap* rather than merely late: each takes the lock, sees a refresh newer
     * than [DIRECTORY_REFRESH_INTERVAL], and returns without asking anything.
     */
    private val directoryLock = Mutex()
    private var directoryRefreshedAt = 0L

    /**
     * The mediator's own report of how many rows it has just committed, per feed.
     *
     * Unbuffered and conflated: a report is only interesting until the next one, and a subscriber
     * that arrives late gets the truth from Room instead — see [rowsHeld].
     */
    private val mediatorRowCounts = MutableSharedFlow<Pair<String, Int>>(extraBufferCapacity = 16)

    /**
     * Accounts that could not be reached on the last pull.
     *
     * Separate from the paging stream on purpose: a failure must not interrupt the rows, because
     * the whole point is that three working accounts keep drawing while a fourth is down.
     */
    val failures = _failures.asStateFlow()

    /**
     * Withdraws the claim that this account cannot be reached.
     *
     * [_failures] used to be rewritten only by a page load, so the "could not reach nas.local"
     * banner outlived the outage that caused it: nothing re-pages until the user scrolls, and on a
     * list that already fits the screen they never will. The banner then sat over mail that was, by
     * that point, being synced perfectly well — which teaches people to ignore the one message the
     * app has for a server that really is down.
     *
     * A whole-server failure is cleared by *any* account answering, deliberately. That entry means
     * the session itself could not be fetched, and a successful sync is proof that it can be: there
     * is no narrower fact to withdraw, because the failure never named an account in the first
     * place.
     */
    override fun answered(accountKey: String) {
        _failures.update { held ->
            held.filterNot { it.accountKey == accountKey || it.isWholeServer }
        }
    }

    /**
     * How many conversations one list holds, from the two things that know.
     *
     * The list needs this to draw an honest empty state, and Paging's item count is the wrong
     * source for it: it is this table seen one Room invalidation later, and the gap is widest on a
     * list's first visit, when the same query executor that delivers the invalidation is busy
     * writing the messages the rows point at. In that gap the mediator has committed rows, Paging
     * reports none, and neither load state is loading — which is indistinguishable from an empty
     * label unless something else answers.
     *
     * So two reporters of one number, merged, newest wins. Room is the authority and covers
     * everything that writes the table — a delta sync, an archive, a label being emptied by
     * somebody else. [FeedMediator] covers the one moment Room is late for, because it publishes
     * after its transaction commits and before the load state the list watches has flipped. They
     * cannot disagree for long and cannot disagree in a way that hides rows: both read the same
     * table, and Room re-runs its query on every invalidation rather than replaying a cached value.
     */
    fun rowsHeld(feedId: String): Flow<Int> =
        merge(
            database.feed().observeCount(feedId),
            mediatorRowCounts.filter { (id, _) -> id == feedId }.map { (_, count) -> count },
        )

    /**
     * One inbox category, merged across accounts — a Gmail tab.
     *
     * **The category is a condition on the query, not a sieve over its results**, and that is the
     * whole reason `EmailFilter.ThreadCategory` was asked of the server rather than worked around
     * here. A page is twenty-five messages; if the filtering happened on this side, a page
     * containing two Promotions would put two rows on screen and report the page as full, and the
     * list would look almost empty while more existed further down. Nothing on the device can tell
     * that from a genuinely quiet tab.
     *
     * The Inbox binding is part of the filter because categories are an *inbox* idea: the server
     * classifies mail as it arrives and never stops, so a conversation moved to Trash keeps its
     * category, and a tab without the mailbox condition would show the bin's promotions alongside
     * the inbox's. **An account whose binding is not known is left out**, never paged without it
     * (#115): with no mailbox condition the list was the account's whole mailbox, Trash included,
     * and on an account whose `Identity/get` kept failing that was not a first-run corner but every
     * launch. The list is built again when the binding arrives — see [inboxBound].
     *
     * **Primary on a server with no classifier is the whole inbox**, and the category condition is
     * dropped rather than answered. That is what lets [MailView.START] be a constant instead of
     * something the app has to wait on a query to decide — see [MailView]. Asking a plMail that
     * predates the extension for `threadCategory = primary` returns nothing, so the one destination
     * the app opens on would be empty on exactly the servers least able to explain why. The
     * condition is dropped only for Primary: the other four have no honest reading there and are
     * not offered, because [LabelRepository.observeHasCategories] is false and the sidebar draws
     * none of them.
     */
    fun category(
        category: MailCategory,
        pageSize: Int = PAGE_SIZE,
        inbox: String? = null,
    ): Flow<PagingData<ThreadEntity>> = feed(categorySpec(category, inbox), pageSize)

    private fun categorySpec(category: MailCategory, inbox: String?) =
        FeedSpec(
            MailView.Category(category, inbox).feedId,
            skipAccountsWithoutFilter = true,
            inbox = inbox,
        ) { accountKey, _ ->
            database.categoryFilter(accountKey, category)
        }

    /**
     * One of the inbox tabs the reader made on the web, merged across accounts.
     *
     * [category] with `threadInboxTab` as the only possible condition: a tab of the reader's own
     * exists only on a server with the extension, and there is no category to fall back to. An
     * account with no cached tabs is dropped from the merge rather than queried unfiltered, for the
     * reason [labelled] drops one without a binding — the alternative is that account's whole inbox
     * under a tab called "Shipping".
     */
    fun tab(view: MailView.Tab, pageSize: Int = PAGE_SIZE): Flow<PagingData<ThreadEntity>> =
        feed(tabSpec(view), pageSize)

    private fun tabSpec(view: MailView.Tab) =
        FeedSpec(view.feedId, skipAccountsWithoutFilter = true, inbox = view.inbox) { accountKey, _
            ->
            if (
                !database.wantsInboxTabs(accountKey) ||
                    database.enabledTabKeys(accountKey)?.contains(view.key) != true
            ) {
                return@FeedSpec null
            }

            val inTab = EmailFilter.ThreadInboxTab(view.key)

            // Left out without its Inbox binding, as in [category] (#115): the
            // tab alone is every folder's mail filed under it, Trash included.
            database.mailboxes().byRole(accountKey, INBOX_ROLE)?.let {
                EmailFilter.And(listOf(EmailFilter.InMailbox(MailboxId(it.mailboxId)), inTab))
            }
        }

    /**
     * One label's mail, merged across every account that binds it.
     *
     * Accounts with no binding for the label are **dropped from the merge entirely**, not queried
     * unfiltered. That distinction is the whole difference between "this label, everywhere" and
     * "this label in one account plus the other account's entire mailbox", and the second one looks
     * exactly like a broken filter to whoever is reading it.
     */
    fun labelled(label: Label, pageSize: Int = PAGE_SIZE): Flow<PagingData<ThreadEntity>> =
        feed(labelSpec(label), pageSize)

    /**
     * All Mail (#282): everything outside Spam and the bin, the web's rule, in every account that
     * has the view. Its Mailbox is a label no mail carries, so `inMailbox` would list nothing.
     */
    private fun allMailSpec(label: Label): FeedSpec {
        val accounts = label.bindings.map { it.accountKey }.toSet()

        return FeedSpec(label.feedId, skipAccountsWithoutFilter = true) { accountKey, _ ->
            if (accountKey !in accounts) return@FeedSpec null

            val outside =
                listOf(TRASH_ROLE, ALL_MAIL_JUNK_ROLE).mapNotNull { role ->
                    database.mailboxes().byRole(accountKey, role)?.let {
                        EmailFilter.InMailbox(MailboxId(it.mailboxId))
                    }
                }

            // An account with neither is one whose folders have not arrived yet: its whole
            // mailbox would be listed, the bin included, so it waits for them.
            outside.takeIf { it.isNotEmpty() }?.let(EmailFilter::Not)
        }
    }

    /** Starred mail outside the bin, the web's own rule (#224). */
    private val starredSpec =
        FeedSpec(STARRED.feedId, skipAccountsWithoutFilter = true) { accountKey, _ ->
            // The person's own, as on the web: a shared mailbox's stars are everybody's.
            if (database.accounts().byUid(accountKey)?.isShared == true) return@FeedSpec null

            val starred = EmailFilter.HasKeyword(Keyword.FLAGGED)

            database.mailboxes().byRole(accountKey, TRASH_ROLE)?.let {
                EmailFilter.And(
                    listOf(
                        starred,
                        EmailFilter.Not(listOf(EmailFilter.InMailbox(MailboxId(it.mailboxId)))),
                    )
                )
            } ?: starred
        }

    private fun labelSpec(label: Label): FeedSpec {
        if (label.key == STARRED.key) return starredSpec
        if (label.role == ALL_MAIL_ROLE) return allMailSpec(label)

        val byAccount = label.bindings.associate { it.accountKey to it.mailboxId }

        return FeedSpec(label.feedId, skipAccountsWithoutFilter = true) { accountKey, _ ->
            byAccount[accountKey]?.let { EmailFilter.InMailbox(MailboxId(it)) }
        }
    }

    /**
     * The accounts whose Inbox binding is cached: the ones an inbox list can page (#115).
     *
     * Every inbox list leaves out an account without one, and a pager reads which accounts it pages
     * when it is built — so the list on screen is built again when this changes, or an account
     * whose mailboxes arrived after it would stay missing until the user switched list.
     */
    val inboxBound: Flow<Set<String>> =
        database
            .mailboxes()
            .observeAll()
            .map { boxes ->
                boxes.filter { it.role == INBOX_ROLE }.mapTo(mutableSetOf()) { it.accountKey }
            }
            .distinctUntilChanged()

    /** Whichever list the sidebar has selected. One entry point, so the caller has no `when`. */
    fun forView(view: MailView, pageSize: Int = PAGE_SIZE): Flow<PagingData<ThreadEntity>> =
        when (view) {
            is MailView.Category -> category(view.category, pageSize, view.inbox)
            is MailView.Labelled -> labelled(view.label, pageSize)
            is MailView.Tab -> tab(view, pageSize)
        }

    private fun specFor(view: MailView): FeedSpec =
        when (view) {
            is MailView.Category -> categorySpec(view.category, view.inbox)
            is MailView.Labelled -> labelSpec(view.label)
            is MailView.Tab -> tabSpec(view)
        }

    /** The lists [prefetch] has filled, or found empty on the server, in this process. */
    private val prefetched = mutableSetOf<String>()
    private val prefetching = Mutex()

    /**
     * The first page of each of [views] that has never been paged, fetched behind the list on
     * screen, so opening one draws from disk rather than waiting on the server.
     *
     * A list with no rows was the one wait left in switching lists: [FeedMediator] skips the server
     * when the table can answer and has to go to it when the table cannot, and every list the user
     * had not yet opened was such a list. This is that same first load, run by the same mediator
     * over the same sources, so what it writes is exactly what opening the list would have written
     * — a page the list then extends with its own appends.
     *
     * Only lists with no rows: one that has some is kept up to date by the sync, and refreshing it
     * here would be the network traffic this is meant to take off the screen's path, spent where
     * nobody is looking. Each list is tried once per process when it succeeds; one whose server did
     * not answer is tried again next time. Nothing before the accounts are cached: a first run
     * pages its first list in front of the screen, and that list is the one shown.
     */
    @OptIn(ExperimentalPagingApi::class)
    suspend fun prefetch(views: List<MailView>, pageSize: Int = PAGE_SIZE) = prefetching.withLock {
        val connection = credentials.connection.first() ?: return@withLock
        val client = clients.current() ?: return@withLock
        val server = connection.address.origin
        val accounts =
            database
                .accounts()
                .all()
                .filter { it.serverId == server }
                .map {
                    it.uid to AccountId(it.accountId)
                }

        if (accounts.isEmpty()) return@withLock

        for (view in views) {
            val spec = specFor(view)
            if (spec.feedId in prefetched) continue
            if (database.feed().count(spec.feedId) > 0) {
                prefetched += spec.feedId
                continue
            }

            val (skipOutside, filterWithin) = scoped(spec, server)
            val sources = sourcesFor(spec.feedId, client, accounts, skipOutside, filterWithin)
            if (sources.isEmpty()) continue

            val result =
                FeedMediator(
                        feedId = spec.feedId,
                        database = database,
                        sources = sources,
                        onRowsHeld = { held -> mediatorRowCounts.tryEmit(spec.feedId to held) },
                    )
                    .load(
                        LoadType.REFRESH,
                        PagingState(
                            pages = emptyList(),
                            anchorPosition = null,
                            config = pagingConfig(pageSize),
                            leadingPlaceholderCount = 0,
                        ),
                    )

            if (result is RemoteMediator.MediatorResult.Success) prefetched += spec.feedId
        }
    }

    /**
     * A list's accounts narrowed to its unified inbox (pl_mail#265), and whether an account the
     * list has no filter for is left out. See [feed].
     */
    private suspend fun scoped(
        spec: FeedSpec,
        server: String,
    ): Pair<Boolean, suspend (String, AccountId) -> EmailFilter?> {
        val members = spec.inbox?.let { unifiedInboxes.accountsOf(server, it).orEmpty() }
        val filterWithin: suspend (String, AccountId) -> EmailFilter? = { accountKey, accountId ->
            if (members != null && accountKey !in members) null
            else spec.filterFor(accountKey, accountId)
        }

        return (spec.skipAccountsWithoutFilter || members != null) to filterWithin
    }

    /**
     * [inbox] narrows the list to one unified inbox's accounts (pl_mail#265). An account outside it
     * is dropped from the merge, never queried unfiltered — the same rule as a label's — and an
     * inbox this device no longer knows lists nothing rather than everything.
     */
    private fun feed(spec: FeedSpec, pageSize: Int): Flow<PagingData<ThreadEntity>> = flow {
        val feedId = spec.feedId
        val connection = credentials.connection.first()

        if (connection == null) {
            // No server yet. An empty stream rather than an error: onboarding
            // is what fixes this, and it is already on screen.
            emitAll(flowOf(PagingData.empty()))
            return@flow
        }

        // The shared client, whose Session is already known: a client of its
        // own asked the server for it again on every switch of list.
        val client =
            clients.current()
                ?: run {
                    emitAll(flowOf(PagingData.empty()))
                    return@flow
                }

        val server = connection.address.origin

        val (skipOutside, filterWithin) = scoped(spec, server)

        // The accounts this server has already been seen to have. Everything
        // needed to build a pager is in this row -- the JMAP account id and the
        // key the mailbox and label tables are scoped by -- and the pager needs
        // nothing else, because `JmapClient.session()` is cached, single-flighted
        // and called lazily by `send()`. So the round trip happens if and only if
        // the mediator actually goes to the network, which it skips whenever the
        // feed table can answer.
        val cached = database.accounts().all().filter { it.serverId == server }

        if (cached.isNotEmpty()) {
            // Behind the rows, not in front of them. This preamble used to be
            // blocking, and it defeated the whole of `FeedMediator`: the mediator
            // skips its initial refresh precisely so a cold launch draws from
            // disk, and then every cold launch and every sidebar switch sat on
            // "Fetching your mail…" waiting for a session and a MailboxGet per
            // account -- for names, bindings and identities that were already in
            // Room.
            scope.launch { refreshDirectory(client, server) }

            emitAll(
                pagerFor(
                    feedId = feedId,
                    pageSize = pageSize,
                    client = client,
                    accounts = cached.map { it.uid to AccountId(it.accountId) },
                    skipAccountsWithoutFilter = skipOutside,
                    filterFor = filterWithin,
                )
            )
            return@flow
        }

        // Nothing cached -- a first run, right after pairing. There is no list to
        // show behind a background refresh, so the directory is fetched in front
        // of the first page as it always was.
        //
        // The session is the one call here that can fail before any row exists,
        // and it throws rather than returning — a revoked app password is a
        // `NotAuthenticated`, and an unreachable server an IO failure. Left to
        // propagate it reaches `cachedIn(viewModelScope)` with nothing between,
        // which is an uncaught exception on the main thread: the app dies at
        // launch rather than showing the mail it already has on disk. Found by
        // reseeding the test stack, which is exactly what "my credential stopped
        // working" looks like.
        val session = runCatching {
            client.session()
        }
            .getOrElse { failure ->
                publishServerFailure(server, failure)

                // The cached rows, still paged from the local table. An
                // expired credential must not empty someone's inbox on
                // screen; it stops it being refreshed, which the banner
                // says.
                emitAll(cachedOnly(feedId, pageSize))
                return@flow
            }

        // Written before the first page, so the sidebar and the per-account
        // banner have names to show even while the first query is in flight.
        // The user switching the inbox between tabs and one list on the web
        // changes what Primary holds, so a Primary on screen is re-paged under
        // its new filter rather than left holding the old one's rows.
        mail.replaceAccounts(server, session).forEach(repages::repage)

        // And the label bindings, because everything else needs them: the inbox
        // filter below, and every move action, which is expressed as adding or
        // removing a binding id that differs per account. Without this the list
        // silently pages the whole mailbox and archiving silently does nothing.
        refreshBindings(client, server, session)

        // This *was* the directory refresh, so the throttle counts it. Without
        // this the very next view switch after pairing -- which is now a cached
        // one, because the lines above filled the accounts table -- would ask the
        // server for the whole directory again a second later.
        directoryLock.withLock { directoryRefreshedAt = now() }

        emitAll(
            pagerFor(
                feedId = feedId,
                pageSize = pageSize,
                client = client,
                accounts =
                    session.mailAccountIds.map {
                        StoreKey.account(server, it.value) to AccountId(it.value)
                    },
                skipAccountsWithoutFilter = skipOutside,
                filterFor = filterWithin,
            )
        )
    }

    /**
     * The paged list itself, over whichever accounts the caller resolved.
     *
     * Takes the accounts rather than finding them, because the two callers above differ in exactly
     * that: one read them from Room and one from a session it had to wait for. Everything after
     * that point is identical, and two copies of it is how the cached path and the first-run path
     * come to build subtly different pagers.
     */
    @OptIn(ExperimentalPagingApi::class)
    private suspend fun pagerFor(
        feedId: String,
        pageSize: Int,
        client: JmapClient,
        accounts: List<Pair<String, AccountId>>,
        skipAccountsWithoutFilter: Boolean,
        filterFor: suspend (accountKey: String, accountId: AccountId) -> EmailFilter?,
    ): Flow<PagingData<ThreadEntity>> {
        val sources = sourcesFor(feedId, client, accounts, skipAccountsWithoutFilter, filterFor)

        // Invalidated by the mediator after each write, not only by Room: see
        // FeedMediator.onWritten for the first page this used to lose (#41).
        val pages = InvalidatingPagingSourceFactory { database.feed().pagingSource(feedId) }

        val mediator =
            FeedMediator(
                feedId = feedId,
                database = database,
                sources = sources,
                onFailures = { failed -> _failures.update { failed } },
                onRowsHeld = { held -> mediatorRowCounts.tryEmit(feedId to held) },
                onWritten = pages::invalidate,
            )

        val pager =
            Pager(
                    config = pagingConfig(pageSize),
                    remoteMediator = mediator,
                    pagingSourceFactory = pages,
                )
                .flow

        // The in-process half of making `NeedsRepage` mean anything. A sync that
        // finds the server can no longer answer from an account's stored
        // position clears its cursor, which is what a list built *afterwards*
        // reads -- this list was built before it, and without being told would go
        // on drawing rows that nothing can bring up to date. Only that account
        // is paged again; the others' rows are still right.
        return channelFlow {
            launch { repages.accounts.collect { mediator.repage(it) } }
            pager.collect { send(it) }
        }
    }

    /** One pager per account the list reads, each with its own filter. See [pagerFor]. */
    private suspend fun sourcesFor(
        feedId: String,
        client: JmapClient,
        accounts: List<Pair<String, AccountId>>,
        skipAccountsWithoutFilter: Boolean,
        filterFor: suspend (accountKey: String, accountId: AccountId) -> EmailFilter?,
    ): List<AccountPager> = accounts.mapNotNull { (accountKey, accountId) ->
        // "In this label" is a binding id, and the binding differs per
        // account -- resolved per account rather than shared.
        val filter = filterFor(accountKey, accountId)

        // A list scoped to one label must exclude an account that does
        // not have it. Falling through to an unfiltered pager here would
        // merge that account's *whole* mailbox into the label's rows,
        // which reads as a filter that stopped working rather than as an
        // account that never had the label.
        if (filter == null && skipAccountsWithoutFilter) return@mapNotNull null

        AccountPager(
            accountKey = accountKey,
            accountId = accountId,
            client = client,
            filter = filter,
            onPage = { emails, threads, states, members ->
                mail.storeEmails(accountKey, emails, threads, fetchedAt = now(), members)

                // The cursors delta sync resumes from. Recorded here
                // because a page is the only place they are reported, and
                // without them every push triggers a sync that finds no
                // cursor and gives up.
                mail.recordEmailState(accountKey, states.email)
                mail.recordThreadState(accountKey, states.thread)
            },
        )
    }

    private fun pagingConfig(pageSize: Int) = feedPagingConfig(pageSize)

    /**
     * Brings account names, label bindings and identities up to date, behind a list already drawn.
     *
     * Throttled and single-flighted together — see [directoryLock]. The suspension on the lock is
     * what makes the throttle free: a caller that arrives during a refresh waits for it and then
     * finds its own work already done, rather than deciding on a stale timestamp.
     */
    private suspend fun refreshDirectory(client: JmapClient, server: String) {
        directoryLock.withLock {
            if (now() - directoryRefreshedAt < DIRECTORY_REFRESH_INTERVAL) return

            // Asked afresh, because the client is shared and keeps its Session
            // for as long as the process lives: an account added on the web, or
            // the inbox switched between tabs and one list, arrives in it and
            // nowhere else. Every list used to get a client of its own and so a
            // fresh Session on every switch; this is the same news once an
            // interval rather than once a tap.
            val session = runCatching {
                client.invalidateSession()
                client.session()
            }
                .getOrElse { failure ->
                    // The same banner the blocking path raised, for the same
                    // reason: the list is drawing rows nothing is refreshing, and
                    // the one thing worse than saying so is not saying so. The
                    // rows stay -- this path never touches them.
                    publishServerFailure(server, failure)
                    return
                }

            // The user switching the inbox between tabs and one list on the web
            // changes what Primary holds, so a Primary on screen is re-paged under
            // its new filter rather than left holding the old one's rows.
            mail.replaceAccounts(server, session).forEach(repages::repage)
            refreshBindings(client, server, session)

            // Stamped only where the session answered -- the failure path above
            // returns without setting it, so a server that is down is retried on
            // the next view switch rather than being throttled out for the whole
            // interval.
            directoryRefreshedAt = now()
        }
    }

    /** Mailboxes, identities and inbox tabs, per account, each account's failure its own. */
    private suspend fun refreshBindings(client: JmapClient, server: String, session: Session) {
        // Every account in one request, or as few as the server's call limit
        // allows. One request per account was six round trips in a row on a
        // phone with six, on every directory refresh.
        val perRequest = (session.core.maxCallsInRequest / CALLS_PER_ACCOUNT).coerceAtLeast(1)
        val probing = mutableListOf<Pair<String, AccountId>>()

        session.mailAccountIds.chunked(perRequest).forEach { chunk ->
            // Asked of the session rather than tried: a server that predates the
            // extension refuses a request declaring it with `unknownCapability`,
            // which would take the mailboxes in the same batch down with it.
            val withTabs = chunk.filter { session.supportsInboxTabs(it) }.toSet()

            val request =
                RequestBuilder(
                    using =
                        if (withTabs.isNotEmpty()) Capability.USING_INBOX_TABS
                        else Capability.USING_MAIL,
                    maxCallsInRequest = session.core.maxCallsInRequest,
                )

            val calls = chunk.map { accountId ->
                Triple(
                    accountId,
                    request.add(MailboxGet(accountId)),
                    // In the same batch rather than its own round trip.
                    // Identities are what the composer's From row is drawn
                    // from, and a composer opened before the first sync
                    // would otherwise have nothing to send as.
                    request.add(IdentityGet(accountId)) to
                        // And the tabs, for the same reason and the
                        // sidebar's sake: they are drawn beside the labels,
                        // and a strip that arrived one round trip after them
                        // would redraw the top of the drawer.
                        accountId.takeIf { it in withTabs }?.let { request.add(InboxTabGet(it)) },
                )
            }

            val results = runCatching { client.send(request) }.getOrNull() ?: return@forEach

            // Each account on its own answers: one whose mailboxes failed keeps
            // what it had, and the others are not held back by it.
            calls.forEach { (accountId, mailboxes, rest) ->
                val (identities, tabs) = rest
                val accountKey = StoreKey.account(server, accountId.value)
                val boxes = results.resultOrNull(mailboxes) ?: return@forEach

                // The mailboxes whatever the identities did (#115). Both used to
                // have to answer, so an account whose Identity/get failed never
                // had its Inbox binding stored -- and its inbox was paged as the
                // whole mailbox. The composer keeps the identities it had.
                mail.replaceMailboxes(accountKey, boxes.list, boxes.state)
                results.resultOrNull(identities)?.let {
                    mail.replaceIdentities(accountKey, it.list)
                }

                // An account that stopped advertising the extension -- a server
                // rolled back -- goes back to the five built-ins rather than
                // keeping tabs it can no longer query. One whose InboxTab/get
                // failed on its own keeps the tabs it had: the strip is not worth
                // the mailboxes above it, or the banner below.
                if (tabs == null) {
                    mail.replaceInboxTabs(accountKey, emptyList(), state = null)
                } else {
                    results.resultOrNull(tabs)?.let {
                        mail.replaceInboxTabs(accountKey, it.list, it.state)
                    }
                    probing += accountKey to accountId
                }

                // This account just answered two methods, which is the whole of
                // what a "could not reach it" banner claims it cannot do. Said
                // here rather than left to the next sync: on the cached path
                // nothing else runs, so a banner raised by one failed refresh
                // would sit over mail that is being refreshed perfectly well.
                answered(accountKey)
            }
        }

        // And which tabs hold mail, now that both the tabs and the Inbox binding
        // are known (#52). A request per account, since each can carry fifteen
        // probes, but side by side rather than one after another.
        coroutineScope {
            // The unified inboxes beside them (pl_mail#265): which accounts each
            // inbox lists changes when an account is added or removed without a
            // UnifiedInbox change, so they are read with every directory refresh,
            // which is what follows the Session's accounts.
            val inboxes = async { runCatching { unifiedInboxes.fetch(client, server, session) } }
            val rows = async { runCatching { labelGroups.refresh() } }

            probing
                .map { (accountKey, accountId) ->
                    async { database.probeInboxTabs(client, accountKey, accountId) }
                }
                .awaitAll()

            inboxes.await()
            rows.await()
        }
    }

    private fun publishServerFailure(server: String, failure: Throwable) {
        _failures.update {
            listOf(
                SourceFailure(
                    // The origin, because there is nothing else: the call that
                    // would have named the accounts is the one that just failed.
                    accountKey = server,
                    error = failure,
                    isWholeServer = true,
                )
            )
        }
    }

    /**
     * The feed table alone, with no mediator behind it.
     *
     * What the list falls back to when the server cannot be reached at all. Paging without a
     * `RemoteMediator` simply never appends, which is the honest behaviour: there is nothing to
     * append from.
     */
    private fun cachedOnly(feedId: String, pageSize: Int): Flow<PagingData<ThreadEntity>> =
        Pager(
                config = feedPagingConfig(pageSize),
                pagingSourceFactory = { database.feed().pagingSource(feedId) },
            )
            .flow

    private fun now(): Long = System.currentTimeMillis()

    private companion object {
        const val PAGE_SIZE = 25
        const val INBOX_ROLE = "inbox"

        /**
         * How long a directory refresh stands for.
         *
         * A minute, not an hour: mailbox and identity lists change rarely, but when they do — a
         * label created in the browser — the user is usually about to look for it. Long enough that
         * flipping between four views costs one refresh rather than four, which is the only thing
         * this is defending against; the periodic sync covers the rest.
         */
        const val DIRECTORY_REFRESH_INTERVAL = 60_000L
    }
}

/**
 * How every list pages the feed table.
 *
 * Room's PagingSource reads from disk, so a generous prefetch costs a query rather than a round
 * trip.
 *
 * Placeholders on, because a list is reloaded far more often than it looks (#194). Any write to the
 * tables the feed query reads invalidates it: a page the mediator stored, a sync, the conversations
 * on screen downloaded once the list comes to rest. Without placeholders a reload hands the screen
 * only the window it re-read, starting at index 0, so a list resting at row 300 found that row near
 * the top of 75 and lost its place, which looked like a jump back to newer mail. With them Room
 * counts the whole list and every row keeps its index across a reload.
 */
internal fun feedPagingConfig(pageSize: Int) =
    PagingConfig(pageSize = pageSize, prefetchDistance = pageSize, enablePlaceholders = true)

private suspend fun <T> kotlinx.coroutines.flow.FlowCollector<T>.emitAll(source: Flow<T>) {
    source.collect { emit(it) }
}

/** Mailboxes, identities and inbox tabs: what one account asks for in a directory refresh. */
private const val CALLS_PER_ACCOUNT = 3

/**
 * What one account's part of an inbox category list is paged with, or null where the account is
 * left out of it. See [FeedRepository.category] for the rules; a function of its own so the rule
 * that matters most here (#115: never the whole mailbox) can be tested without a pager.
 */
internal suspend fun PlMailDatabase.categoryFilter(
    accountKey: String,
    category: MailCategory,
): EmailFilter? {
    // An account whose Inbox binding is not known yet is left out of
    // the list rather than paged without it (#115). Unfiltered, the
    // "inbox" was that account's whole mailbox -- Trash included, so
    // a deleted message stayed in it -- and the rows stayed after the
    // binding arrived. The list is built again when it does: see
    // [inboxBound].
    val inbox =
        mailboxes().byRole(accountKey, "inbox")?.let {
            EmailFilter.InMailbox(MailboxId(it.mailboxId))
        } ?: return null

    // Read per pager rather than held: it flips at most once in an
    // install's life, on the sync that first brings back a classified
    // conversation, and a pager built before that is rebuilt when the
    // user next switches view.
    //
    // The same where the user has asked for one list: Primary is then
    // the whole inbox, unfiltered, as the web's single list is. Read per
    // account because it is kept per account row; it is the same answer
    // on every one of them.
    if (
        category == MailCategory.PRIMARY && (!classifies(accountKey) || !wantsInboxTabs(accountKey))
    ) {
        return inbox
    }

    // The reader's arrangement where the server has one, because that is
    // what the web lists under this tab: without it Promotions would go on
    // holding the mail one of their filters filed in a tab of their own,
    // and Primary would lose a category they switched off. The tabs are
    // read from the cache, which the directory refresh fills before a
    // pager is built.
    val inCategory =
        if (enabledTabKeys(accountKey) != null) EmailFilter.ThreadInboxTab(category.wire)
        else EmailFilter.ThreadCategory(category.wire)

    return EmailFilter.And(listOf(inbox, inCategory))
}

/**
 * What a list is, before it is built: its feed, its unified inbox, and each account's filter.
 *
 * One description for the two things built from it — the pager on screen and
 * [FeedRepository. prefetch] — so a prefetched list is the list the screen would have paged.
 */
private class FeedSpec(
    val feedId: String,
    val skipAccountsWithoutFilter: Boolean = false,
    val inbox: String? = null,
    val filterFor: suspend (accountKey: String, accountId: AccountId) -> EmailFilter?,
)
