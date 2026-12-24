package de.plmail.core.data

import de.plmail.core.database.PlMailDatabase
import de.plmail.core.database.StoreKey
import de.plmail.jmap.client.HttpResponse
import de.plmail.jmap.testing.RecordingTransport
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A delta sync, end to end and on the wire.
 *
 * Most of this file is protocol behaviour, because two of those behaviours are counter-intuitive
 * enough that the fixtures document them and a client written to the obvious reading is silently
 * wrong. The first test, though, is the whole bug this suite exists for, stated once: a sync that
 * asked `Email/changes` correctly, received a genuinely new message, stored it, summarised its
 * conversation — and left every list in the app exactly as it was, because the lists read
 * `feed_entries` and nothing on this path had ever written that table. Nothing failed. The mail was
 * on the device and invisible, which is the same screen as a sync that never ran.
 *
 * That one runs `DeltaSync` itself against Room, under Robolectric, which is why the class carries
 * a runner. It could not have been written against a fake database: the assertion *is* what is in
 * the table.
 */
@RunWith(RobolectricTestRunner::class)
// sdk = 36 for the reason `core/ui`'s screenshot tests give: a library module
// declares no targetSdk, so it inherits compileSdk 37 and Robolectric has no
// Android 37 to emulate. 36 is what :app targets anyway.
@Config(sdk = [36])
class DeltaSyncTest {

    private lateinit var database: PlMailDatabase

    @Before
    fun open() {
        database = inMemoryDatabase()
    }

    @After
    fun close() {
        database.close()
    }

    /**
     * The bug, and the fix, in one assertion.
     *
     * A message arrives on the server. `Email/changes` reports it, `Email/get` hydrates it,
     * `storeEmails` writes it and its conversation — and the inbox has to gain a row, keyed exactly
     * as the pager keys one, or none of the rest of it happened as far as anybody holding the phone
     * is concerned.
     */
    @Test
    fun `a changed conversation reaches the inbox the app actually draws`() = runTest {
        database.seedAccount(emailState = "s5")
        database.seedInbox()
        // The inbox has been paged, which is what makes it a list the
        // projection may write into.
        database.seedCursor(Feed.UNIFIED_INBOX.id)

        val sync = syncStack(database, arrivingMessage())
        val result = sync.sync(testAccountKey)

        assertEquals(SyncResult.Updated(fetched = 1, destroyed = 0), result)
        assertEquals(
            listOf("unified.inbox#https://nas.local/13#t1"),
            database.entryIds(Feed.UNIFIED_INBOX.id),
        )
        assertEquals(
            "s6",
            database.accounts().byUid(testAccountKey)?.emailState,
            "and the cursor moved, so the next sync resumes rather than replays",
        )
    }

    /**
     * #59: a conversation the server destroyed leaves every list it was in.
     *
     * `Email/changes` reports the erased message and nothing about its conversation, so before
     * `Thread/changes` was asked the row stayed in the inbox for good, joined on a thread nothing
     * would ever delete.
     */
    @Test
    fun `a conversation the server destroyed leaves every list`() = runTest {
        database.seedAccount(emailState = "s5", threadState = "h5")
        database.seedInbox()
        database.seedThread("t1")
        database.seedThread("t2")
        database.seedEntry(Feed.UNIFIED_INBOX.id, "t1")
        database.seedEntry(Feed.UNIFIED_INBOX.id, "t2")
        database.seedEntry("label.work", "t1")

        val transport = destroying(thread = "t1", email = "10")
        val result = syncStack(database, transport).sync(testAccountKey)

        assertEquals(SyncResult.Updated(fetched = 0, destroyed = 2), result)
        assertEquals(
            listOf("unified.inbox#https://nas.local/13#t2"),
            database.entryIds(Feed.UNIFIED_INBOX.id),
        )
        assertEquals(emptyList(), database.entryIds("label.work"), "from every list, not one")
        assertNull(database.threads().byUid(StoreKey.objectKey(testAccountKey, "t1")))
        assertNotNull(database.threads().byUid(StoreKey.objectKey(testAccountKey, "t2")))

        val account = database.accounts().byUid(testAccountKey)
        assertEquals("s6", account?.emailState)
        assertEquals("h6", account?.threadState, "and the conversations' cursor moved too")
        assertEquals(
            1,
            transport.requests.count { it.url.endsWith("/jmap/api") },
            "asked in the same request as Email/changes",
        )
    }

