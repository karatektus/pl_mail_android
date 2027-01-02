package de.plmail.core.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Where the app opens (#282, pl_mail#1403). What matters most is the second half: a place that is
 * no longer in the drawer opens the Inbox, never an empty or broken list.
 */
class StartPlaceTest {

    private fun label(key: String, path: String, role: String? = null, account: String? = null) =
        Label(
            key = key,
            name = path.substringAfterLast('/'),
            path = path,
            role = role,
            color = null,
            unreadThreads = 0,
            totalThreads = 0,
            mayRename = role == null,
            mayDelete = role == null,
            bindings = emptyList(),
            account = account,
        )

    private val allMail = label("all", "All Mail", role = "all")
    private val acme = label("acme", "Clients/Acme")
    private val labels =
        listOf(label("inbox", "Inbox", role = "inbox"), allMail, acme).withStarred()

    @Test
    fun `nothing chosen and the inbox are the default`() {
        assertNull(StartPlace.view(null, labels, listOf("1", "2")))
        assertNull(StartPlace.view("inbox", labels, listOf("1", "2")))
    }

    @Test
    fun `all mail, starred and a label open their rows`() {
        assertEquals(MailView.Labelled(allMail), StartPlace.view("all", labels, emptyList()))
        assertEquals(
            "flagged",
            (StartPlace.view("starred", labels, emptyList()) as MailView.Labelled).label.role,
        )
        assertEquals(
            MailView.Labelled(acme),
            StartPlace.view("label:Clients/Acme", labels, emptyList()),
        )
    }

    @Test
    fun `a second unified inbox opens its primary`() {
        assertEquals(
            MailView.Category(MailCategory.PRIMARY, "2"),
            StartPlace.view("inbox:2", labels, listOf("1", "2")),
        )
    }

    @Test
    fun `a place that has gone opens the inbox rather than nothing`() {
        assertNull(StartPlace.view("inbox:9", labels, listOf("1", "2")))
        assertNull(StartPlace.view("label:Renamed", labels, emptyList()))
        assertNull(StartPlace.view("all", labels - allMail, emptyList()))
        assertNull(StartPlace.view("somewhere", labels, emptyList()))
    }

    @Test
    fun `a label under an account is not the merged row it names`() {
        val apart = label("acme-a1", "Clients/Acme", account = "a1")

        assertNull(StartPlace.view("label:Clients/Acme", listOf(apart), emptyList()))
    }

    @Test
    fun `the first inbox is stored as the inbox, as the web stores it`() {
        assertEquals("inbox", StartPlace.ofInbox("1", listOf("1", "2")))
        assertEquals("inbox:2", StartPlace.ofInbox("2", listOf("1", "2")))
    }
}
