package de.plmail.core.data

import de.plmail.core.database.MailboxEntity
import de.plmail.core.database.PlMailDatabase
import de.plmail.core.database.StoreKey
import de.plmail.core.database.ThreadEntity
import de.plmail.jmap.mail.Email
import de.plmail.jmap.mail.MailThread
import de.plmail.jmap.protocol.EmailId
import de.plmail.jmap.protocol.ThreadId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * How many messages a conversation's row says it holds, in Trash and everywhere else.
 *
 * The bug this pins: six drafts deleted from a two-message conversation, and its row read "8" in
 * the inbox and in Trash alike — the deleted ones counted where they are not, the kept ones
 * likewise.
 */
@RunWith(RobolectricTestRunner::class)
// sdk = 36 for the reason FeedProjectionTest gives.
@Config(sdk = [36])
class ThreadCountTest {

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
    fun `deleted messages count in Trash and nowhere else, cached or not`() = runTest {
        seedMailboxes()
        val thread = MailThread(ThreadId("t1"), (1..8).map { EmailId("m$it") })
        val members = (1..8).map { n -> email("m$n", if (n <= 2) "inbox" else "trash") }

        // The list caches only the newest message; the other seven arrive as mailboxes alone.
        MailRepository(database)
            .storeEmails(
                testAccountKey,
                listOf(email("m1", "inbox")),
                listOf(thread),
                fetchedAt = 0,
                members = members,
            )

        val row = database.threads().byUid(StoreKey.objectKey(testAccountKey, "t1"))!!
        assertEquals(2, row.messagesShown(inBin = false))
        assertEquals(6, row.messagesShown(inBin = true))
    }

    /**
     * Its date, likewise. A draft deleted this morning dated a conversation last answered on Sunday
     * as this morning's in the inbox — and only sometimes, depending on which sync wrote its row.
     */
    @Test
    fun `deleted messages date the conversation in Trash and nowhere else`() = runTest {
        seedMailboxes()
        val thread = MailThread(ThreadId("t1"), (1..3).map { EmailId("m$it") })
        val members =
            listOf(
                email("m1", "inbox", at = "2026-10-25T15:17:00Z"),
                email("m2", "trash", at = "2026-10-25T21:48:00Z"),
                email("m3", "trash", at = "2026-10-26T06:28:00Z"),
            )

        MailRepository(database)
            .storeEmails(
                testAccountKey,
                listOf(members.first()),
                listOf(thread),
                fetchedAt = 0,
                members = members,
            )

        val row = database.threads().byUid(StoreKey.objectKey(testAccountKey, "t1"))!!
        assertEquals(millis("2026-10-25T15:17:00Z"), row.receivedShown(inBin = false))
        assertEquals(millis("2026-10-26T06:28:00Z"), row.receivedShown(inBin = true))
    }

    @Test
    fun `a conversation entirely in Trash keeps a date everywhere`() = runTest {
        seedMailboxes()
        val only = email("m1", "trash", at = "2026-10-26T06:28:00Z")

        MailRepository(database)
            .storeEmails(
                testAccountKey,
                listOf(only),
                listOf(MailThread(ThreadId("t1"), listOf(EmailId("m1")))),
                fetchedAt = 0,
                members = listOf(only),
            )

        val row = database.threads().byUid(StoreKey.objectKey(testAccountKey, "t1"))!!
        assertEquals(millis("2026-10-26T06:28:00Z"), row.receivedShown(inBin = false))
    }

    @Test
    fun `a message put back in the inbox with the bin still on counts as kept`() = runTest {
        seedMailboxes()
        val thread = MailThread(ThreadId("t1"), listOf(EmailId("m1"), EmailId("m2")))

        MailRepository(database)
            .storeEmails(
                testAccountKey,
                listOf(email("m1", "inbox", "trash")),
                listOf(thread),
                fetchedAt = 0,
                members = listOf(email("m1", "inbox", "trash"), email("m2", "trash")),
            )

        val row = database.threads().byUid(StoreKey.objectKey(testAccountKey, "t1"))!!
        assertEquals(1, row.messagesShown(inBin = false))
        assertEquals(1, row.messagesShown(inBin = true))
    }

    @Test
    fun `a count that has not caught up shows the whole conversation rather than none`() {
        val row =
            ThreadEntity(uid = "u", accountKey = testAccountKey, threadId = "t1", messageCount = 3)

        assertEquals(3, row.messagesShown(inBin = true))
    }

