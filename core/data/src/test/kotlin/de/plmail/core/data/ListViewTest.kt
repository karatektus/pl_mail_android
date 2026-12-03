package de.plmail.core.data

import android.content.Context
import androidx.paging.PagingSource
import androidx.test.core.app.ApplicationProvider
import de.plmail.core.database.EmailEntity
import de.plmail.core.database.MailboxEntity
import de.plmail.core.database.PlMailDatabase
import de.plmail.core.database.StoreKey
import de.plmail.core.database.ThreadEntity
import de.plmail.jmap.client.HttpResponse
import de.plmail.jmap.protocol.Session
import de.plmail.jmap.testing.RecordingTransport
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** #106: lists of single emails, where the user turned conversation view off. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ListViewTest {

    private lateinit var database: PlMailDatabase

    private val feedId = Feed.UNIFIED_INBOX.id

    @Before
    fun open() {
        database = inMemoryDatabase()
    }

    @After
    fun close() {
        database.close()
    }

    @Test
    fun `an email row is drawn from its email, a conversation row from its conversation`() =
        runTest {
            seedTwoEmails()
            database.seedThread("t2", receivedAt = 500, sender = "Carol")
            database.seedFeedEntry(feedId, "t2", sortDate = 500)

            val rows = rows()

            assertEquals(listOf("m2", "m1", null), rows.map { it.rowEmailId })
            assertEquals(listOf("Bob", "Alice", "Carol"), rows.map { it.participantsSummary })
            assertEquals(listOf(true, false, false), rows.map { it.isUnread })
            assertEquals(3, rows.map { it.uid }.distinct().size, "each row its own key")
        }

    @Test
    fun `archiving one email row leaves the rest of its conversation listed`() = runTest {
        seedTwoEmails()
        val transport = accepting()

        val outcome =
            actions(transport)
                .apply(MailAction.Archive, listOf(ActionTarget(testAccountKey, "t1", "m1")))
        assertTrue(outcome is ActionOutcome.Applied, "the server accepted it: $outcome")

        assertEquals(listOf("m2"), rows().map { it.rowEmailId })

        val set = sent(transport).last { it.contains("\"Email/set\"") }
        assertTrue(set.contains("\"m1\"") && !set.contains("\"m2\""), set)
    }

    @Test
    fun `starring one email row stars that email`() = runTest {
        seedTwoEmails()

        actions(accepting())
            .apply(MailAction.Star(true), listOf(ActionTarget(testAccountKey, "t1", "m1")))

        assertEquals(listOf(false, true), rows().map { it.isFlagged })
    }

    @Test
    fun `switching the view empties the account's lists, to be paged again`() = runTest {
        val mail = MailRepository(database)
        mail.replaceAccounts(TEST_SERVER, session(conversationView = null))
        database.seedThread("t1")
        database.seedFeedEntry(feedId, "t1")

        assertEquals(listOf(testAccountKey), mail.replaceAccounts(TEST_SERVER, session(false)))

        assertEquals(false, database.accounts().byUid(testAccountKey)?.conversationView)
        assertTrue(rows().isEmpty())
    }

    @Test
    fun `a conversation's pin goes on its newest email not in Sent`() {
        fun email(id: String, at: Long, boxes: String) =
            EmailEntity(
                uid = id,
                accountKey = testAccountKey,
                emailId = id,
                threadId = "t1",
                receivedAt = at,
                mailboxIds = boxes,
            )

        val received = email("in", 1_000, "inbox")
        val reply = email("out", 2_000, "sent")

        assertEquals("in", pinTarget(listOf(received, reply), setOf("sent"))?.emailId)
        assertNull(pinTarget(listOf(reply), setOf("sent")))
    }

    /** A conversation of two, Alice's read and Bob's unread, each its own row in the inbox. */
    private suspend fun seedTwoEmails() {
        database.seedAccount()
        database.seedInbox()
        database
            .mailboxes()
            .upsert(
                listOf(
                    MailboxEntity(
                        uid = StoreKey.objectKey(testAccountKey, "10"),
                        accountKey = testAccountKey,
                        mailboxId = "10",
                        name = "Archive",
                        role = "archive",
                    )
                )
            )
        database.seedThread("t1", receivedAt = 2_000, messageCount = 2)

        val emails =
            listOf(
                EmailEntity(
                    uid = StoreKey.objectKey(testAccountKey, "m1"),
                    accountKey = testAccountKey,
                    emailId = "m1",
                    threadId = "t1",
                    receivedAt = 1_000,
                    fromName = "Alice",
                    isSeen = true,
                ),
                EmailEntity(
                    uid = StoreKey.objectKey(testAccountKey, "m2"),
                    accountKey = testAccountKey,
                    emailId = "m2",
                    threadId = "t1",
                    receivedAt = 2_000,
                    fromName = "Bob",
                ),
            )
        database.emails().upsert(emails)

        val thread = database.threads().byUid(StoreKey.objectKey(testAccountKey, "t1"))!!
        database
            .feed()
            .upsertEntries(emails.map { emailEntry(feedId, thread, it.emailId, it.receivedAt!!) })
    }

    private suspend fun rows(): List<ThreadEntity> {
        val page =
            database
                .feed()
                .pagingSource(feedId)
                .load(PagingSource.LoadParams.Refresh(key = null, loadSize = 50, false))

        return (page as PagingSource.LoadResult.Page).data
    }

    private suspend fun actions(transport: RecordingTransport): MailActions =
        MailActions(
            database = database,
            clients = testClients(transport),
            mail = MailRepository(database),
            outbox = emptyOutbox(),
            context = ApplicationProvider.getApplicationContext<Context>(),
        )

    private fun sent(transport: RecordingTransport): List<String> =
        transport.requests
            .filter { it.url.endsWith("/jmap/api") }
            .map { it.body!!.decodeToString() }

    private fun accepting(): RecordingTransport = RecordingTransport { request ->
        val answer =
            if (request.url.endsWith("/.well-known/jmap")) TEST_SESSION
            else
                """
                {"sessionState":"s","methodResponses":[
                  ["Email/set",{"accountId":"$TEST_ACCOUNT_ID","newState":"s2",
                    "updated":{"m1":null},"notUpdated":{}},"c0"]]}
                """

        HttpResponse(
            status = 200,
            headers = mapOf("Content-Type" to "application/json"),
            body = answer.encodeToByteArray(),
        )
    }

    private companion object {
        val SESSION_JSON = Json { ignoreUnknownKeys = true }
    }

    private fun session(conversationView: Boolean?): Session {
        val hint =
            conversationView
                ?.let { ""","urn:plmail:params:jmap:listview":{"conversationView":$it}""" }
                .orEmpty()

        return SESSION_JSON.decodeFromString(
            Session.serializer(),
            """
                {"capabilities":{"urn:ietf:params:jmap:core":{}$hint},
                 "accounts":{"$TEST_ACCOUNT_ID":{"name":"someone@example.com"}},
                 "apiUrl":"a","downloadUrl":"d","uploadUrl":"u"}
                """,
        )
    }
}
