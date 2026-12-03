package de.plmail.core.data

import de.plmail.core.database.PlMailDatabase
import de.plmail.jmap.mail.EmailFilter
import de.plmail.jmap.mail.Mailbox
import de.plmail.jmap.protocol.MailboxId
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * #115: the inbox showed every message, and a deleted one stayed in it.
 *
 * An account whose Inbox binding was not cached paged its inbox lists with no mailbox condition —
 * its whole mailbox, Trash included — and those rows stayed after the binding arrived. An inbox
 * list now leaves such an account out, and the rows it paged without the condition are dropped the
 * moment the binding is known.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class InboxOnlyInboxTest {

    private lateinit var database: PlMailDatabase

    @Before
    fun open() {
        database = inMemoryDatabase()
    }

    @After
    fun close() {
        database.close()
    }

    @Test
    fun `an account without an Inbox binding is left out, not paged whole`() = runTest {
        database.seedAccount()

        MailCategory.entries.forEach {
            assertNull(
                database.categoryFilter(testAccountKey, it),
                "$it would be the whole mailbox",
            )
        }
    }

    @Test
    fun `with the binding, Primary is the inbox and no more`() = runTest {
        database.seedAccount()
        database.seedInbox()

        // Nothing classified on this server: Primary is the whole inbox.
        assertEquals(
            EmailFilter.InMailbox(MailboxId(INBOX_MAILBOX_ID)),
            database.categoryFilter(testAccountKey, MailCategory.PRIMARY),
        )
    }

    @Test
    fun `the binding arriving drops what was paged without it`() = runTest {
        database.seedAccount()
        database.seedThread("t1")
        database.seedCursor(MailCategory.PRIMARY.feedId)
        database.seedEntry(MailCategory.PRIMARY.feedId, "t1")
        database.seedCursor("label.archive")
        database.seedEntry("label.archive", "t1")

        MailRepository(database).replaceMailboxes(testAccountKey, listOf(inbox()))

        assertEquals(emptyList(), database.entryIds(MailCategory.PRIMARY.feedId))
        assertEquals(1, database.entryIds("label.archive").size, "a label's list was right")
    }

    @Test
    fun `a refresh that finds the binding again changes nothing`() = runTest {
        database.seedAccount()
        database.seedInbox()
        database.seedThread("t1")
        database.seedCursor(MailCategory.PRIMARY.feedId)
        database.seedEntry(MailCategory.PRIMARY.feedId, "t1")

        MailRepository(database).replaceMailboxes(testAccountKey, listOf(inbox()))

        assertEquals(1, database.entryIds(MailCategory.PRIMARY.feedId).size)
    }

    private fun inbox() = Mailbox(id = MailboxId(INBOX_MAILBOX_ID), name = "Inbox", role = "inbox")
}