    /**
     * #72: drafts discarded on the web out of a conversation that survives them.
     *
     * `Email/changes` reports the drafts destroyed and the conversation merely updated, so before
     * the fix the row kept saying "3 messages" with a draft as its preview until the app's data was
     * cleared.
     */
    @Test
    fun `a conversation that loses messages is summarised again`() = runTest {
        database.seedAccount(emailState = "s5", threadState = "h5")
        database.seedInbox()
        database.seedThread("t1", messageCount = 3, sender = "Priya, me")
        database.seedEntry(Feed.UNIFIED_INBOX.id, "t1")
        database
            .emails()
            .upsert(
                listOf(
                    cached("10", preview = "The shelf is 80 cm wide"),
                    cached("11", preview = "> The shelf is", isDraft = true),
                    cached("12", preview = "", isDraft = true),
                )
            )

        val transport = RecordingTransport { request ->
            val asked = request.body?.decodeToString().orEmpty()
            val body =
                when {
                    request.url.endsWith("/.well-known/jmap") -> TEST_SESSION
                    asked.contains("Email/changes") ->
                        """
                        {"sessionState":"s","methodResponses":[
                          ["Email/changes",
                           {"accountId":"$TEST_ACCOUNT_ID","oldState":"s5","newState":"s6",
                            "hasMoreChanges":false,"created":[],"updated":[],
                            "destroyed":["11","12"]},"c0"],
                          ["Thread/changes",
                           {"accountId":"$TEST_ACCOUNT_ID","oldState":"h5","newState":"h6",
                            "hasMoreChanges":false,"created":[],"updated":["t1"],
                            "destroyed":[]},"c1"]]}
                        """
                    else ->
                        """
                        {"sessionState":"s","methodResponses":[
                          ["Thread/get",
                           {"accountId":"$TEST_ACCOUNT_ID","state":"h6","list":[
                             {"id":"t1","emailIds":["10"]}],"notFound":[]},"c0"],
                          ["Email/get",
                           {"accountId":"$TEST_ACCOUNT_ID","state":"s6","list":[
                             {"id":"10","threadId":"t1","receivedAt":"2026-08-01T10:00:00Z",
                              "preview":"The shelf is 80 cm wide",
                              "mailboxIds":{"$INBOX_MAILBOX_ID":true}}]},"c1"]]}
                        """
                }

            HttpResponse(200, mapOf("Content-Type" to "application/json"), body.encodeToByteArray())
        }

        val result = syncStack(database, transport).sync(testAccountKey)

        assertEquals(SyncResult.Updated(fetched = 0, destroyed = 2), result)
        val row = assertNotNull(database.threads().byUid(StoreKey.objectKey(testAccountKey, "t1")))
        assertEquals(1, row.messageCount)
        assertEquals("The shelf is 80 cm wide", row.snippet)
        assertEquals(
            listOf("unified.inbox#https://nas.local/13#t1"),
            database.entryIds(Feed.UNIFIED_INBOX.id),
            "and it stays in the inbox",
        )
        assertEquals(
            listOf("10"),
            database.emails().inThread(testAccountKey, "t1").map { it.emailId },
        )
    }

