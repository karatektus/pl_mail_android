package de.plmail.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import de.plmail.core.database.MailboxEntity
import de.plmail.core.database.PlMailDatabase
import de.plmail.core.database.StoreKey
import de.plmail.jmap.testing.RecordingTransport
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Starred as a list of its own (#224), and what counts as dealt with for a notification (#245). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StarredTest {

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
    fun `starred stands under the inbox, unless the server has a mailbox for it`() = runTest {
        seed()

        val places = database.mailboxes().forAccount(testAccountKey).asLabels().withStarred()

        assertEquals(listOf("inbox", "flagged", "trash"), places.map { it.role })
        assertEquals(places, places.withStarred())
        assertTrue(emptyList<Label>().withStarred().isEmpty())
    }

    @Test
    fun `a starred mail is listed, and a binned one is not`() = runTest {
        seed()
        flagged("kept", inboxLabelKey)
        flagged("binned", binKey())
        database.seedThread("plain")

        FeedProjection(database, emptyOutbox())
            .reconcile(testAccountKey, listOf("kept", "binned", "plain"))

        assertEquals(listOf(row("kept")), database.entryIds(STARRED.feedId))
    }

    @Test
    fun `unstarring takes the row out at once, and starring puts it in`() = runTest {
        seed()
        flagged("t1", inboxLabelKey)
        database.seedEntry(STARRED.feedId, "t1")
        val target = listOf(ActionTarget(testAccountKey, "t1"))

        actions().apply(MailAction.Star(false), target)
        assertEquals(emptyList(), database.entryIds(STARRED.feedId))

        actions().apply(MailAction.Star(true), target)
        assertEquals(listOf(row("t1")), database.entryIds(STARRED.feedId))
    }

    @Test
    fun `read, binned and deleted mail is dealt with, unread and archived mail is not`() = runTest {
        seed()
        database.seedThread("read")
        database.seedThread("unread", isUnread = true)
        database.seedThread("archived", labelKeys = "", isUnread = true)
        database.seedThread("binned", labelKeys = binKey(), isUnread = true)
        database.seedThread("deleted", isUnread = true)

        val dealtWith = DealtWith(database)
        val asked =
            listOf("read", "unread", "archived", "binned", "deleted", "not-synced-yet").map {
                ActionTarget(testAccountKey, it)
            }

        assertEquals(setOf("read", "binned"), dealtWith.among(asked).map { it.threadId }.toSet())

        database.threads().delete(listOf(StoreKey.objectKey(testAccountKey, "deleted")))

        assertEquals(
            setOf("read", "binned", "deleted"),
            dealtWith.among(asked).map { it.threadId }.toSet(),
        )
    }

    private fun row(threadId: String) =
        "${STARRED.feedId}#${StoreKey.objectKey(testAccountKey, threadId)}"

    private suspend fun binKey(): String =
        database.mailboxes().byRole(testAccountKey, "trash")!!.labelKey()

    private suspend fun flagged(threadId: String, labelKeys: String) {
        database.seedThread(threadId, labelKeys = labelKeys)
        database.threads().setFlagged(StoreKey.objectKey(testAccountKey, threadId), true)
    }

    private suspend fun seed() {
        database.seedAccount()
        database.seedInbox()
        database
            .mailboxes()
            .upsert(
                listOf(
                    MailboxEntity(
                        uid = StoreKey.objectKey(testAccountKey, "99"),
                        accountKey = testAccountKey,
                        mailboxId = "99",
                        name = "Trash",
                        role = "trash",
                    )
                )
            )
        database.seedCursor(STARRED.feedId, isExhausted = true)
    }

    private suspend fun actions() =
        MailActions(
            database = database,
            clients = testClients(RecordingTransport { error("refused") }),
            mail = MailRepository(database),
            outbox = emptyOutbox(),
            context = ApplicationProvider.getApplicationContext<Context>(),
        )
}
