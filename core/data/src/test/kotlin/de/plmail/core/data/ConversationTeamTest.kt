package de.plmail.core.data

import de.plmail.core.database.PlMailDatabase
import de.plmail.core.database.StoreKey
import de.plmail.jmap.client.HttpResponse
import de.plmail.jmap.mail.ThreadPresence
import de.plmail.jmap.protocol.SharedMailboxCapability
import de.plmail.jmap.testing.RecordingTransport
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Working together in a shared mailbox (#255): being in a conversation, and giving it away. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConversationTeamTest {

    @Test
    fun `an open conversation is told, answered with who else is in it, and left`() = runBlocking {
        val database = seeded(hasTeam = true)
        val transport = answering(THREAD)
        val scope = CoroutineScope(Dispatchers.Default)
        val others = CompletableDeferred<List<ThreadPresence>>()
        val team = ConversationTeam(database, testClients(transport), scope)

        val here = scope.launch {
            team.hold(testAccountKey, "t1", ThreadPresence.READING) { others.complete(it) }
        }

        assertEquals(listOf("Grace"), withTimeout(WAIT) { others.await() }.map { it.name })
        assertTrue("\"presence\":\"reading\"" in transport.bodies().last())
        // The assignee comes with the answer, so the row knows it without a sync.
        assertEquals("7", database.threads().byUid(KEY)?.assigneeId)

        here.cancelAndJoin()

        withTimeout(WAIT) { while ("\"presence\":null" !in transport.bodies().last()) delay(10) }
    }

    @Test
    fun `an account nobody else works in is never asked about`() = runBlocking {
        val database = seeded(hasTeam = false)
        val transport = answering(THREAD)

        ConversationTeam(database, testClients(transport), this)
            .hold(testAccountKey, "t1", ThreadPresence.READING)

        assertEquals(emptyList(), transport.bodies())
    }

    @Test
    fun `giving a conversation away is kept`() = runBlocking {
        val database = seeded(hasTeam = true)
        val transport =
            answering(
                """["Thread/set",{"accountId":"$TEST_ACCOUNT_ID","updated":{"t1":null}},"c0"]"""
            )

        ConversationTeam(database, testClients(transport), this).assign(testAccountKey, "t1", "9")

        assertEquals("9", database.threads().byUid(KEY)?.assigneeId)
        assertTrue("\"assigneeId\":\"9\"" in transport.bodies().last())
    }

    @Test
    fun `a refused one goes back to whom it was`() = runBlocking {
        val database = seeded(hasTeam = true)
        database.threads().setAssignee(KEY, "7")
        val transport =
            answering(
                """["Thread/set",{"accountId":"$TEST_ACCOUNT_ID","notUpdated":{"t1":
                   {"type":"invalidProperties","description":"They cannot answer here."}}},"c0"]"""
            )

        val refused =
            assertFailsWith<IllegalStateException> {
                ConversationTeam(database, testClients(transport), this)
                    .assign(testAccountKey, "t1", "9")
            }

        assertEquals("They cannot answer here.", refused.message)
        assertEquals("7", database.threads().byUid(KEY)?.assigneeId)
    }

    @Test
    fun `the people survive the trip through the account row`() = runBlocking {
        val database = seeded(hasTeam = true)
        val account = database.accounts().byUid(testAccountKey)!!
        val stored = listOf(SharedMailboxCapability.Person("7", "Ada", true)).encodePeople()

        assertEquals(
            listOf(Teammate("7", "Ada", mayBeAssigned = true)),
            account.copy(peopleJson = stored).people(),
        )
        assertEquals(emptyList(), account.copy(peopleJson = "not json").people())
        assertNull(emptyList<SharedMailboxCapability.Person>().encodePeople())
    }

    private suspend fun seeded(hasTeam: Boolean): PlMailDatabase {
        val database = inMemoryDatabase()
        database.seedAccount()
        database.seedThread("t1")
        val account = database.accounts().byUid(testAccountKey)!!
        database.accounts().upsert(listOf(account.copy(hasTeam = hasTeam)))

        return database
    }

    private fun answering(response: String): RecordingTransport = RecordingTransport { request ->
        val body =
            if (request.url.endsWith("/.well-known/jmap")) TEST_SESSION
            else """{"sessionState":"s","methodResponses":[$response]}"""

        HttpResponse(200, mapOf("Content-Type" to "application/json"), body.encodeToByteArray())
    }

    private fun RecordingTransport.bodies(): List<String> =
        requests.toList().mapNotNull { it.body?.decodeToString() }

    private companion object {
        const val WAIT = 5_000L

        val KEY = StoreKey.objectKey(testAccountKey, "t1")

        val THREAD =
            """["Thread/set",{"accountId":"$TEST_ACCOUNT_ID","updated":{"t1":null}},"c0"],
               ["Thread/get",{"accountId":"$TEST_ACCOUNT_ID","state":"s","list":[
                 {"id":"t1","emailIds":[],"assigneeId":"7",
                  "presence":[{"userId":"8","name":"Grace","state":"replying"}]}]},"c1"]"""
    }
}