    private fun cached(id: String, preview: String, isDraft: Boolean = false) =
        de.plmail.core.database.EmailEntity(
            uid = StoreKey.objectKey(testAccountKey, id),
            accountKey = testAccountKey,
            emailId = id,
            threadId = "t1",
            receivedAt = id.toLong(),
            preview = preview,
            isDraft = isDraft,
            mailboxIds = INBOX_MAILBOX_ID,
        )

    /**
     * Nothing changed: said by every account in one request, and nothing more asked of the server
     * about mail. Each account was asked on its own before, one after another.
     */
    @Test
    fun `an account with nothing new is answered by the shared check alone`() = runTest {
        database.seedAccount(emailState = "s5", threadState = null)
        database.seedInbox()

        val transport = RecordingTransport { request ->
            val body =
                if (request.url.endsWith("/.well-known/jmap")) TEST_SESSION
                else
                    """
                    {"sessionState":"s","methodResponses":[
                      ["Email/changes",
                       {"accountId":"$TEST_ACCOUNT_ID","oldState":"s5","newState":"s5",
                        "hasMoreChanges":false,"created":[],"updated":[],"destroyed":[]},"c0"],
                      ["EmailSubmission/changes",
                       {"accountId":"$TEST_ACCOUNT_ID","oldState":"0","newState":"q1",
                        "hasMoreChanges":false,"created":[],"updated":[],"destroyed":[]},"c1"]]}
                    """

            HttpResponse(200, mapOf("Content-Type" to "application/json"), body.encodeToByteArray())
        }

        val results = syncStack(database, transport).syncAll()

        assertEquals(listOf<SyncResult>(SyncResult.UpToDate), results)
        // One request in all: the scheduled-send check rides along with the
        // mail check rather than following it.
        val asked =
            transport.requests
                .filter { it.url.endsWith("/jmap/api") }
                .mapNotNull { it.body?.decodeToString() }
        assertEquals(1, asked.size, asked.toString())
        assertTrue(asked.single().contains("EmailSubmission/changes"), asked.toString())
    }

    /**
     * The server makes Trash when the first message is thrown away, and the web makes and deletes
     * labels. No mail changes with either, and the sidebar used to wait for the next start.
     */
    @Test
    fun `a folder made on the server is there after the next sync`() = runTest {
        database.seedAccount(emailState = "s5", mailboxState = "m5")
        database.seedInbox()
        database.mailboxes().upsert(listOf(gone()))

        val transport = folders(FOLDERS_MOVED, folders = TWO_FOLDERS)

        assertEquals(
            listOf<SyncResult>(SyncResult.UpToDate),
            syncStack(database, transport).syncAll(),
        )
        assertEquals(
            setOf("inbox", "trash"),
            database.mailboxes().forAccount(testAccountKey).map { it.role }.toSet(),
            "Trash arrived and the label deleted on the web left",
        )
        assertEquals("m7", database.accounts().byUid(testAccountKey)?.mailboxState)
    }

    @Test
    fun `an account synced on its own follows its folders too`() = runTest {
        database.seedAccount(emailState = "s5", mailboxState = "m5")
        database.seedInbox()

        syncStack(database, folders(FOLDERS_MOVED, folders = TWO_FOLDERS)).sync(testAccountKey)

        assertNotNull(database.mailboxes().byRole(testAccountKey, "trash"))
    }

    @Test
    fun `folders that did not move are not read again`() = runTest {
        database.seedAccount(emailState = "s5", mailboxState = "m5")
        database.seedInbox()

        val transport = folders(FOLDERS_QUIET, folders = TWO_FOLDERS)
        syncStack(database, transport).syncAll()

        assertEquals(1, transport.requests.count { it.url.endsWith("/jmap/api") })
        assertEquals("m6", database.accounts().byUid(testAccountKey)?.mailboxState)
    }

