package de.plmail.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import de.plmail.core.database.AccountEntity
import de.plmail.core.database.PlMailDatabase
import de.plmail.core.database.StoreKey
import de.plmail.core.datastore.CredentialStore
import de.plmail.core.datastore.KeyVault
import de.plmail.core.datastore.ServerConnection
import de.plmail.crypto.EncryptedMessages
import de.plmail.jmap.client.Credential
import de.plmail.jmap.client.DownloadingTransport
import de.plmail.jmap.client.HttpRequest
import de.plmail.jmap.client.HttpResponse
import de.plmail.jmap.client.JmapTransport
import de.plmail.jmap.client.KeyFingerprint
import de.plmail.jmap.client.ParsedAddress
import de.plmail.jmap.client.ResponseBody
import de.plmail.jmap.client.ServerAddress
import de.plmail.jmap.client.StreamingTransport
import de.plmail.jmap.mail.EmailAddress
import de.plmail.jmap.methods.RecipientKey
import de.plmail.jmap.methods.RecipientPublicKey
import de.plmail.jmap.protocol.AccountId
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Shared mailboxes with an encryption key of their own (#273).
 *
 * `keyring-member.json` is a test server's `Keyring/get` answer for somebody a browser handed the
 * key of `support@plmail.test` (account 5), and `sealed-as-mailbox.eml` a message encrypted to that
 * key and signed with it. Nothing in either was made by this app.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MailboxKeysTest {

    private lateinit var database: PlMailDatabase
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        database = inMemoryDatabase()
        runBlocking {
            database
                .accounts()
                .upsert(
                    listOf(OWN, DESK).map {
                        AccountEntity(
                            uid = StoreKey.account(TEST_SERVER, it),
                            serverId = TEST_SERVER,
                            accountId = it,
                            name = it,
                        )
                    }
                )
        }
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `a member's copy opens the mailbox's key, and only that opens its mail`() = runTest {
        val world = World(FakeServer())

        val desk = world.encryption.unlockedKeysFor(DESK)
        assertEquals(listOf(DESK_KEY), desk.addressKeys.map { it.fingerprint })

        val own = world.encryption.unlockedKeysFor(OWN)
        assertEquals(listOf(OWN_KEY), own.addressKeys.map { it.fingerprint })
    }

    @Test
    fun `the mailbox's mail is read, and a colleague's signature as the mailbox is valid`() =
        runTest {
            val opened =
                assertIs<DecryptionResult.Opened>(
                    World(FakeServer()).decryptor.open(DESK_ACCOUNT, "m-1", "support@plmail.test")
                )

            assertEquals("Desk 3961", opened.content.subject)
            assertEquals(SignatureState.VALID, opened.content.signature?.state)
        }

    @Test
    fun `the mailbox's key does not open mail in another account`() = runTest {
        val failed =
            assertIs<DecryptionResult.Failed>(
                World(FakeServer())
                    .decryptor
                    .open(StoreKey.account(TEST_SERVER, OWN), "m-1", "support@plmail.test")
            )

        assertEquals(DecryptionProblem.NOT_FOR_THESE_KEYS, failed.problem)
    }

    @Test
    fun `without a copy the reader is waiting, and reads as soon as one was handed over`() =
        runTest {
            val server = FakeServer(isHandedOver = false)
            val decryptor = World(server).decryptor

            val failed =
                assertIs<DecryptionResult.Failed>(decryptor.open(DESK_ACCOUNT, "m-1", null))
            assertEquals(DecryptionProblem.WAITING_FOR_KEY, failed.problem)

            server.isHandedOver = true
            assertIs<DecryptionResult.Opened>(decryptor.open(DESK_ACCOUNT, "m-1", null))
        }

    @Test
    fun `a device without any keys says that, not that a key is on its way`() = runTest {
        val world = World(FakeServer(isHandedOver = false), withKeys = false)

        val failed =
            assertIs<DecryptionResult.Failed>(world.decryptor.open(DESK_ACCOUNT, "m-1", null))
        assertEquals(DecryptionProblem.NO_KEYS_HERE, failed.problem)
    }

    @Test
    fun `the mailbox's mail is handed over decrypted where the mailbox keeps it`() = runTest {
        val server = FakeServer()

        assertEquals(1, World(server).keeper.keep())

        assertEquals(setOf("1"), server.stored)
        assertTrue("Subject: Desk 3961" in server.uploads.single().toString(Charsets.UTF_8))
    }

    @Test
    fun `mail from the mailbox is signed with its key, and the sent copy opens with it`() =
        runTest {
            val world = World(FakeServer())

            val sealed = world.seal()

            assertEquals(DESK_KEY, sealed.signer)
            assertTrue(DESK_KEY in sealed.fingerprints)
            assertFalse(OWN_KEY in sealed.fingerprints)
            val opened =
                EncryptedMessages.open(
                    sealed.raw,
                    world.encryption.unlockedKeysFor(DESK).addressKeys,
                )
            assertEquals("About the desk", opened.subject)
        }

    @Test
    fun `nothing is signed from the mailbox with the person's own key instead`() = runTest {
        val world = World(FakeServer(isHandedOver = false))

        val known = assertIs<RecipientKeys.Known>(world.recipientKeys())
        assertFalse(known.ownKey)
        assertTrue(known.isWaitingForKey)

        assertFailsWith<EncryptionRefused.NoMailboxKey> { world.seal() }
        assertFailsWith<EncryptionRefused.NoMailboxKey> { world.seal(encrypt = false) }
    }

    @Test
    fun `with the key handed over nobody is waiting`() = runTest {
        val known = assertIs<RecipientKeys.Known>(World(FakeServer()).recipientKeys())

        assertTrue(known.ownKey)
        assertFalse(known.isWaitingForKey)
    }

    @Test
    fun `mail that would be encrypted is held back while the key is missing`() {
        val waiting =
            RecipientKeys.Known(
                ownKey = false,
                isWaitingForKey = true,
                byAddress =
                    mapOf(
                        "grace@example.net" to
                            RecipientKey("grace@example.net", key = RecipientPublicKey("f")),
                        "nokey@example.net" to RecipientKey("nokey@example.net"),
                    ),
            )
        val grace = listOf("grace@example.net")
        val stranger = listOf("nokey@example.net")

        val auto = plan(EncryptionMode.AUTO, grace, waiting)
        assertTrue(auto.encrypt)
        assertEquals(EncryptionBlock.NoMailboxKey, auto.blocked)
        assertEquals(
            EncryptionBlock.NoMailboxKey,
            plan(EncryptionMode.ON, grace, waiting).blocked,
        )
        // Nobody to encrypt to, or switched off: it goes out as ordinary mail.
        assertNull(plan(EncryptionMode.AUTO, stranger, waiting).blocked)
        assertNull(plan(EncryptionMode.OFF, grace, waiting).blocked)
        assertFalse(plan(EncryptionMode.OFF, grace, waiting).sign)
        assertEquals(
            EncryptionBlock.NoMailboxKey,
            plan(EncryptionMode.OFF, grace, waiting, signing = EncryptionMode.ON).blocked,
        )
    }

    // ------------------------------------------------------------- fixtures

    private inner class World(server: FakeServer, withKeys: Boolean = true) {
        private val preferences = InMemoryPreferences()
        private val credentials = CredentialStore(preferences, PlainCipher)
        private val transports =
            object : TransportFactory {
                override fun create(
                    address: ServerAddress,
                    pinned: KeyFingerprint?,
                ): JmapTransport = server

                override fun createStreaming(
                    address: ServerAddress,
                    pinned: KeyFingerprint?,
                ): StreamingTransport = error("no stream is opened on this path")
            }
        private val clients = AccountClients(credentials, transports)
        val encryption = EncryptionRepository(clients, KeyVault(preferences, PlainCipher))
        val decryptor =
            MessageDecryptor(BlobStore(context, database, credentials, transports), encryption)
        val keeper = DecryptedMailKeeper(clients, encryption)
        private val sealing = OutgoingEncryption(clients, encryption)

        init {
            runBlocking {
                credentials.save(
                    ServerConnection(
                        address = (ServerAddress.parse(TEST_SERVER) as ParsedAddress.Valid).address,
                        credential = Credential.AppPassword("plmail_" + "a".repeat(64)),
                        username = "mailbox@e2e.test",
                    )
                )
                if (withKeys) assertEquals(UnlockResult.Unlocked, encryption.unlock(PASSWORD))
            }
        }

        suspend fun recipientKeys() =
            sealing.keysFor(DESK, "support@plmail.test", listOf("grace@example.net"), false)

        suspend fun seal(encrypt: Boolean = true) =
            sealing.seal(
                assertNotNull(clients.current()),
                AccountId(DESK),
                ComposeDraft(
                    accountKey = DESK_ACCOUNT,
                    identityId = "1",
                    to = listOf(EmailAddress(null, "grace@example.net")),
                    subject = "About the desk",
                    bodyHtml = "<p>It is <b>free</b>.</p>",
                ),
                SealAs("support@plmail.test", "Support", encrypt = encrypt),
                emptyList(),
            )
    }

    /** The person's own account and the desk's, which has a key of its own. */
    private class FakeServer(var isHandedOver: Boolean = true) : DownloadingTransport {
        val uploads = mutableListOf<ByteArray>()
        val stored = mutableSetOf<String>()

        override suspend fun send(request: HttpRequest): HttpResponse {
            val body = request.body?.decodeToString().orEmpty()
            val answer =
                when {
                    request.url.contains("well-known") -> session()
                    request.url.contains("/upload") -> {
                        uploads += request.body!!
                        """{"accountId":"$DESK","blobId":"G1","type":"message/rfc822","size":1}"""
                    }
                    "Keyring/get" in body ->
                        methods(
                            "Keyring/get",
                            """{"state":"s","notFound":[],"list":[${keyring()}]}""",
                        )
                    "ContactKey/get" in body ->
                        methods("ContactKey/get", """{"state":"s","notFound":[],"list":[]}""")
                    "ContactKey/lookup" in body -> {
                        assertTrue("\"accountId\":\"$DESK\"" in body)
                        methods("ContactKey/lookup", lookup())
                    }
                    "DecryptedMail/pending" in body -> {
                        // The person's own account keeps none; only the desk is asked about.
                        assertTrue("\"accountId\":\"$DESK\"" in body)
                        val ids = if ("1" in stored) "" else "\"1\""
                        methods("DecryptedMail/pending", """{"accountId":"$DESK","ids":[$ids]}""")
                    }
                    "DecryptedMail/store" in body -> {
                        stored += "1"
                        methods(
                            "DecryptedMail/store",
                            """{"accountId":"$DESK","stored":["1"],"notStored":{}}""",
                        )
                    }
                    "Email/get" in body ->
                        methods(
                            "Email/get",
                            """{"accountId":"$DESK","state":"s","notFound":[],"list":[{"id":"1","blobId":"m-1"}]}""",
                        )
                    else -> error("unexpected request: ${request.url} $body")
                }

            return HttpResponse(
                200,
                mapOf("Content-Type" to "application/json"),
                answer.encodeToByteArray(),
            )
        }

        override suspend fun <T> download(
            request: HttpRequest,
            receive: suspend (ResponseBody) -> T,
        ): T {
            val bytes = resource("sealed-as-mailbox.eml")
            return receive(
                ResponseBody(200, "message/rfc822", bytes.size.toLong(), bytes.inputStream())
            )
        }

        private fun keyring(): JsonObject {
            val whole = json("keyring-member.json")
            return if (isHandedOver) whole
            else JsonObject(whole + ("mailboxKeys" to JsonArray(emptyList())))
        }

        private fun lookup(): String {
            val grace = json("sender.json")
            val fingerprint = grace["fingerprint"]!!.jsonPrimitive.content.lowercase()
            return """{"recipients":[{"email":"grace@example.net","own":false,"key":{"fingerprint":"$fingerprint",
                "publicKey":${grace["publicKey"]},"pinned":false},"encrypt":"auto","sign":"auto"}],
                "sender":{"email":"support@plmail.test","fingerprint":"$DESK_KEY","smime":null,
                "keepsDecrypted":true,"mailbox":5}}"""
        }

        private fun methods(name: String, arguments: String) =
            """{"methodResponses":[["$name",$arguments,"c0"]],"sessionState":"s"}"""

        private fun session() =
            """
            {
              "capabilities": {
                "urn:ietf:params:jmap:core": {"maxSizeUpload": 50000000},
                "urn:ietf:params:jmap:mail": {},
                "urn:plmail:params:jmap:keys": {
                  "kdf": {"algorithm": "PBKDF2-SHA256", "wrapKeyInfo": "plmail/user-key-wrap"},
                  "purposes": {"userKey": "plmail/user-key", "addressKeyToken": "plmail/address-key-token",
                    "pairingTransfer": "plmail/pairing-transfer", "smimeKey": "plmail/smime-key",
                    "receivingKeyToken": "plmail/receiving-key-token"},
                  "decryptedMailAllowed": true, "maxDecryptedMailSize": 50331648, "maxContactKeyLookups": 50
                }
              },
              "accounts": {
                "$OWN": {"name": "mailbox@e2e.test", "accountCapabilities": {"urn:ietf:params:jmap:mail": {},
                  "urn:plmail:params:jmap:keys": {"keepsDecryptedMail": false, "mailboxKey": null}}},
                "$DESK": {"name": "support@plmail.test", "isPersonal": false, "accountCapabilities":
                  {"urn:ietf:params:jmap:mail": {}, "urn:plmail:params:jmap:keys": {"keepsDecryptedMail": true,
                   "mailboxKey": {"fingerprint": "$DESK_KEY", "held": $isHandedOver}}}}
              },
              "primaryAccounts": {"urn:ietf:params:jmap:mail": "$OWN"},
              "username": "mailbox@e2e.test",
              "apiUrl": "$TEST_SERVER/jmap/api",
              "downloadUrl": "$TEST_SERVER/jmap/download/{accountId}/{blobId}/{name}?type={type}",
              "uploadUrl": "$TEST_SERVER/jmap/upload/{accountId}/",
              "state": "s"
            }
            """
    }

    private companion object {
        const val OWN = "4"
        const val DESK = "5"
        val DESK_ACCOUNT = StoreKey.account(TEST_SERVER, DESK)
        const val PASSWORD = "smime@plmail.test"
        const val OWN_KEY = "fe2a9c6fbf5e33d075754a8d60b7ab0ed9926740"
        const val DESK_KEY = "fec2761b23385a552a0d8c41e3737cc330f12f00"

        fun resource(name: String): ByteArray =
            MailboxKeysTest::class.java.getResource("/e2e/$name")!!.readBytes()

        fun json(name: String): JsonObject =
            Json.parseToJsonElement(resource(name).decodeToString()).jsonObject
    }
}
