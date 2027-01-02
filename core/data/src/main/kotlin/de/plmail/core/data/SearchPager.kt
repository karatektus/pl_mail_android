package de.plmail.core.data

import de.plmail.jmap.client.JmapClient
import de.plmail.jmap.mail.Comparator
import de.plmail.jmap.mail.Email
import de.plmail.jmap.mail.EmailFilter
import de.plmail.jmap.methods.EmailGet
import de.plmail.jmap.methods.EmailQuery
import de.plmail.jmap.methods.SearchSnippet
import de.plmail.jmap.methods.SearchSnippetGet
import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.RequestBuilder
import java.time.Instant

/**
 * One account's search results, fetched a page at a time.
 *
 * [AccountPager] with a third method in the same request: the query, the get that consumes its ids,
 * and the snippets for those same ids. Not a subclass — the shapes differ in what they report and
 * what they record, and the interesting behaviour is the third call, which would be a flag on an
 * already dense class.
 *
 * The snippets go out **back-referenced against the same query**, which is the point of sending
 * them together. Asked separately they could be answered after new mail arrived and describe a
 * different page, and the reader would see a highlight that does not appear in the row it sits on.
 *
 * Deliberately does *not* record the Email state. A search is a filtered view of a mailbox, and its
 * pages say nothing about how far the account's delta sync has got — writing a cursor from here
 * would tell `Email/changes` to resume from a point it has never actually reached, and everything
 * between would be silently skipped.
 */
class SearchPager(
    override val accountKey: String,
    private val accountId: AccountId,
    private val client: JmapClient,
    /** The compiled search. Never null: an account that matches nothing is not paged at all. */
    private val filter: EmailFilter,
    /** Receives the page and the snippets keyed by email id. */
    private val onPage: suspend (List<Email>, Map<String, SearchSnippet>) -> Unit = { _, _ -> },
    /**
     * Best match first rather than newest (#257, pl_mail#1402), for an account whose server sorts
     * by `relevance`.
     *
     * The merge orders rows by [FeedRow.sortDate] and pages each account from a cursor on it, and a
     * rank is no date. So here the date is the rank: [RANK_TOP] less the result's position, and the
     * cursor the merge hands back names the position to go on from. Accounts are then interleaved
     * by rank, each one's best match beside the others' — the server ranks within one account and
     * says nothing that would compare two.
     */
    private val byRelevance: Boolean = false,
) : FeedSource {

    override suspend fun page(
        atOrBefore: Long?,
        alreadyEmitted: Set<String>,
        limit: Int,
    ): FeedPage {
        if (byRelevance) return rankedPage(atOrBefore, alreadyEmitted, limit)

        val request = RequestBuilder()

        val query =
            request.add(
                EmailQuery(
                    accountId = accountId,
                    filter = windowed(atOrBefore),
                    sort = listOf(Comparator.NEWEST_FIRST),
                    // Threads are collapsed here as in the inbox, so a search
                    // returns conversations rather than the same subject eight
                    // times. The snippet then describes the message that
                    // matched, which is often not the one the row shows.
                    collapseThreads = true,
                    limit = limit + alreadyEmitted.size,
                )
            )

        val get = request.add(EmailGet.byReference(accountId, query.reference("/ids")))

        val snippets =
            request.add(SearchSnippetGet.byReference(accountId, query.reference("/ids"), filter))

        val results = client.send(request)
        val ids = results.result(query).ids
        val messages = results.result(get).ordered(ids)

        onPage(messages, results.result(snippets).byEmail())

        val rows =
            messages
                .filter { it.id.value !in alreadyEmitted }
                .mapNotNull { email ->
                    val sortDate = email.receivedAt.toEpochMillis() ?: return@mapNotNull null

                    FeedRow(
                        accountKey = accountKey,
                        id = email.id.value,
                        threadId = email.threadId?.value ?: email.id.value,
                        sortDate = sortDate,
                    )
                }

        return FeedPage(rows = rows, isExhausted = ids.size < limit + alreadyEmitted.size)
    }

    /**
     * A page by position, for [byRelevance]. The cursor is inclusive, as for dates, so the page
     * starts at the row the merge last handed out and leaves it out by id.
     */
    private suspend fun rankedPage(
        atOrBefore: Long?,
        alreadyEmitted: Set<String>,
        limit: Int,
    ): FeedPage {
        val position =
            atOrBefore?.let { (RANK_TOP - it).coerceIn(0, Int.MAX_VALUE.toLong()).toInt() } ?: 0
        val request = RequestBuilder()

        val query =
            request.add(
                EmailQuery(
                    accountId = accountId,
                    filter = filter,
                    sort = listOf(Comparator.MOST_RELEVANT),
                    position = position,
                    collapseThreads = true,
                    limit = limit,
                )
            )

        val get = request.add(EmailGet.byReference(accountId, query.reference("/ids")))

        val snippets =
            request.add(SearchSnippetGet.byReference(accountId, query.reference("/ids"), filter))

        val results = client.send(request)
        val ids = results.result(query).ids
        val messages = results.result(get).ordered(ids)

        onPage(messages, results.result(snippets).byEmail())

        val rank = ids.withIndex().associate { (index, id) -> id.value to position + index }

        val rows =
            messages
                .filter { it.id.value !in alreadyEmitted }
                .mapNotNull { email ->
                    val at = rank[email.id.value] ?: return@mapNotNull null

                    FeedRow(
                        accountKey = accountKey,
                        id = email.id.value,
                        threadId = email.threadId?.value ?: email.id.value,
                        sortDate = RANK_TOP - at,
                    )
                }

        return FeedPage(rows = rows, isExhausted = ids.size < limit)
    }

    /** As in [AccountPager]: `before` is strict at one-second granularity, so open the window. */
    private fun windowed(atOrBefore: Long?): EmailFilter {
        val cursor = atOrBefore ?: return filter

        val before = EmailFilter.Before(utc = Instant.ofEpochMilli(cursor).plusSeconds(1).utc())

        return EmailFilter.And(listOf(filter, before))
    }

    internal companion object {
        /**
         * The [FeedRow.sortDate] of the best match, for [byRelevance]. Far above any date, so a
         * ranked row cannot be mistaken for a dated one; a search list holds one kind only.
         */
        const val RANK_TOP = 4_000_000_000_000_000L

        fun Instant.utc(): String =
            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'")
                .withZone(java.time.ZoneOffset.UTC)
                .format(this)
    }
}
