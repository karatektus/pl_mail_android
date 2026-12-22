package de.plmail.core.data

import androidx.paging.ExperimentalPagingApi
import androidx.paging.LoadType
import androidx.paging.PagingState
import androidx.paging.RemoteMediator
import androidx.room.withTransaction
import de.plmail.core.database.FeedCursorEntity
import de.plmail.core.database.FeedEntryEntity
import de.plmail.core.database.PlMailDatabase
import de.plmail.core.database.StoreKey
import de.plmail.core.database.ThreadEntity
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Fills the materialised feed table from the network, one page at a time.
 *
 * Paging reads the table; this is the only thing that writes it. The split is what makes a cold
 * launch instant — the list draws from rows already on disk while this catches up behind it — and
 * it is why the table exists at all rather than the list sorting every cached thread.
 *
 * The merge itself lives in [UnifiedFeed]. This is the adapter that gives it somewhere to write and
 * remembers where it got to.
 */
@OptIn(ExperimentalPagingApi::class)
class FeedMediator(
    private val feedId: String,
    private val database: PlMailDatabase,
    private val sources: List<FeedSource>,
    /** Reported so the list can name an account that is unreachable rather than showing nothing. */
    private val onFailures: (List<SourceFailure>) -> Unit = {},
    /**
     * How many rows the feed table holds now, published after every write.
     *
     * The list cannot get this from Paging. Paging's item count is a view of the same table one
     * Room invalidation behind it, and the invalidation is delivered on the database's own query
     * executor — which, on the first visit to a list, is busy writing the messages those rows point
     * at. So there is a window where this mediator has committed rows, Paging still reports none,
     * and both load states say nothing is loading: the exact shape of "this label is empty" while
     * it is not. Publishing the committed count here closes it, because this runs after the
     * transaction commits and before [load] returns, which is strictly before the load state the
     * list watches can flip.
     */
    private val onRowsHeld: (Int) -> Unit = {},
    /**
     * Whether rows already in the table are an answer to *this* feed's question.
     *
     * True for a mailbox, where yesterday's inbox is still the inbox. False for a search, where the
     * table holds the previous query's results: showing those is not a stale answer but an answer
     * to a question nobody asked, and it would arrive instantly and look authoritative.
     */
    private val cachedRowsAnswerThis: Boolean = true,
    /**
     * Told after every write has committed, so the list re-reads the table (#41).
     *
     * Room is meant to do this by itself, and nearly always does: the list's PagingSource observes
     * the tables it reads. But a source that runs its query just before this commit, and registers
     * its observer just after it, never hears about the commit, and keeps the empty page it read.
     * On a first launch after pairing the list then stayed on "Fetching your mail…" with every row
     * on disk, until the app was restarted. Reproduced on a busy emulator in one pairing out of
     * three or four. The pager passes an [androidx.paging.InvalidatingPagingSourceFactory]'s
     * `invalidate` here; it costs one local query per page, which Room would have run anyway.
     */
    private val onWritten: () -> Unit = {},
) : RemoteMediator<Int, ThreadEntity>() {

    private val feed = UnifiedFeed(sources)
    private var restored = false

    /** Holds [load] and [repage] apart: both move the merge and write the same rows. */
    private val writing = Mutex()

    /**
     * Cached rows are shown immediately and refreshed behind them — unless there are none.
     *
     * Skipping the initial refresh is what makes a cold launch instant: the server is frequently a
     * NAS that is asleep or a Tailscale node unreachable from this network, and blocking the first
     * frame on it turns "your mail, instantly" into a spinner. What is on disk is already correct
     * as of the last sync.
     *
     * But an empty table is not a synced empty inbox, it is a client that has never synced.
     * Skipping there leaves a freshly paired account showing nothing at all until the user scrolls
     * far enough to trigger an append — which, on an empty list, they cannot do.
     *
     * And neither is a *full* table necessarily still describable: an account with no delta cursor
     * has to be paged again rather than shown as it was. See [needsRepage].
     */
    override suspend fun initialize(): InitializeAction =
        if (!cachedRowsAnswerThis || database.feed().count(feedId) == 0 || needsRepage())
            InitializeAction.LAUNCH_INITIAL_REFRESH
        else InitializeAction.SKIP_INITIAL_REFRESH

    /**
     * Whether any account behind this feed has lost its delta cursor.
     *
     * "No cursor" is exactly "this device can no longer describe this account incrementally", which
     * is exactly "re-page" — and the account row is already where that fact lives. [DeltaSync]
     * clears the column when the server answers `cannotCalculateChanges` and when the change log is
     * too long to be worth walking, so reading it here is what finally makes
     * `SyncResult.NeedsRepage` durable: until this, the sync worked out that the list was
     * unreconstructible and then threw that conclusion away, and the list went on drawing whatever
     * it happened to hold.
     *
     * **And whether this list was paged since** (#236). The account's cursor comes back with the
     * first page of *any* list, so it cannot speak for the others: losing it clears the account's
     * cursor in every list, and a list without one is paged again whichever list was opened first.
     */
    private suspend fun needsRepage(): Boolean = sources.any {
        database.accounts().byUid(it.accountKey)?.emailState == null ||
            database.feed().cursor(feedId, it.accountKey) == null
    }

    override suspend fun load(
        loadType: LoadType,
        state: PagingState<Int, ThreadEntity>,
    ): MediatorResult = writing.withLock { loadLocked(loadType, state) }

    private suspend fun loadLocked(
        loadType: LoadType,
        state: PagingState<Int, ThreadEntity>,
    ): MediatorResult {
        return try {
            when (loadType) {
                // The list is newest-first and only grows downward, because
                // nothing above the top has to be *paged* for: [FeedProjection]
                // writes each synced conversation straight into the feeds it
                // belongs to, so mail newer than the first row is already a row
                // in this table by the time Paging would think to ask upward.
                LoadType.PREPEND -> return MediatorResult.Success(endOfPaginationReached = true)

                LoadType.REFRESH -> restart()
                LoadType.APPEND -> ensureRestored()
            }

            val batch = feed.next(state.config.pageSize)
            if (batch.failures.isNotEmpty()) onFailures(batch.failures)

            // The pinned conversations, however far back, on a refresh: they are drawn first,
            // so they belong on page one before paging has reached their dates (#105). A source
            // that cannot say has none, and the list is no worse than before pins.
            val pinned =
                if (loadType == LoadType.REFRESH) sources.flatMap { source -> pinnedOf(source) }
                else emptyList()

            val held = database.withTransaction {
                // Only when the pull actually answered, and only on a refresh.
                //
                // The cursors moved in here rather than into `restart()` so that
                // a refresh which could not reach the server no longer destroys
                // how deep the user had paged before finding that out. That is
                // half the fix: `feed.next` does *not* throw when a source
                // fails, it records the failure and returns the rows it could
                // get -- so an unreachable server still arrived here with an
                // empty batch and wiped the list off the disk. Which nothing had
                // ever done, because nothing called REFRESH after the first
                // load; pull-to-refresh is what makes a user able to empty their
                // own inbox by tugging on it in a tunnel.
                //
                // Keeping the rows on any failure rather than clearing per
                // account: a partial refresh leaves a conversation archived
                // elsewhere on screen until a clean one, which is a stale list.
                // The alternative is a blank one, and only one of those two can
                // be mistaken for lost mail.
                if (loadType == LoadType.REFRESH && batch.failures.isEmpty()) {
                    database.feed().clearFeed(feedId)
                    database.feed().clearCursors(feedId)
                }

                database.feed().upsertEntries((batch.rows + pinned).map { it.toEntry(feedId) })
                // Not an account that did not answer and had never been paged since its cursor was
                // lost: writing one would call its old rows current (#236).
                val unanswered = batch.failures.mapTo(mutableSetOf()) { it.accountKey }
                feed.cursors
                    .filter {
                        it.accountKey !in unanswered ||
                            database.feed().cursor(feedId, it.accountKey) != null
                    }
                    .forEach { database.feed().upsertCursor(it.toEntity(feedId)) }

                // Counted rather than derived from `batch.rows.size`: an
                // append adds to what is already there, and an upsert of a
                // row the table already holds adds nothing at all.
                database.feed().count(feedId)
            }

            onRowsHeld(held)
            onWritten()

            // Exhaustion comes from the merge, not from the row count: a batch
            // can be short because one account failed while others still have
            // pages left, and calling that the end would stop the list from
            // ever loading them.
            MediatorResult.Success(endOfPaginationReached = batch.isExhausted)
        } catch (failed: Exception) {
            // Only a failure no source could absorb reaches here -- UnifiedFeed
            // already turns a single unreachable account into a recorded
            // failure rather than a throw.
            MediatorResult.Error(failed)
        }
    }

    private suspend fun pinnedOf(source: FeedSource): List<FeedRow> =
        try {
            source.pinned()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (unreachable: Exception) {
            emptyList()
        }

    /**
     * Pages one account again from the top, leaving every other account's rows where they are.
     *
     * What a sync asks for when it can no longer describe one account incrementally. Refreshing the
     * whole list for it cleared every account's rows and fetched them all again, so one account's
     * server losing its change log reloaded the unified inbox for all six.
     *
     * Paged as deep as the list already is — down to the other accounts' oldest row, or as many
     * rows as this account held when it is alone — so scrolling finds no gap where its mail was. An
     * account that cannot be reached keeps the rows it had.
     */
    suspend fun repage(accountKey: String) {
        val source = sources.firstOrNull { it.accountKey == accountKey } ?: return

        writing.withLock {
            val depth = database.feed().oldestExcept(feedId, accountKey)
            val held = database.feed().countFor(feedId, accountKey)

            val rows = mutableListOf<FeedRow>()
            var cursor = FeedCursor(accountKey = accountKey, atOrBefore = null)

            try {
                while (!cursor.isExhausted) {
                    val page = source.page(cursor.atOrBefore, cursor.emittedAtCursor, PAGE_SIZE)
                    val wanted = page.rows.takeWhile { depth == null || it.sortDate >= depth }

                    wanted.forEach { row ->
                        rows += row
                        cursor =
                            if (row.sortDate == cursor.atOrBefore)
                                cursor.copy(emittedAtCursor = cursor.emittedAtCursor + row.id)
                            else
                                cursor.copy(
                                    atOrBefore = row.sortDate,
                                    emittedAtCursor = setOf(row.id),
                                )
                    }

                    // And never more rows than it held before, whatever the
                    // others reach: an account with years of newer mail than
                    // theirs would otherwise be paged through all of it here.
                    // What is left the next append brings, as it always did.
                    val reachedDepth =
                        depth != null && wanted.size < page.rows.size ||
                            rows.size >= maxOf(held, PAGE_SIZE)
                    // The end of this account only when every row it sent was
                    // kept: rows left below the depth are still to come.
                    if (page.rows.isEmpty() || page.isExhausted && wanted.size == page.rows.size)
                        cursor = cursor.copy(isExhausted = true)
                    if (reachedDepth) break
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (unreachable: Exception) {
                onFailures(listOf(SourceFailure(accountKey, unreachable)))
                return
            }

            // Asked before the transaction, never inside it: a request must not hold the database.
            val pinned = pinnedOf(source)

            database.withTransaction {
                database.feed().clearAccountFromFeed(feedId, accountKey)
                database.feed().upsertEntries((rows + pinned).map { it.toEntry(feedId) })
                database.feed().upsertCursor(cursor.toEntity(feedId))
            }

            // The merge resumes this account from where the rows now end, and
            // the others from wherever they were.
            feed.restore(listOf(cursor))

            onRowsHeld(database.feed().count(feedId))
            onWritten()
        }
    }

    /**
     * Sends the merge back to the top, in memory only.
     *
     * The stored cursors are cleared inside [load]'s transaction rather than here — see the comment
     * there. This half has to happen first regardless, because it is what the pull about to be made
     * reads from.
     */
    private fun restart() {
        feed.restore(sources.map { FeedCursor(accountKey = it.accountKey, atOrBefore = null) })
        restored = true
    }

    /**
     * Loads the persisted cursors once, on the first append after a cold start.
     *
     * Without this, an append following a process death would page from the top and rewrite rows
     * the user has already scrolled past — the list would appear to jump back to the newest mail as
     * soon as they reached the bottom.
     */
    private suspend fun ensureRestored() {
        if (restored) return

        feed.restore(
            sources.mapNotNull { source ->
                database.feed().cursor(feedId, source.accountKey)?.toCursor()
            }
        )

        restored = true
    }
}

private const val PAGE_SIZE = UnifiedFeed.DEFAULT_PAGE_SIZE

private fun FeedRow.toEntry(feedId: String): FeedEntryEntity =
    FeedEntryEntity(
        // Keyed on the feed and the thread, so the same conversation appearing
        // in two lists is two rows and re-paging one list replaces its own row
        // rather than duplicating it.
        uid =
            if (isEmail) emailEntryUid(feedId, accountKey, threadId, id)
            else "$feedId#${StoreKey.objectKey(accountKey, threadId)}",
        feedId = feedId,
        sortDate = sortDate,
        accountKey = accountKey,
        threadId = threadId,
        emailId = id,
    )

private fun FeedCursor.toEntity(feedId: String): FeedCursorEntity =
    FeedCursorEntity(
        uid = "$feedId#$accountKey",
        feedId = feedId,
        accountKey = accountKey,
        lastSortDate = atOrBefore,
        boundaryIds = emittedAtCursor.joinToString(","),
        isExhausted = isExhausted,
    )

private fun FeedCursorEntity.toCursor(): FeedCursor =
    FeedCursor(
        accountKey = accountKey,
        atOrBefore = lastSortDate,
        emittedAtCursor = boundaryIds.split(",").filter { it.isNotBlank() }.toSet(),
        isExhausted = isExhausted,
    )