    private suspend fun seedMailboxes() {
        database
            .mailboxes()
            .upsert(
                listOf("trash", "inbox").map { role ->
                    MailboxEntity(
                        uid = StoreKey.objectKey(testAccountKey, role),
                        accountKey = testAccountKey,
                        mailboxId = role,
                        name = role,
                        role = role,
                    )
                }
            )
    }

    /**
     * A Gmail reaction is a message of the conversation to the server and a chip to the reader
     * (#237): the row neither counts it nor takes its snippet, while the server's count stays whole
     * for the "is the conversation on the device" checks.
     */
    @Test
    fun `reactions are neither counted nor the row's snippet`() = runTest {
        seedMailboxes()
        val thread = MailThread(ThreadId("t1"), (1..3).map { EmailId("m$it") })
        val members =
            listOf(
                email("m1", "inbox", at = "2026-10-26T08:00:00Z").copy(preview = "Thursday?"),
                email("m2", "inbox", at = "2026-10-26T09:00:00Z").copy(preview = "Booked."),
                email("m3", "inbox", at = "2026-10-26T10:00:00Z")
                    .copy(
                        preview = "\uD83D\uDC4D",
                        reaction = "\uD83D\uDC4D",
                        reactionTo = EmailId("m2"),
                    ),
            )

        MailRepository(database)
            .storeEmails(testAccountKey, members, listOf(thread), fetchedAt = 0, members = members)

        val row = database.threads().byUid(StoreKey.objectKey(testAccountKey, "t1"))!!
        assertEquals(3, row.messageCount)
        assertEquals(2, row.messagesShown(inBin = false))
        assertEquals("Booked.", row.snippet)
    }

    /**
     * A conversation holding a draft says so in the list (#248), though the list caches only its
     * newest message and the draft is another: the members fetch carries the keywords.
     */
    @Test
    fun `a draft the list did not cache still marks its conversation`() = runTest {
        seedMailboxes()
        val thread = MailThread(ThreadId("t1"), (1..2).map { EmailId("m$it") })
        val members = listOf(email("m1", "inbox"), draft("m2", "drafts"))

        MailRepository(database)
            .storeEmails(
                testAccountKey,
                listOf(members.first()),
                listOf(thread),
                fetchedAt = 0,
                members = members,
            )

        assertTrue(database.threads().byUid(StoreKey.objectKey(testAccountKey, "t1"))!!.hasDraft)
    }

    /** A draft thrown away is no reply still being written. */
    @Test
    fun `a draft in the bin does not mark its conversation`() = runTest {
        seedMailboxes()
        val thread = MailThread(ThreadId("t1"), (1..2).map { EmailId("m$it") })
        val members = listOf(email("m1", "inbox"), draft("m2", "trash"))

        MailRepository(database)
            .storeEmails(testAccountKey, members, listOf(thread), fetchedAt = 0, members = members)

        assertFalse(database.threads().byUid(StoreKey.objectKey(testAccountKey, "t1"))!!.hasDraft)
    }

    /**
     * A body download writes one message and no Thread: it knows nothing about the rest, and must
     * not clear a mark the last full write set.
     */
    @Test
    fun `a write without the conversation keeps the mark it had`() = runTest {
        seedMailboxes()
        val thread = MailThread(ThreadId("t1"), (1..2).map { EmailId("m$it") })
        val members = listOf(email("m1", "inbox"), draft("m2", "drafts"))
        val repository = MailRepository(database)

        repository.storeEmails(
            testAccountKey,
            listOf(members.first()),
            listOf(thread),
            fetchedAt = 0,
            members = members,
        )
        repository.storeEmails(testAccountKey, listOf(members.first()), fetchedAt = 1)

        assertTrue(database.threads().byUid(StoreKey.objectKey(testAccountKey, "t1"))!!.hasDraft)
    }

    private fun draft(id: String, vararg mailboxes: String) =
        email(id, *mailboxes).copy(keywords = mapOf("\$draft" to true))

    private fun email(id: String, vararg mailboxes: String, at: String = "2026-10-26T08:00:00Z") =
        Email(
            id = EmailId(id),
            threadId = ThreadId("t1"),
            receivedAt = at,
            mailboxIds = mailboxes.associateWith { true },
        )

    private fun millis(at: String) = java.time.Instant.parse(at).toEpochMilli()
}