    @Test
    fun `a folder log the server cannot answer from reads them whole`() = runTest {
        database.seedAccount(emailState = "s5", mailboxState = "m5")
        database.seedInbox()

        val lost = """["error",{"type":"cannotCalculateChanges"},"c1"]"""
        syncStack(database, folders(lost, folders = TWO_FOLDERS)).syncAll()

        assertNotNull(database.mailboxes().byRole(testAccountKey, "trash"))
        assertEquals("m7", database.accounts().byUid(testAccountKey)?.mailboxState)
    }

    /** The mail is what the sync is for; the folders are asked for again by the next one. */
    @Test
    fun `a folder read that fails keeps the folders and its place`() = runTest {
        database.seedAccount(emailState = "s5", mailboxState = "m5")
        database.seedInbox()

        val refused = """["error",{"type":"serverFail"},"c0"]"""
        val results = syncStack(database, folders(FOLDERS_MOVED, folders = refused)).syncAll()

        assertEquals(listOf<SyncResult>(SyncResult.UpToDate), results)
        assertNotNull(database.mailboxes().byRole(testAccountKey, "inbox"))
        assertEquals("m5", database.accounts().byUid(testAccountKey)?.mailboxState)
    }

    private fun gone() =
        de.plmail.core.database.MailboxEntity(
            uid = StoreKey.objectKey(testAccountKey, "77"),
            accountKey = testAccountKey,
            mailboxId = "77",
            name = "Deleted on the web",
        )

    /**
     * No mail moved; [changes] is what the folder log says and [folders] what reading them says.
     */
    private fun folders(changes: String, folders: String) = RecordingTransport { request ->
        val asked = request.body?.decodeToString().orEmpty()
        val body =
            when {
                request.url.endsWith("/.well-known/jmap") -> TEST_SESSION
                "Mailbox/get" in asked -> """{"sessionState":"s","methodResponses":[$folders]}"""
                else ->
                    """
                    {"sessionState":"s","methodResponses":[
                      ["Email/changes",
                       {"accountId":"$TEST_ACCOUNT_ID","oldState":"s5","newState":"s5",
                        "hasMoreChanges":false,"created":[],"updated":[],"destroyed":[]},"c0"],
                      $changes,
                      ["EmailSubmission/changes",
                       {"accountId":"$TEST_ACCOUNT_ID","oldState":"0","newState":"q1",
                        "hasMoreChanges":false,"created":[],"updated":[],"destroyed":[]},"c2"]]}
                    """
            }

        HttpResponse(200, mapOf("Content-Type" to "application/json"), body.encodeToByteArray())
    }

    private companion object {
        const val FOLDERS_MOVED =
            """["Mailbox/changes",{"accountId":"13","oldState":"m5","newState":"m6",
                "hasMoreChanges":false,"created":["9"],"updated":[],"destroyed":["77"]},"c1"]"""
        const val FOLDERS_QUIET =
            """["Mailbox/changes",{"accountId":"13","oldState":"m5","newState":"m6",
                "hasMoreChanges":false,"created":[],"updated":[],"destroyed":[]},"c1"]"""
        const val TWO_FOLDERS =
            """["Mailbox/get",{"accountId":"13","state":"m7","notFound":[],"list":[
                {"id":"$INBOX_MAILBOX_ID","name":"Inbox","role":"inbox"},
                {"id":"9","name":"Trash","role":"trash"}]},"c0"]"""
    }

