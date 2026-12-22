package de.plmail.core.data

import de.plmail.core.database.MailboxEntity
import de.plmail.core.database.PlMailDatabase
import de.plmail.core.database.StoreKey
import de.plmail.core.datastore.CredentialStore
import de.plmail.core.datastore.ServerConnection
import de.plmail.jmap.client.Credential
import de.plmail.jmap.client.ParsedAddress
import de.plmail.jmap.client.ServerAddress
import de.plmail.jmap.testing.RecordingTransport
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The lists a home-screen widget offers, and what it reads from one (#244). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WidgetMailTest {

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
    fun `the inbox comes first, then every folder and label, with their unread counts`() = runTest {
        database.seedAccount()
        mailbox("1", "Inbox", "inbox", unread = 14)
        mailbox("2", "Sent", "sent")
        mailbox("3", "Kita", null, unread = 2)

        val places = widget().places.first()

        assertEquals(
            listOf("inbox" to 14, "flagged" to 0, "sent" to 0, null to 2),
            places.map { it.role to it.unread },
        )
        assertEquals("Kita", places.last().name)
    }

    @Test
    fun `with two accounts each inbox is offered on its own as well`() = runTest {
        val second = StoreKey.account(TEST_SERVER, "14")
        database.seedAccount()
        database.seedAccount(second)
        mailbox("1", "Inbox", "inbox", unread = 3)
        mailbox("9", "Inbox", "inbox", unread = 4, account = second)

        val inboxes = widget().places.first().filter { it.role == "inbox" }

        assertEquals(listOf(7, 3, 4), inboxes.map { it.unread })
        assertEquals(3, inboxes.map { it.key }.distinct().size)
    }

    @Test
    fun `it reads the rows of its list, and the first list when its own is gone`() = runTest {
        database.seedAccount()
        mailbox("1", "Inbox", "inbox")
        mailbox("3", "Kita", null)
        val widget = widget()
        val kita = widget.places.first().last()
        database.seedThread("t1")
        database.seedThread("t2")
        database.seedEntry(MailView.START.feedId, "t1")
        database.seedEntry(kita.view.feedId, "t2")

        assertEquals(listOf("t2"), assertNotNull(widget.read(kita.key)).rows.map { it.threadId })
        val fallback = assertNotNull(widget.read("label:gone"))
        assertEquals("inbox", fallback.place.role)
        assertEquals(listOf("t1"), fallback.rows.map { it.threadId })
    }

    @Test
    fun `with tabs each is a list of its own, counted by its rows, and the whole inbox another`() =
        runTest {
            database.seedAccount()
            mailbox("1", "Inbox", "inbox", unread = 9)
            database.seedTabs(
                own = listOf("c12" to "Kita"),
                switchedOff = setOf(MailCategory.FORUMS),
            )
            val widget = widget()
            val places = widget.places.first()

            assertEquals(
                listOf("primary", "social", "promotions", "updates", "c12"),
                places.mapNotNull { it.tab?.key },
            )
            assertEquals(9, places.single { it.role == "inbox" && it.tab == null }.unread)

            val kita = places.single { it.tab?.key == "c12" }
            database.seedThread("t1", isUnread = true)
            database.seedThread("t2")
            database.seedEntry(kita.view.feedId, "t1")
            database.seedEntry(kita.view.feedId, "t2")

            val shown = assertNotNull(widget.read(kita.key))
            assertEquals(1, shown.place.unread)
            assertEquals(2, shown.rows.size)
        }

    private suspend fun widget(): WidgetMailRepository {
        val credentials = CredentialStore(InMemoryPreferences(), PlainCipher)
        credentials.save(
            ServerConnection(
                address = (ServerAddress.parse(TEST_SERVER) as ParsedAddress.Valid).address,
                credential = Credential.AppPassword("plmail_" + "a".repeat(64)),
            )
        )

        return WidgetMailRepository(
            database,
            credentials,
            UnifiedInboxRepository(
                database,
                testClients(RecordingTransport { error("The widget asked the server") }),
                credentials,
            ),
        )
    }

    private suspend fun mailbox(
        id: String,
        name: String,
        role: String?,
        unread: Int = 0,
        account: String = testAccountKey,
    ) =
        database
            .mailboxes()
            .upsert(
                listOf(
                    MailboxEntity(
                        uid = StoreKey.objectKey(account, id),
                        accountKey = account,
                        mailboxId = id,
                        name = name,
                        role = role,
                        unreadThreads = unread,
                    )
                )
            )
}
