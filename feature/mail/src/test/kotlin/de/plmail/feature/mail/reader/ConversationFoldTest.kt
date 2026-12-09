package de.plmail.feature.mail.reader

import de.plmail.core.database.EmailEntity
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * #138: which messages of a long conversation fold away. The same cases as the web's
 * `ConversationFoldTest` (pl_mail#896); a rule changed here changes there.
 */
class ConversationFoldTest {

    /** The conversation drawn as text: `m` for a shown message, `[n]` for a fold of n. */
    private fun shape(count: Int, kept: Set<Int> = emptySet()): String =
        foldRuns((0 until count).toList()) { it in kept }
            .joinToString(" ") {
                when (it) {
                    is FoldSegment.Shown -> "m"
                    is FoldSegment.Folded -> "[${it.items.size}]"
                }
            }

    @Test
    fun `a short conversation never folds`() {
        assertEquals("m m m m", shape(4))
    }

    @Test
    fun `the middle of a long one folds`() {
        assertEquals("m [8] m m", shape(11))
    }

    @Test
    fun `five is the shortest that folds`() {
        assertEquals("m [2] m m", shape(5))
    }

    @Test
    fun `a kept message in the middle stays out of the fold`() {
        assertEquals("m [3] m [3] m m", shape(10, kept = setOf(4)))
    }

    @Test
    fun `a lone hidden message is not folded`() {
        assertEquals("m m m [4] m m", shape(9, kept = setOf(2)))
    }

    private fun message(
        i: Int,
        seen: Boolean = true,
        draft: Boolean = false,
        kept: Boolean = !seen,
    ) =
        ReaderMessage(
            email =
                EmailEntity(
                    uid = "u$i",
                    accountKey = "a",
                    emailId = "e$i",
                    threadId = "t",
                    fromAddress = "p${i % 2}@example.org",
                    fromName = if (i % 2 == 0) "Ada Novak" else "Ben Okafor",
                    isSeen = seen,
                    isDraft = draft,
                ),
            html = null,
            text = null,
            isExpanded = false,
            keptInView = kept,
        )

    /** Reading a message must not fold it away: what counts is how it was when opened. */
    @Test
    fun `a message read while open stays out of the fold`() {
        val messages = (0 until 7).map { message(it, kept = it == 3) }

        assertEquals("m [2] m m m m", messages.folded(emptySet()).shape())
    }

    @Test
    fun `a draft stays out of the fold`() {
        val messages = (0 until 7).map { message(it, draft = it == 3) }

        assertEquals("m [2] m m m m", messages.folded(emptySet()).shape())
    }

    @Test
    fun `an opened fold shows its messages`() {
        val messages = (0 until 6).map { message(it) }
        val fold =
            messages
                .folded(emptySet())
                .filterIsInstance<FoldSegment.Folded<ReaderMessage>>()
                .single()

        assertEquals(6, messages.folded(setOf(fold.foldKey)).size)
    }

    @Test
    fun `senders are counted in the order they first wrote`() {
        val senders = (1..5).map { message(it) }.foldSenders()

        assertEquals(
            listOf("Ben Okafor" to 3, "Ada Novak" to 2),
            senders.map { it.name to it.count },
        )
    }

    // #192: newest first turns only the drawing round.

    /** The conversation drawn as uids, a fold as its uids in brackets. */
    private fun List<FoldSegment<ReaderMessage>>.uids(newestFirst: Boolean) =
        drawn(newestFirst).joinToString(" ") {
            when (it) {
                is FoldSegment.Shown -> it.item.email.uid
                is FoldSegment.Folded ->
                    it.drawn(newestFirst).joinToString(",", "[", "]") { m -> m.email.uid }
            }
        }

    @Test
    fun `newest first folds the same middle and lists it newest first`() {
        val messages = (0 until 7).map { message(it, kept = it == 3) }
        val folded = messages.folded(emptySet())

        assertEquals("u0 [u1,u2] u3 u4 u5 u6", folded.uids(newestFirst = false))
        assertEquals("u6 u5 u4 u3 [u2,u1] u0", folded.uids(newestFirst = true))
    }

    /** The fold's key is its oldest message either way, or opening it would open nothing. */
    @Test
    fun `newest first opens the same fold`() {
        val messages = (0 until 6).map { message(it) }
        val fold =
            messages
                .folded(emptySet())
                .drawn(newestFirst = true)
                .filterIsInstance<FoldSegment.Folded<ReaderMessage>>()
                .single()

        assertEquals("reader:fold:u1", fold.foldKey)
        assertEquals(6, messages.folded(setOf(fold.foldKey)).drawn(newestFirst = true).size)
    }

    @Test
    fun `oldest first draws the conversation as it is`() {
        val messages = (0 until 3).map { message(it) }

        assertEquals("u0 u1 u2", messages.folded(emptySet()).uids(newestFirst = false))
        assertEquals("u2 u1 u0", messages.folded(emptySet()).uids(newestFirst = true))
    }

    private fun List<FoldSegment<ReaderMessage>>.shape() =
        joinToString(" ") {
            when (it) {
                is FoldSegment.Shown -> "m"
                is FoldSegment.Folded -> "[${it.items.size}]"
            }
        }
}
