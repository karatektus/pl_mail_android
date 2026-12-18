package de.plmail.core.data

import de.plmail.jmap.client.JmapClient
import de.plmail.jmap.mail.Comparator
import de.plmail.jmap.mail.Email
import de.plmail.jmap.mail.EmailFilter
import de.plmail.jmap.mail.Keyword
import de.plmail.jmap.mail.MailThread
import de.plmail.jmap.methods.EmailGet
import de.plmail.jmap.methods.EmailQuery
import de.plmail.jmap.methods.ThreadGet
import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.RequestBuilder
import de.plmail.jmap.protocol.ResultReference
import java.time.Instant

/**
 * One account's rows, fetched a page at a time.
 *
 * The query and the get that consumes it go out as **one request**, back-referenced. The server may
 * be a Raspberry Pi on a domestic uplink and the session allows four concurrent requests, so round
 * trips are the scarce resource — and the alternative, waiting for ids and asking again, doubles
 * every page's latency for no benefit.
 *
 * Rows are emitted through [onPage] before they are returned, so the cache is written in the same
 * step that produced them. A feed that returned rows the database had never seen would draw a list
 * whose contents vanish on the next cold launch.
 */
class AccountPager(
    override val accountKey: String,
    private val accountId: AccountId,
    private val client: JmapClient,
    /** The list being paged — an inbox, a label, a search. Null pages everything. */
    private val filter: EmailFilter? = null,
    /**
     * Receives the page, the conversations it belongs to, *and* the states it was read at — and
     * last, the mailboxes of every message in those conversations, see [memberMailboxes].
     *
     * The states are what `Email/changes` and `Thread/changes` resume from, and a page is the only
     * place they can be learned: `Email/get` and `Thread/get` report the state their answer
     * reflects. Without recording them here there is no cursor, delta sync has nothing to resume
     * from, and every push arrives and does nothing.
     */
    private val onPage: suspend (List<Email>, List<MailThread>, PageStates, List<Email>) -> Unit =
        { _, _, _, _ ->
        },
) : FeedSource {

    override suspend fun page(
        atOrBefore: Long?,
        alreadyEmitted: Set<String>,
        limit: Int,
    ): FeedPage = fetch(windowed(atOrBefore), alreadyEmitted, limit)

    override suspend fun pinned(): List<FeedRow> {
        if (client.session().pins == null) return emptyList()

        val pinned = EmailFilter.HasKeyword(Keyword.PINNED)

        return fetch(
                filter = if (filter == null) pinned else EmailFilter.And(listOf(filter, pinned)),
                alreadyEmitted = emptySet(),
                limit = PINNED_LIMIT,
            )
            .rows
    }

    private suspend fun fetch(
        filter: EmailFilter?,
        alreadyEmitted: Set<String>,
        limit: Int,
    ): FeedPage {
        val request = RequestBuilder()

        // The user's list view (#106): one row per conversation unless they
        // turned that off, and then one per email, each dated by itself.
        val conversations = client.session().conversationView

        val query =
            request.add(
                EmailQuery(
                    accountId = accountId,
                    filter = filter,
                    sort = listOf(Comparator.NEWEST_FIRST),
                    // One row per conversation: this is a thread list, and
                    // without it a chatty thread fills the whole page with
                    // itself.
                    collapseThreads = conversations,
                    // Over-fetch by exactly what has to be discarded. Every id
                    // already emitted at the boundary second will come back
                    // again, so asking for `limit` would return a short page
                    // and read as the end of the list.
                    limit = limit + alreadyEmitted.size,
                )
            )

        val get = request.add(EmailGet.byReference(accountId, query.reference("/ids")))

        // The conversations those messages belong to, back-referenced off the
        // get's own answer, in the same request. It is not free -- it is a third
        // call the server has to answer -- and it is not optional either: snooze
        // is a property of the *conversation*, so it exists nowhere in
        // `Email/get`, and a row rebuilt from messages alone silently overwrites
        // it with nothing. That is what wiped the local snooze time on every
        // page load, which in turn made undoing a snooze restore "not snoozed"
        // however carefully the undo itself was written.
        val threads =
            request.add(ThreadGet.forEmailsOf(accountId, get.reference("/list/*/threadId")))
        val members = request.add(memberMailboxes(accountId, threads.reference("/list/*/emailIds")))

        val results = client.send(request)
        val ids = results.result(query).ids

        // ordered(), never `list`: Email/get reads rows in repository order and
        // computes notFound by difference, so a query answered newest-first
        // comes back oldest-first. A list rendered from `list` is sorted by
        // database id, which looks almost right on a small mailbox.
        val getResult = results.result(get)
        val messages = getResult.ordered(ids)

        // `list` rather than `ordered`: nothing here depends on the order --
        // these are looked up by id when the rows are summarised -- and the ids
        // to order by are the *thread* ids, which this call never asked for
        // directly.
        val threadResult = results.result(threads)
        onPage(
            messages,
            threadResult.list,
            PageStates(getResult.state, threadResult.state),
            // Optional: without it the count falls back to the cache, which is
            // a wrong number on a row rather than a list that will not load.
            results.resultOrNull(members)?.list.orEmpty(),
        )

        val rows =
            messages
                .filter { it.id.value !in alreadyEmitted }
                .mapNotNull { email ->
                    // A message whose date will not parse cannot be placed in a
                    // date-ordered list at all. Dropping it here keeps it out
                    // of the feed while leaving it in the cache, where the
                    // reader can still open it.
                    val sortDate = email.receivedAt.toEpochMillis() ?: return@mapNotNull null

                    FeedRow(
                        accountKey = accountKey,
                        id = email.id.value,
                        threadId = email.threadId?.value ?: email.id.value,
                        sortDate = sortDate,
                        isEmail = !conversations,
                    )
                }

        // Exhaustion is judged on what the *server* returned, not on what
        // survived filtering: a page made entirely of already-emitted boundary
        // rows is not the end of the mailbox.
        return FeedPage(rows = rows, isExhausted = ids.size < limit + alreadyEmitted.size)
    }

    /**
     * Narrows [filter] to messages at or before the cursor.
     *
     * `before` is a strict `<` at one-second granularity, so the window is opened to the *next*
     * second and the ids already emitted are subtracted by the caller. Asking for `before: cursor`
     * would drop every message sharing that second — which is a batch delivery, not an edge case.
     */
    private fun windowed(atOrBefore: Long?): EmailFilter? {
        val cursor = atOrBefore ?: return filter

        val before = EmailFilter.Before(utc = Instant.ofEpochMilli(cursor).plusSeconds(1).utc())

        return if (filter == null) before else EmailFilter.And(listOf(filter, before))
    }

    private companion object {
        /** More pins than anybody keeps; the server's own reminder starts far below it. */
        const val PINNED_LIMIT = 100

        /**
         * `2026-07-31T16:55:43Z`, which is what the server parses.
         *
         * `Instant.toString()` omits the seconds when they are zero — `2026-07-31T16:55Z` — and
         * that is not a UTCDate. It is accepted by some parsers and rejected by others, so the
         * seconds are forced rather than left to chance.
         */
        fun Instant.utc(): String =
            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'")
                .withZone(java.time.ZoneOffset.UTC)
                .format(this)
    }
}

/**
 * The `Email/get` and `Thread/get` states a page was read at: the cursors delta sync starts from.
 */
data class PageStates(val email: String, val thread: String)

/**
 * The mailboxes, dates and keywords of every message in a set of conversations, cached or not,
 * back-referenced off the `Thread/get` that names them.
 *
 * A list page caches one message per conversation, so the cache cannot say how many of the rest are
 * in Trash, or when the newest one kept arrived — and a row's count and date depend on both
 * (`ThreadEntity.binnedCount`). Nor whether one of them is a draft, which the row says
 * (`ThreadEntity.hasDraft`, #248). Four properties per message, in a request going out anyway.
 */
internal fun memberMailboxes(accountId: AccountId, threadEmailIds: ResultReference): EmailGet =
    EmailGet(
        accountId,
        idsReference = threadEmailIds,
        properties = listOf("id", "mailboxIds", "receivedAt", "keywords"),
    )