    /**
     * #131: a conversation moved into one of the reader's tabs on the web. The server records the
     * Thread alone, so `Email/changes` is empty — and the shared check used to call that quiet,
     * step the thread cursor over the move and leave the conversation in Primary for good.
     */
    @Test
    fun `a conversation moved between tabs on the web leaves Primary`() = runTest {
        database.seedAccount(emailState = "s5", threadState = "h5")
        database.seedInbox()
        database.seedTabs(own = listOf("c12" to "Shipping"))
        database.seedThread("t1", category = "primary", inboxTab = "primary")
        database.emails().upsert(listOf(cached("10", preview = "Your parcel is on its way")))
        database.seedCursor(MailCategory.PRIMARY.feedId)
        database.seedEntry(MailCategory.PRIMARY.feedId, "t1")

        val transport = RecordingTransport { request ->
            val asked = request.body?.decodeToString().orEmpty()
            val body =
                when {
                    request.url.endsWith("/.well-known/jmap") -> TEST_SESSION
                    asked.contains("Thread/get") ->
                        """
                        {"sessionState":"s","methodResponses":[
                          ["Thread/get",
                           {"accountId":"$TEST_ACCOUNT_ID","state":"h6","list":[
                             {"id":"t1","emailIds":["10"],"category":"primary",
                              "inboxTab":"c12"}],"notFound":[]},"c0"],
                          ["Email/get",
                           {"accountId":"$TEST_ACCOUNT_ID","state":"s5","list":[
                             {"id":"10","threadId":"t1","receivedAt":"2026-08-01T10:00:00Z",
                              "preview":"Your parcel is on its way",
                              "mailboxIds":{"$INBOX_MAILBOX_ID":true}}]},"c1"]]}
                        """
                    else ->
                        """
                        {"sessionState":"s","methodResponses":[
                          ["Email/changes",
                           {"accountId":"$TEST_ACCOUNT_ID","oldState":"s5","newState":"s5",
                            "hasMoreChanges":false,"created":[],"updated":[],"destroyed":[]},"c0"],
                          ["Thread/changes",
                           {"accountId":"$TEST_ACCOUNT_ID","oldState":"h5","newState":"h6",
                            "hasMoreChanges":false,"created":[],"updated":["t1"],
                            "destroyed":[]},"c1"],
                          ["EmailSubmission/changes",
                           {"accountId":"$TEST_ACCOUNT_ID","oldState":"0","newState":"q1",
                            "hasMoreChanges":false,"created":[],"updated":[],"destroyed":[]},"c2"]]}
                        """
                }

            HttpResponse(200, mapOf("Content-Type" to "application/json"), body.encodeToByteArray())
        }

        syncStack(database, transport).syncAll()

        val row = assertNotNull(database.threads().byUid(StoreKey.objectKey(testAccountKey, "t1")))
        assertEquals("c12", row.inboxTab)
        assertEquals(emptyList(), database.entryIds(MailCategory.PRIMARY.feedId))
    }

    /** No cursor yet: the account was paged before there was one, and syncs as it always did. */
    @Test
    fun `without a thread cursor only Email changes is asked`() = runTest {
        database.seedAccount(emailState = "s5", threadState = null)
        database.seedInbox()
        database.seedCursor(Feed.UNIFIED_INBOX.id)

        val transport = arrivingMessage()
        syncStack(database, transport).sync(testAccountKey)

        val asked = transport.requests.mapNotNull { it.body?.decodeToString() }
        assertTrue(asked.none { it.contains("Thread/changes") }, asked.toString())
    }

    /** The conversations' log can run out as the messages' can, and is recovered the same way. */
    @Test
    fun `a thread log the server cannot answer from discards both cursors`() = runTest {
        database.seedAccount(emailState = "s5", threadState = "h5")
        database.seedInbox()

        val transport = RecordingTransport { request ->
            val body =
                if (request.url.endsWith("/.well-known/jmap")) TEST_SESSION
                else
                    """
                    {"sessionState":"s","methodResponses":[
                      ["Email/changes",
                       {"accountId":"$TEST_ACCOUNT_ID","oldState":"s5","newState":"s5",
                        "hasMoreChanges":false,"created":[],"updated":[],"destroyed":[]},"c0"],
                      ["error",{"type":"cannotCalculateChanges"},"c1"]]}
                    """

            HttpResponse(200, mapOf("Content-Type" to "application/json"), body.encodeToByteArray())
        }

        val result = syncStack(database, transport).sync(testAccountKey)

        assertEquals(SyncResult.NeedsRepage, result)
        val account = database.accounts().byUid(testAccountKey)
        assertNull(account?.emailState)
        assertNull(account?.threadState)
    }

