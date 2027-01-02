package de.plmail.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import de.plmail.core.database.IdentityEntity
import de.plmail.core.database.MailboxEntity
import de.plmail.core.database.PlMailDatabase
import de.plmail.core.database.StoreKey
import de.plmail.core.datastore.AccountPrefsStore
import de.plmail.core.datastore.CredentialStore
import de.plmail.core.datastore.SidebarPrefs
import de.plmail.jmap.protocol.Session
import de.plmail.jmap.testing.RecordingTransport
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A mailbox shared with the person: where it is listed and what they may do in it (#193). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SharedMailboxesTest {

    private lateinit var database: PlMailDatabase

    private val own = StoreKey.account(TEST_SERVER, "13")
    private val support = StoreKey.account(TEST_SERVER, "20")

    @Before
    fun open() {
        database = inMemoryDatabase()
    }

    @After
    fun close() {
        database.close()
    }

    @Test
    fun `the session's rights are what the account row carries`() = runTest {
        store(session(READ_ONLY))

        val mine = database.accounts().byUid(own)!!
        val theirs = database.accounts().byUid(support)!!

        assertFalse(mine.isShared)
        assertTrue(mine.allows(MailAction.Archive))
        assertTrue(theirs.isShared)
        assertFalse(theirs.wantsInboxTabs, "the tabs divide the person's own mail")
        assertFalse(theirs.allows(MailAction.Star(true)))
        assertFalse(theirs.allows(MailAction.Archive))
        assertEquals(
            SwipeAction.NONE,
            SwipeActions(toEnd = SwipeAction.ARCHIVE).within(theirs).toEnd,
        )
    }

    @Test
    fun `a member who may write but not sort marks mail and does not file it`() = runTest {
        store(session(ON_BEHALF))
        val theirs = database.accounts().byUid(support)!!

        assertTrue(theirs.allows(MailAction.MarkRead(true)))
        assertFalse(theirs.allows(MailAction.Trash))
        assertEquals(SharedAs.ON_BEHALF, SharedAs.of(theirs))
    }

    @Test
    fun `an action that is not allowed changes nothing, and the rest of a selection goes on`() =
        runTest {
            store(session(READ_ONLY))
            database.seedInbox(own)
            database.seedThread("mine", accountKey = own)
            database.seedThread("theirs", accountKey = support)
            val theirs = ActionTarget(support, "theirs")

            val refused = actions().apply(MailAction.Star(true), listOf(theirs))
            assertEquals("Support", assertIs<ActionOutcome.NotAllowed>(refused).mailbox)

            actions().apply(MailAction.Star(true), listOf(ActionTarget(own, "mine"), theirs))

            assertTrue(isStarred(own, "mine"))
            assertFalse(isStarred(support, "theirs"))
        }

    @Test
    fun `a shared mailbox has an inbox of its own, and is in the main one only when put there`() =
        runTest {
            store(session(ON_BEHALF))
            val inboxes = UnifiedInboxRepository(database, clients(), credentials())
            inboxes.store(
                TEST_SERVER,
                listOf(de.plmail.jmap.mail.UnifiedInbox("1", null, accountIds = listOf("13"))),
            )

            val (main, shared) = inboxes.navigable.first()
            assertEquals(setOf(own), main.accountKeys)
            assertEquals(setOf(support), shared.accountKeys)
            assertEquals("Support", shared.name)
            assertEquals(setOf(support), inboxes.accountsOf(TEST_SERVER, shared.id))

            database.accounts().setCombinedInbox(support, "1")
            assertEquals(setOf(own, support), inboxes.accountsOf(TEST_SERVER, "1"))
        }

    @Test
    fun `its folders are listed under it and not among the person's own`() = runTest {
        store(session(ON_BEHALF))
        folder(own, "1", "Sent", "sent")
        folder(support, "2", "Sent", "sent")
        folder(support, "3", "Invoices", null)
        val labels = LabelRepository(database, clients(), mail(), accounts())

        assertEquals(listOf("Sent"), labels.observeOwnLabels().first().map { it.name })

        val listed = labels.observeLabelsByAccount().first()!!.single()
        assertEquals("Support", listed.name)
        assertEquals(listOf("Sent", "Invoices"), listed.labels.map { it.name })
    }

    /** Having a mailbox shared with them took every label of their own out of the drawer. */
    @Test
    fun `the person's own labels stay in the drawer beside a shared mailbox`() = runTest {
        store(session(ON_BEHALF))
        folder(own, "1", "Sent", "sent")
        folder(own, "4", "Travel", null)
        folder(support, "3", "Invoices", null)
        val labels = LabelRepository(database, clients(), mail(), accounts())

        suspend fun drawer() =
            labels
                .observeOwnLabels()
                .first()
                .sidebarSections(SidebarPrefs())
                .withoutLabelsListedUnder(labels.observeAccountsListingLabels().first())
                .let { sections -> (sections.important + sections.other).map { it.name } }

        assertEquals(listOf("Sent", "Travel"), drawer())

        val account = database.accounts().byUid(own)!!
        database.accounts().upsert(listOf(account.copy(labelsByAccount = true)))
        assertEquals(listOf("Sent"), drawer(), "listed under its account instead")
    }

    /**
     * #293: since every mailbox owns its labels, two accounts' "Invoices" are two labels, and the
     * server's row is what makes them one line, in its colour and order, opening both.
     */
    @Test
    fun `the server's rows merge each account's label, and a hidden row is left out`() = runTest {
        store(session(ON_BEHALF))
        folder(own, "1", "Sent", "sent")
        folder(own, "5", "Invoices", null)
        folder(own, "6", "Bank", null)
        folder(support, "7", "Invoices", null)
        val labels = LabelRepository(database, clients(), mail(), accounts())

        LabelGroups(database, clients(), credentials())
            .store(
                TEST_SERVER,
                listOf(
                    row("invoices", "Invoices", "13" to "5", "20" to "7", color = "teal"),
                    row("bank", "Bank", "13" to "6", hidden = true),
                ),
            )

        val drawn = labels.observeOwnLabels().first()
        assertEquals(listOf("Sent", "Invoices"), drawn.map { it.name })

        val invoices = drawn.last()
        assertEquals("invoices", invoices.key)
        assertEquals("teal", invoices.color)
        assertEquals(setOf(own, support), invoices.bindings.map { it.accountKey }.toSet())
    }

    @Test
    fun `listed apart, each account's label of a row has a line with the account's name`() =
        runTest {
            store(session(ON_BEHALF))
            folder(own, "5", "Invoices", null)
            folder(support, "7", "Invoices", null)
            val account = database.accounts().byUid(own)!!
            database.accounts().upsert(listOf(account.copy(labelsApart = true)))
            val labels = LabelRepository(database, clients(), mail(), accounts())

            LabelGroups(database, clients(), credentials())
                .store(TEST_SERVER, listOf(row("invoices", "Invoices", "13" to "5", "20" to "7")))

            val drawn = labels.observeOwnLabels().first()
            assertEquals(2, drawn.size)
            assertEquals(setOf(own, support), drawn.map { it.account }.toSet())
            assertTrue(drawn.all { it.accountName != null && it.bindings.size == 1 })
        }

    /** A conversation's chips and lists name the row once it is one, not the label it had. */
    @Test
    fun `a label joining a row re-keys the conversations that carry it`() = runTest {
        store(session(ON_BEHALF))
        folder(own, "5", "Invoices", null)
        database
            .emails()
            .upsert(
                listOf(
                    de.plmail.core.database.EmailEntity(
                        uid = StoreKey.objectKey(own, "e1"),
                        accountKey = own,
                        emailId = "e1",
                        threadId = "t1",
                        mailboxIds = "5",
                    )
                )
            )
        database
            .threads()
            .upsert(
                listOf(
                    de.plmail.core.database.ThreadEntity(
                        uid = StoreKey.objectKey(own, "t1"),
                        accountKey = own,
                        threadId = "t1",
                        labelKeys = StoreKey.objectKey(own, "5"),
                    )
                )
            )

        LabelGroups(database, clients(), credentials())
            .store(TEST_SERVER, listOf(row("invoices", "Invoices", "13" to "5")))

        assertEquals(
            "invoices",
            database.threads().byUid(StoreKey.objectKey(own, "t1"))!!.labelKeys,
        )
    }

    @Test
    fun `an address of a read-only mailbox is not offered, one's own comes first`() = runTest {
        store(session(ON_BEHALF))
        identity(support, "support@example.org")
        identity(own, "me@example.org")

        val offered = offered()
        assertEquals(listOf("me@example.org", "support@example.org"), offered.map { it.email })
        assertEquals(listOf(null, SharedAs.ON_BEHALF), offered.map { it.sharedAs })

        store(session(READ_ONLY))
        assertEquals(listOf("me@example.org"), offered().map { it.email })
    }

    @Test
    fun `a share taken back is told, one put away is only gone`() = runTest {
        val mail = mail()
        mail.replaceAccounts(TEST_SERVER, session(ON_BEHALF))

        mail.replaceAccounts(TEST_SERVER, session(ON_BEHALF, isHidden = true))
        assertNull(database.accounts().byUid(support))
        assertEquals(emptyList(), mail.revoked.value)

        mail.replaceAccounts(TEST_SERVER, session(ON_BEHALF))
        mail.replaceAccounts(TEST_SERVER, session(null))
        assertEquals(listOf("Support"), mail.revoked.value)

        mail.revocationSeen("Support")
        assertEquals(emptyList(), mail.revoked.value)
    }

    @Test
    fun `a policy turns its feature off`() {
        val open = session(null)
        val closed = session(null, features = """{"templates":false,"ai":false,"labels":false}""")

        assertTrue(open.templates != null && open.ai != null)
        assertTrue(closed.templates == null && closed.ai == null)
        assertFalse(closed.allows("labels"))
        assertTrue(closed.allows("encryption"))
    }

    private suspend fun offered() =
        senders(database.identities().observeAll().first(), database.accounts().all())

    private suspend fun isStarred(account: String, thread: String) =
        database.threads().byUid(StoreKey.objectKey(account, thread))!!.isFlagged

    private suspend fun store(session: Session) {
        mail().replaceAccounts(TEST_SERVER, session)
    }

    private suspend fun folder(account: String, id: String, name: String, role: String?) =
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
                    )
                )
            )

    private suspend fun identity(account: String, email: String) =
        database
            .identities()
            .upsert(
                listOf(
                    IdentityEntity(
                        uid = StoreKey.objectKey(account, email),
                        accountKey = account,
                        identityId = email,
                        email = email,
                    )
                )
            )

    private fun row(
        id: String,
        name: String,
        vararg members: Pair<String, String>,
        color: String? = null,
        hidden: Boolean = false,
    ) =
        de.plmail.jmap.methods.LabelGroup(
            id = id,
            name = name,
            path = name,
            color = color,
            isHidden = hidden,
            mailboxes =
                members.map { (account, mailbox) ->
                    de.plmail.jmap.methods.LabelGroupMailbox(account, mailbox)
                },
        )

    private fun mail() = MailRepository(database)

    private suspend fun clients() = testClients(RecordingTransport { error("refused") })

    private fun credentials() = CredentialStore(InMemoryPreferences(), PlainCipher)

    private suspend fun accounts() =
        AccountsRepository(
            database,
            AccountPrefsStore(InMemoryPreferences()),
            clients(),
            credentials(),
        )

    private suspend fun actions() =
        MailActions(
            database = database,
            clients = clients(),
            mail = mail(),
            outbox = emptyOutbox(),
            context = ApplicationProvider.getApplicationContext<Context>(),
        )

    private fun session(
        rights: String?,
        isHidden: Boolean = false,
        features: String = "{}",
    ): Session =
        LENIENT.decodeFromString(
            """
                {"username":"me","apiUrl":"$TEST_SERVER/jmap/api","downloadUrl":"$TEST_SERVER/d",
                 "uploadUrl":"$TEST_SERVER/u","state":"s",
                 "capabilities":{
                   "urn:plmail:params:jmap:policies":{"features":$features},
                   "urn:plmail:params:jmap:templates":{},
                   "urn:plmail:params:jmap:ai":{}},
                 "accounts":{
                   "13":{"name":"me@example.org","isPersonal":true,
                     "accountCapabilities":{"urn:ietf:params:jmap:mail":{}}}
                   ${rights?.let {
                       ""","20":{"name":"Support","isPersonal":false,"accountCapabilities":{
                       "urn:ietf:params:jmap:mail":{},
                       "urn:plmail:params:jmap:account":{"managed":true,"hidden":$isHidden},
                       "urn:plmail:params:jmap:shared-mailbox":$it}}"""
                   }.orEmpty()}
                 },"primaryAccounts":{}}
                """
                .trimIndent()
        )

    private companion object {
        val LENIENT = Json { ignoreUnknownKeys = true }
        const val READ_ONLY =
            """{"mail":"read","send":"none","mayFlag":false,"mayDraft":false,"maySend":false}"""
        const val ON_BEHALF =
            """{"mail":"read","send":"on_behalf","mayFlag":true,"mayDraft":true,"maySend":true}"""
    }
}
