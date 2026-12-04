package de.plmail.core.data

import de.plmail.core.datastore.CredentialStore
import de.plmail.core.datastore.ServerConnection
import de.plmail.jmap.client.Credential
import de.plmail.jmap.client.HttpResponse
import de.plmail.jmap.client.ParsedAddress
import de.plmail.jmap.client.ServerAddress
import de.plmail.jmap.mail.EmailAddress
import de.plmail.jmap.mail.Identity
import de.plmail.jmap.methods.IdentityPatch
import de.plmail.jmap.protocol.IdentityId
import de.plmail.jmap.testing.RecordingTransport
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** #119: sending addresses, edited with `Identity/set`, and the Bcc an address adds. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SendingAddressesTest {

    @Test
    fun `a save sends only what changed and keeps what the server answered`() = runTest {
        val database = inMemoryDatabase()
        database.seedAccount()
        val transport =
            scripted(
                """
                {"methodResponses": [
                  ["Identity/set", {"accountId": "$TEST_ACCOUNT_ID", "newState": "2",
                    "updated": {"7": null}}, "c0"],
                  ["Identity/get", {"accountId": "$TEST_ACCOUNT_ID", "state": "2", "list": [
                    {"id": "7", "name": "Dana W.", "email": "dana@example.org",
                     "htmlSignature": "<p>Dana</p>", "mayDelete": true}
                  ]}, "c1"]
                ]}
                """
            )
        val addresses = SendingAddresses(database, clients(transport), MailRepository(database))

        addresses.update(testAccountKey, "7", IdentityPatch(name = "Dana W."))

        val sent = transport.requests.last().body!!.decodeToString()
        assertTrue(sent.contains("\"update\":{\"7\":{\"name\":\"Dana W.\"}}"), sent)
        assertTrue(!sent.contains("htmlSignature"), sent)

        val listed = addresses.of(testAccountKey).first().single()
        assertEquals("Dana W.", listed.name)
        assertTrue(listed.mayDelete)
    }

    @Test
    fun `a refusal is said in the server's words, and the list is still refreshed`() = runTest {
        val database = inMemoryDatabase()
        database.seedAccount()
        val transport =
            scripted(
                """
                {"methodResponses": [
                  ["Identity/set", {"accountId": "$TEST_ACCOUNT_ID", "newState": "1",
                    "notCreated": {"new": {"type": "invalidProperties",
                      "description": "\"a@b.c\" is already an identity on this account."}}}, "c0"],
                  ["Identity/get", {"accountId": "$TEST_ACCOUNT_ID", "state": "1", "list": [
                    {"id": "7", "email": "a@b.c"}
                  ]}, "c1"]
                ]}
                """
            )
        val addresses = SendingAddresses(database, clients(transport), MailRepository(database))

        val refused =
            assertFailsWith<SendingAddressRefused> {
                addresses.add(testAccountKey, de.plmail.jmap.methods.NewIdentity("a@b.c"))
            }

        assertEquals("\"a@b.c\" is already an identity on this account.", refused.message)
        assertEquals(listOf("a@b.c"), addresses.of(testAccountKey).first().map { it.email })
    }

    @Test
    fun `an identity's Bcc and whether it may go are kept with it`() {
        val entity =
            Identity(
                    id = IdentityId("7"),
                    email = "dana@example.org",
                    bcc = listOf(EmailAddress(email = "archive@example.org"), EmailAddress("x")),
                    mayDelete = true,
                    bccInherited = false,
                )
                .toEntity(testAccountKey)

        assertEquals("archive@example.org", entity.bcc)
        assertTrue(entity.mayDelete)
        assertEquals(false, entity.bccInherited)
    }

    @Test
    fun `changing From swaps the old address's Bcc for the new one's, and leaves typed ones`() {
        val home = identity("home", bcc = listOf("log@example.org"))
        val work = identity("work", bcc = listOf("boss@example.org"))
        val draft =
            ComposeDraft(accountKey = "a", identityId = "home")
                .switchingBcc(null, home)
                .copy(
                    bcc =
                        listOf(
                            EmailAddress(email = "log@example.org"),
                            EmailAddress(email = "me@x.org"),
                        )
                )

        val switched = draft.switchingBcc(home, work)

        assertEquals(listOf("me@x.org", "boss@example.org"), switched.bcc.map { it.email })
        // Nobody the mail already goes to is added (#692, as the web does).
        val toBoss = draft.copy(to = listOf(EmailAddress(email = "Boss@example.org")))
        assertEquals(listOf("me@x.org"), toBoss.switchingBcc(home, work).bcc.map { it.email })

        // And none for an address that names nobody.
        assertEquals(
            draft,
            draft.switchingBcc(home, identity("other").copy(bcc = listOf("log@example.org"))),
        )
    }

    private fun identity(id: String, bcc: List<String> = emptyList()) =
        SendIdentity("a", "Account", id, null, "$id@example.org", bcc = bcc)

    private fun clients(transport: RecordingTransport): AccountClients {
        val credentials = CredentialStore(InMemoryPreferences(), PlainCipher)
        kotlinx.coroutines.runBlocking {
            credentials.save(
                ServerConnection(
                    address = (ServerAddress.parse(TEST_SERVER) as ParsedAddress.Valid).address,
                    credential = Credential.AppPassword("plmail_" + "a".repeat(64)),
                    username = "someone@example.com",
                )
            )
        }
        return AccountClients(credentials, fixedTransports(transport))
    }

    private fun scripted(vararg bodies: String): RecordingTransport {
        var index = 0
        return RecordingTransport { request ->
            val body = if (request.url.contains("well-known")) SESSION else bodies[index++]
            HttpResponse(200, mapOf("Content-Type" to "application/json"), body.encodeToByteArray())
        }
    }

    private companion object {
        val SESSION =
            """
            {
              "capabilities": {"urn:ietf:params:jmap:core": {}, "urn:ietf:params:jmap:mail": {}},
              "accounts": {"$TEST_ACCOUNT_ID": {"name": "someone@example.com"}},
              "username": "someone@example.com",
              "apiUrl": "$TEST_SERVER/jmap/api",
              "downloadUrl": "$TEST_SERVER/jmap/download",
              "uploadUrl": "$TEST_SERVER/jmap/upload"
            }
            """
    }
}
