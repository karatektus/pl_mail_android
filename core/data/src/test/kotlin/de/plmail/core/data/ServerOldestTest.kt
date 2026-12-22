package de.plmail.core.data

import de.plmail.core.database.AccountEntity
import de.plmail.core.database.PlMailDatabase
import de.plmail.core.database.StoreKey
import de.plmail.core.datastore.AccountPrefsStore
import de.plmail.core.datastore.CredentialStore
import de.plmail.jmap.client.HttpResponse
import de.plmail.jmap.testing.RecordingTransport
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The accounts screen's time bar asks the server for each account's oldest message (#218).
 *
 * What is guarded is the shape of the question — oldest first, one message, its date by reference —
 * and that a server answering nothing leaves the account out rather than putting a wrong left end
 * on its bar.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ServerOldestTest {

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
    fun `the oldest message's date is the account's`() = runTest {
        database.seedAccount()
        val transport = answering("""[{"id":"e1","receivedAt":"2009-03-01T08:00:00Z"}]""")

        val oldest = repository(transport).serverOldest()

        assertEquals(
            mapOf(testAccountKey to Instant.parse("2009-03-01T08:00:00Z").toEpochMilli()),
            oldest,
        )

        val asked = transport.requests.last().body?.decodeToString().orEmpty()
        assertTrue(""""isAscending":true""" in asked, asked)
        assertTrue(""""limit":1""" in asked, asked)
        assertTrue(""""resultOf"""" in asked, asked)
    }

    @Test
    fun `an empty mailbox gets no date rather than a wrong one`() = runTest {
        database.seedAccount()

        assertEquals(emptyMap(), repository(answering("[]")).serverOldest())
    }

    /** Nine accounts are eighteen calls, which one request of sixteen refused to hold (#233). */
    @Test
    fun `more accounts than one request holds are asked in several`() = runTest {
        repeat(9) { database.accounts().upsert(listOf(account("a$it"))) }
        val transport = answering("[]")

        assertEquals(emptyMap(), repository(transport).serverOldest())

        val batches =
            transport.requests
                .mapNotNull { it.body?.decodeToString() }
                .map { body -> body.split("[\"Email/query\"").size - 1 }
        assertEquals(9, batches.sum())
        assertTrue(batches.all { it <= 8 }, "$batches")
    }

    private fun account(id: String) =
        AccountEntity(
            uid = StoreKey.account(TEST_SERVER, id),
            serverId = TEST_SERVER,
            accountId = id,
            name = id,
            isPersonal = true,
            isReadOnly = false,
            sortIndex = 0,
        )

    private suspend fun repository(transport: RecordingTransport): AccountsRepository =
        AccountsRepository(
            database,
            AccountPrefsStore(InMemoryPreferences()),
            testClients(transport),
            CredentialStore(InMemoryPreferences(), PlainCipher),
        )

    private fun answering(list: String) = RecordingTransport { request ->
        val body =
            if (request.url.endsWith("/.well-known/jmap")) TEST_SESSION
            else
                """
                {"sessionState":"s","methodResponses":[
                  ["Email/query",{"accountId":"$TEST_ACCOUNT_ID","queryState":"q","ids":["e1"],"position":0},"c0"],
                  ["Email/get",{"accountId":"$TEST_ACCOUNT_ID","state":"s","list":$list,"notFound":[]},"c1"]]}
                """

        HttpResponse(200, mapOf("Content-Type" to "application/json"), body.encodeToByteArray())
    }
}