    /** One erased message and the conversation it was the last of, in one answer. */
    private fun destroying(thread: String, email: String): RecordingTransport =
        RecordingTransport { request ->
            val body =
                if (request.url.endsWith("/.well-known/jmap")) TEST_SESSION
                else
                    """
                {"sessionState":"s","methodResponses":[
                  ["Email/changes",
                   {"accountId":"$TEST_ACCOUNT_ID","oldState":"s5","newState":"s6",
                    "hasMoreChanges":false,"created":[],"updated":[],"destroyed":["$email"]},"c0"],
                  ["Thread/changes",
                   {"accountId":"$TEST_ACCOUNT_ID","oldState":"h5","newState":"h6",
                    "hasMoreChanges":false,"created":[],"updated":[],"destroyed":["$thread"]},"c1"]]}
                """

            HttpResponse(200, mapOf("Content-Type" to "application/json"), body.encodeToByteArray())
        }

    private val session =
        """
        {
          "capabilities": {"urn:ietf:params:jmap:core": {}},
          "accounts": {"1": {"name": "someone@example.com"}},
          "username": "someone@example.com",
          "apiUrl": "https://nas.local/jmap/api",
          "downloadUrl": "https://nas.local/jmap/download",
          "uploadUrl": "https://nas.local/jmap/upload"
        }
        """

    /**
     * A first sync cannot come from `Email/changes`.
     *
     * From state `"0"` the server answers with empty arrays — truthfully, because nothing has
     * *changed* since the beginning of time. A client that treats that as "up to date" shows an
     * empty inbox and never recovers, because every later sync starts from the same place.
     */
    @Test
    fun `changes from the initial state reports nothing about existing mail`() = runTest {
        val transport =
            answering(
                """
                {"sessionState":"s","methodResponses":[
                  ["Email/changes",
                   {"accountId":"1","oldState":"0","newState":"0","hasMoreChanges":false,
                    "created":[],"updated":[],"destroyed":[]},"c0"]]}
                """
            )

        val result = changes(transport, since = "0")

        assertTrue(result.isEmpty, "the server reports no changes, not the whole mailbox")
        assertEquals("0", result.newState)
    }

    @Test
    fun `created and updated are both re-fetched`() = runTest {
        val transport =
            answering(
                """
                {"sessionState":"s","methodResponses":[
                  ["Email/changes",
                   {"accountId":"1","oldState":"5","newState":"7","hasMoreChanges":false,
                    "created":["10"],"updated":["3","4"],"destroyed":["1"]},"c0"]]}
                """
            )

        val result = changes(transport, since = "5")

        // Only the reason differs: both need their row rewritten.
        assertEquals(listOf("10", "3", "4"), result.changed.map { it.value })
        assertEquals(listOf("1"), result.destroyed.map { it.value })
    }

    @Test
    fun `the request asks for the server's maximum, not an invented one`() = runTest {
        val transport =
            answering(
                """
                {"sessionState":"s","methodResponses":[
                  ["Email/changes",
                   {"accountId":"1","oldState":"5","newState":"5","hasMoreChanges":false,
                    "created":[],"updated":[],"destroyed":[]},"c0"]]}
                """
            )

        changes(transport, since = "5")

        val body = transport.requests.last { it.url.endsWith("/jmap/api") }.body!!.decodeToString()
        assertTrue(body.contains("\"maxChanges\":256"), body)
        assertTrue(body.contains("\"sinceState\":\"5\""), body)
    }

