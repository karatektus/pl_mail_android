package de.plmail.feature.search

import de.plmail.jmap.mail.MailboxRole
import de.plmail.jmap.search.SearchQuery
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QueryEditsTest {

    private fun toggle(raw: String, filter: QuickFilter) =
        QueryEdits.toggle(raw, filter, SearchQuery.parse(raw))

    @Test
    fun `a chip appends its operator after what was typed`() {
        assertEquals("invoice is:unread ", toggle("invoice", QuickFilter.UNREAD))
        assertEquals("has:attachment ", toggle("", QuickFilter.ATTACHMENT))
    }

    @Test
    fun `a second tap takes the operator out again`() {
        assertEquals("invoice", toggle("invoice is:unread ", QuickFilter.UNREAD))
    }

    @Test
    fun `a typed operator turns its chip on, and the chip takes it out`() {
        val typed = "IS:UNREAD invoice"
        assertTrue(QuickFilter.UNREAD.isActive(SearchQuery.parse(typed)))
        assertEquals("invoice", toggle(typed, QuickFilter.UNREAD))
    }

    @Test
    fun `unread and starred share is but not each other`() {
        assertEquals("is:starred", toggle("is:unread is:starred", QuickFilter.UNREAD))
    }

    @Test
    fun `from is written open, for the name to be typed into`() {
        assertEquals("invoice from:", toggle("invoice ", QuickFilter.FROM))
    }

    @Test
    fun `the chips that ask leave the query alone until something is chosen`() {
        assertEquals("invoice", toggle("invoice", QuickFilter.DATE))
        assertEquals("invoice", toggle("invoice", QuickFilter.FOLDER))
    }

    @Test
    fun `a date range replaces any bound already there`() {
        val today = LocalDate.of(2026, 12, 9)

        assertEquals(
            "invoice after:2026-12-02 ",
            QueryEdits.chooseDate("invoice before:2026-01-01", DateRange.WEEK, today),
        )
        assertEquals("after:2026-01-01 ", QueryEdits.chooseDate("", DateRange.YEAR, today))
    }

    @Test
    fun `the written date is one the parser reads`() {
        val written = QueryEdits.chooseDate("", DateRange.MONTH, LocalDate.of(2026, 12, 9))
        assertTrue(SearchQuery.parse(written).hasDateBound)
    }

    @Test
    fun `a folder replaces any in already there, by the word in reads`() {
        val written = QueryEdits.chooseFolder("in:inbox invoice", MailboxRole.SENT)

        assertEquals("invoice in:sent ", written)
        assertEquals(MailboxRole.SENT, SearchQuery.parse(written).mailbox)
    }

    @Test
    fun `every offered folder is one in understands`() {
        FOLDER_CHOICES.forEach { role ->
            assertEquals(role, SearchQuery.parse("in:${role.wire}").mailbox, role.wire)
        }
    }

    @Test
    fun `the word being typed drops its operator, and a finished word is nothing`() {
        assertEquals("ann", QueryEdits.wordBeingTyped("invoice from:ann"))
        assertEquals("ann", QueryEdits.wordBeingTyped("to:\"ann"))
        assertEquals("hetz", QueryEdits.wordBeingTyped("hetz"))
        assertEquals("", QueryEdits.wordBeingTyped("hetz "))
        assertEquals("", QueryEdits.wordBeingTyped("is:unr"))
        assertEquals("", QueryEdits.wordBeingTyped(""))
    }

    @Test
    fun `a chosen person replaces the word being typed`() {
        assertEquals(
            "invoice from:ann@example.org ",
            QueryEdits.choosePerson("invoice ann", "ann@example.org"),
        )
        assertEquals("from:ann@example.org ", QueryEdits.choosePerson("from:an", "ann@example.org"))
    }

    @Test
    fun `a person chosen for to stays to`() {
        assertEquals("to:ann@example.org ", QueryEdits.choosePerson("to:an", "ann@example.org"))
    }

    @Test
    fun `nothing about a typed query turns a chip on that it did not ask for`() {
        val query = SearchQuery.parse("invoice from:ann")

        assertTrue(QuickFilter.FROM.isActive(query))
        assertFalse(QuickFilter.UNREAD.isActive(query))
        assertFalse(QuickFilter.DATE.isActive(query))
    }

    @Test
    fun `the read chip takes out is read and leaves unread and starred`() {
        assertEquals("is:starred", QueryEdits.removeOperator("is:read is:starred", "is"))
        assertEquals("invoice", QueryEdits.removeOperator("to:ben invoice To:\"Ben B\"", "to"))
    }
}
