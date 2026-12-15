package de.plmail.core.data

import de.plmail.core.database.EmailEntity
import de.plmail.core.database.StoreKey
import de.plmail.jmap.client.HttpResponse
import de.plmail.jmap.mail.Email
import de.plmail.jmap.mail.ReactionChip
import de.plmail.jmap.protocol.EmailId
import de.plmail.jmap.testing.RecordingTransport
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Gmail reactions (#237, pl_mail#1151): what is kept of them, and sending one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReactionsTest {

    @Test
    fun `an email's reaction properties are read and kept on its row`() {
        val email =
            LENIENT.decodeFromString(
                Email.serializer(),
                """
                    {"id": "9", "reaction": null, "reactionTo": null, "canReact": true,
                     "reactions": [{"emoji": "👍", "count": 2, "people": ["Elena"], "mine": true}]}
                    """,
            )

        val row = email.toEntity(testAccountKey)

        assertTrue(row.canReact)
        assertEquals(null, row.reactionTo)
        assertEquals(
            listOf(ReactionChip("👍", 2, listOf("Elena"), mine = true)),
            ReactionChips.decode(row.reactionsJson),
        )
    }

    @Test
    fun `a reaction names the email it is drawn on`() {
        val row =
            Email(id = EmailId("10"), reaction = "❤️", reactionTo = EmailId("9"))
                .toEntity(testAccountKey)

        assertEquals("❤️", row.reaction)
        assertEquals("9", row.reactionTo)
        assertEquals(null, row.reactionsJson)
    }

    @Test
    fun `a broken stored value reads as no chips`() {
        assertEquals(emptyList(), ReactionChips.decode("not json"))
        assertEquals(emptyList(), ReactionChips.decode(null))
    }

    @Test
    fun `reacting sends the emoji and keeps the chips the server reads back`() = runTest {
        val database = inMemoryDatabase()
        database.seedAccount()
        database.emails().upsert(listOf(target()))
        val transport =
            scripted(
                """
                {"methodResponses": [
                  ["Email/react", {"accountId": "$TEST_ACCOUNT_ID", "emailId": "11",
                    "undoWindow": 8000, "newState": "s6"}, "c0"],
                  ["Email/get", {"accountId": "$TEST_ACCOUNT_ID", "state": "s6", "list": [
                    {"id": "9", "canReact": true,
                     "reactions": [{"emoji": "🎉", "count": 1, "people": [], "mine": true}]}
                  ]}, "c1"]
                ]}
                """
            )

        val outcome = Reactions(database, testClients(transport)).react(TARGET_UID, "🎉")

        assertEquals(ReactOutcome.Sent(EmailId("11"), 8000), outcome)
        val sent = transport.requests.last().body!!.decodeToString()
        assertTrue(sent.contains("urn:plmail:params:jmap:reactions"), sent)
        assertTrue(sent.contains("\"Email/react\""), sent)
        assertTrue(sent.contains("\"emoji\":\"🎉\""), sent)
        assertEquals(
            listOf(ReactionChip("🎉", 1, emptyList(), mine = true)),
            ReactionChips.decode(database.emails().byUid(TARGET_UID)?.reactionsJson),
        )
    }

    @Test
    fun `a refusal is said in the server's words`() = runTest {
        val database = inMemoryDatabase()
        database.seedAccount()
        database.emails().upsert(listOf(target()))
        val transport =
            scripted(
                """
                {"methodResponses": [
                  ["error", {"type": "forbidden", "reason": "mailingList",
                    "description": "Gmail does not show reactions on mailing lists."}, "c0"],
                  ["Email/get", {"accountId": "$TEST_ACCOUNT_ID", "state": "s5", "list": []}, "c1"]
                ]}
                """
            )

        val outcome = Reactions(database, testClients(transport)).react(TARGET_UID, "🎉")

        assertEquals(
            ReactOutcome.Refused("forbidden", "Gmail does not show reactions on mailing lists."),
            outcome,
        )
        assertEquals(false, (outcome as ReactOutcome.Refused).isNotAnEmoji)
    }

    /** A server without Undo answers no window, and then none is offered (#240). */
    @Test
    fun `without a window from the server there is nothing to undo`() = runTest {
        val database = inMemoryDatabase()
        database.seedAccount()
        database.emails().upsert(listOf(target()))
        val transport =
            scripted(
                """
                {"methodResponses": [
                  ["Email/react", {"accountId": "$TEST_ACCOUNT_ID", "emailId": "11",
                    "newState": "s6"}, "c0"],
                  ["Email/get", {"accountId": "$TEST_ACCOUNT_ID", "state": "s6", "list": []}, "c1"]
                ]}
                """
            )

        val outcome = Reactions(database, testClients(transport)).react(TARGET_UID, "🎉")

        assertEquals(ReactOutcome.Sent(null, 0), outcome)
    }

    @Test
    fun `undo takes the reaction back and the chip goes`() = runTest {
        val database = inMemoryDatabase()
        database.seedAccount()
        database.emails().upsert(listOf(target().copy(reactionsJson = MINE)))
        val transport =
            scripted(
                """
                {"methodResponses": [
                  ["Email/unreact", {"accountId": "$TEST_ACCOUNT_ID", "emailId": "11",
                    "newState": "s7"}, "c0"],
                  ["Email/get", {"accountId": "$TEST_ACCOUNT_ID", "state": "s7", "list": [
                    {"id": "9", "canReact": true, "reactions": []}
                  ]}, "c1"]
                ]}
                """
            )

        val outcome = Reactions(database, testClients(transport)).unreact(TARGET_UID, EmailId("11"))

        assertEquals(UnreactOutcome.Undone, outcome)
        val sent = transport.requests.last().body!!.decodeToString()
        assertTrue(sent.contains("\"Email/unreact\""), sent)
        assertTrue(sent.contains("\"emailId\":\"11\""), sent)
        assertEquals(null, database.emails().byUid(TARGET_UID)?.reactionsJson)
    }

    @Test
    fun `undo after the send is too late and the chip stays`() = runTest {
        val database = inMemoryDatabase()
        database.seedAccount()
        database.emails().upsert(listOf(target().copy(reactionsJson = MINE)))
        val transport =
            scripted(
                """
                {"methodResponses": [
                  ["error", {"type": "cannotUnsend",
                    "description": "The reaction has already been sent."}, "c0"],
                  ["Email/get", {"accountId": "$TEST_ACCOUNT_ID", "state": "s7", "list": []}, "c1"]
                ]}
                """
            )

        val outcome = Reactions(database, testClients(transport)).unreact(TARGET_UID, EmailId("11"))

        assertEquals(UnreactOutcome.TooLate, outcome)
        assertEquals(MINE, database.emails().byUid(TARGET_UID)?.reactionsJson)
    }

    private fun target() =
        EmailEntity(
            uid = TARGET_UID,
            accountKey = testAccountKey,
            emailId = "9",
            threadId = "t1",
            canReact = true,
        )

    private fun scripted(body: String): RecordingTransport = RecordingTransport { request ->
        val answer = if (request.url.contains("well-known")) SESSION else body
        HttpResponse(200, mapOf("Content-Type" to "application/json"), answer.encodeToByteArray())
    }

    private companion object {
        val LENIENT = Json { ignoreUnknownKeys = true }

        val TARGET_UID = StoreKey.objectKey(testAccountKey, "9")

        val MINE = ReactionChips.encode(listOf(ReactionChip("🎉", 1, emptyList(), mine = true)))

        val SESSION =
            """
            {
              "capabilities": {"urn:ietf:params:jmap:core": {}, "urn:ietf:params:jmap:mail": {},
                "urn:plmail:params:jmap:reactions": {"sendReactions": true}},
              "accounts": {"$TEST_ACCOUNT_ID": {"name": "someone@example.com"}},
              "username": "someone@example.com",
              "apiUrl": "$TEST_SERVER/jmap/api",
              "downloadUrl": "$TEST_SERVER/jmap/download",
              "uploadUrl": "$TEST_SERVER/jmap/upload"
            }
            """
    }
}
