package de.plmail.jmap.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * A shared mailbox's entry in the Session (#225), in the shapes pl_mail's `SessionBuilder` sends: a
 * personal mailbox with its owner, and an organisation mailbox (pl_mail#1092) with none.
 */
class SharedMailboxCapabilityTest {

    @Test
    fun `an organisation mailbox has no owner, and says so`() {
        val shared =
            parse(
                """{"organisation":true,"owner":null,"mail":"organize","send":"as","manage":true,
                "mayFlag":true,"mayDraft":true,"maySend":true,"addresses":[],"people":[]}"""
            )

        assertTrue(shared.isOrganisation)
        assertNull(shared.owner)
        assertTrue(shared.manage)
        assertEquals("organize", shared.mail)
        assertEquals(SharedMailboxCapability.Ownership.Organisation, shared.ownership)
    }

    @Test
    fun `a personal mailbox names its owner`() {
        val shared =
            parse(
                """{"organisation":false,"owner":{"id":"7","name":"Ada Lovelace",
                "email":"ada@example.org"},"mail":"read","manage":false}"""
            )

        assertFalse(shared.isOrganisation)
        assertEquals(
            SharedMailboxCapability.Owner("7", "Ada Lovelace", "ada@example.org"),
            shared.owner,
        )
        assertEquals(SharedMailboxCapability.Ownership.Person("Ada Lovelace"), shared.ownership)
        assertFalse(shared.manage)
    }

    /** The server names an owner by their address when they have no name; so does the app. */
    @Test
    fun `an owner without a name is named by their address`() {
        val shared = parse("""{"owner":{"id":"7","name":"  ","email":"ada@example.org"}}""")

        assertEquals(SharedMailboxCapability.Ownership.Person("ada@example.org"), shared.ownership)
    }

    /** Never a blank name: an owner with nothing to call them by is no owner. */
    @Test
    fun `a null owner without the organisation flag is shared, not blank`() {
        assertEquals(
            SharedMailboxCapability.Ownership.Unnamed,
            parse("""{"owner":null}""").ownership,
        )
        assertEquals(
            SharedMailboxCapability.Ownership.Unnamed,
            parse("""{"owner":{"id":"7","name":"","email":""}}""").ownership,
        )
        assertEquals(SharedMailboxCapability.Ownership.Unnamed, parse("{}").ownership)
    }

    @Test
    fun `everyone on the mailbox is named, and who can be given a conversation`() {
        val shared =
            parse(
                """{"people":[{"id":"7","name":"Ada","mayBeAssigned":true},
                {"id":"8","name":"Grace","mayBeAssigned":false}]}"""
            )

        assertEquals(
            listOf(
                SharedMailboxCapability.Person("7", "Ada", true),
                SharedMailboxCapability.Person("8", "Grace", false),
            ),
            shared.people,
        )
    }

    /** A server that sends something unexpected gets a mailbox drawn as shared, not a crash. */
    @Test
    fun `malformed values fall back rather than throw`() {
        val shared = parse("""{"organisation":"yes","owner":"Ada","mail":7,"manage":null}""")

        assertFalse(shared.isOrganisation)
        assertNull(shared.owner)
        assertNull(shared.mail)
        assertFalse(shared.manage)
        assertEquals(SharedMailboxCapability.Ownership.Unnamed, shared.ownership)
    }

    @Test
    fun `the session answers only for accounts that are shared`() {
        val capability = Json.parseToJsonElement("""{"organisation":true,"owner":null}""")
        val session =
            Session(
                accounts =
                    mapOf(
                        "1" to Account(name = "me@example.org"),
                        "2" to
                            Account(
                                name = "info@example.org",
                                isPersonal = false,
                                accountCapabilities =
                                    mapOf(Capability.SHARED_MAILBOX to capability as JsonObject),
                            ),
                    ),
                apiUrl = "https://nas.local/jmap/api",
                downloadUrl = "https://nas.local/jmap/download",
                uploadUrl = "https://nas.local/jmap/upload",
            )

        assertNull(session.sharedMailbox(AccountId("1")), "one's own account")
        assertTrue(session.sharedMailbox(AccountId("2"))!!.isOrganisation)
        assertNull(session.sharedMailbox(AccountId("3")), "no such account")
    }

    private fun parse(json: String): SharedMailboxCapability =
        SharedMailboxCapability.from(Json.parseToJsonElement(json) as JsonObject)
}