    /**
     * `hasMoreChanges` is the loop condition, and the new state is where the next round starts.
     *
     * Re-sending the *old* state would loop forever over the same 256 changes — a client that
     * appears to sync continuously and never finishes.
     */
    @Test
    fun `a partial answer advances the cursor for the next round`() = runTest {
        val transport =
            answering(
                """
                {"sessionState":"s","methodResponses":[
                  ["Email/changes",
                   {"accountId":"1","oldState":"5","newState":"6","hasMoreChanges":true,
                    "created":["1"],"updated":[],"destroyed":[]},"c0"]]}
                """
            )

        val result = changes(transport, since = "5")

        assertTrue(result.hasMoreChanges)
        assertEquals("6", result.newState, "the next round must start from the new state")
    }

    /**
     * `cannotCalculateChanges` is the only error that justifies discarding a cursor.
     *
     * `JmapError.requiresResync` is what distinguishes it from every other method failure, which
     * are all recoverable by asking again later.
     */
    @Test
    fun `only cannotCalculateChanges asks for a re-page`() {
        val stale =
            de.plmail.jmap.protocol.JmapError.MethodFailed("cannotCalculateChanges", "c0", null)
        val busy = de.plmail.jmap.protocol.JmapError.MethodFailed("serverUnavailable", "c0", null)

        assertTrue(stale.requiresResync)
        assertTrue(!busy.requiresResync)
    }

    private suspend fun changes(
        transport: RecordingTransport,
        since: String,
    ): de.plmail.jmap.methods.EmailChangesResult {
        val client =
            de.plmail.jmap.client.JmapClient(
                discoveryUrl = "https://nas.local/.well-known/jmap",
                credential =
                    de.plmail.jmap.client.Credential.AppPassword("plmail_" + "a".repeat(64)),
                transport = transport,
            )

        val request = de.plmail.jmap.protocol.RequestBuilder()
        val handle =
            request.add(
                de.plmail.jmap.methods.EmailChanges(
                    de.plmail.jmap.protocol.AccountId("1"),
                    de.plmail.jmap.protocol.StateToken(since),
                )
            )

        return client.send(request).result(handle)
    }

    private fun answering(api: String): RecordingTransport = RecordingTransport { request ->
        val body = if (request.url.endsWith("/.well-known/jmap")) session else api

        HttpResponse(200, mapOf("Content-Type" to "application/json"), body.encodeToByteArray())
    }

    /**
     * A server with one new message in the inbox, answering both halves of a sync.
     *
     * Routed on what was asked rather than on call order, because the hydration is a second request
     * and a transport keyed on position would answer the wrong one the day a round trip is added or
     * removed.
     */
    private fun arrivingMessage(): RecordingTransport = RecordingTransport { request ->
        val asked = request.body?.decodeToString().orEmpty()

        val body =
            when {
                request.url.endsWith("/.well-known/jmap") -> TEST_SESSION
                asked.contains("Email/changes") ->
                    """
                    {"sessionState":"s","methodResponses":[
                      ["Email/changes",
                       {"accountId":"$TEST_ACCOUNT_ID","oldState":"s5","newState":"s6",
                        "hasMoreChanges":false,
                        "created":["10"],"updated":[],"destroyed":[]},"c0"]]}
                    """
                else ->
                    // The conversation travels with the message, back-referenced
                    // off the get, exactly as a page does: snooze belongs to the
                    // thread and a sync that fetched messages alone would rebuild
                    // the row without it.
                    """
                    {"sessionState":"s","methodResponses":[
                      ["Email/get",
                       {"accountId":"$TEST_ACCOUNT_ID","state":"s6","list":[
                         {"id":"10","threadId":"t1","receivedAt":"2026-08-01T10:00:00Z",
                          "preview":"p","mailboxIds":{"$INBOX_MAILBOX_ID":true}}]},"c0"],
                      ["Thread/get",
                       {"accountId":"$TEST_ACCOUNT_ID","state":"t1","list":[
                         {"id":"t1","emailIds":["10"]}]},"c1"]]}
                    """
            }

        HttpResponse(200, mapOf("Content-Type" to "application/json"), body.encodeToByteArray())
    }
}
