package de.plmail.jmap.protocol

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * When the app offers to share a mailbox on the web (#226, pl_mail#1094): the person's own, holding
 * mail, not set up by an administrator, and a policy that allows it.
 */
class ShareOwnTest {

    @Test
    fun `an own mailbox is shareable when the policy allows it`() {
        assertTrue(session(policies = """{"mailboxes":{"shareOwn":true}}""").mayShareOwn(OWN))
    }

    /** `shareOwn` is true by default (pl_mail's PolicyKey::ShareOwnMailboxes). */
    @Test
    fun `a policy that says nothing about sharing allows it`() {
        assertTrue(session(policies = """{"mailboxes":{"add":"yes"}}""").mayShareOwn(OWN))
        assertTrue(session(policies = """{"features":{}}""").mayShareOwn(OWN))
    }

    @Test
    fun `a policy that forbids sharing hides it`() {
        assertFalse(session(policies = """{"mailboxes":{"shareOwn":false}}""").mayShareOwn(OWN))
    }

    /** The server refuses `/account/{id}/share` for a managed mailbox, whatever the policy. */
    @Test
    fun `a mailbox an administrator set up is not the person's to share`() {
        assertFalse(session(managed = true).mayShareOwn(OWN))
    }

    @Test
    fun `a mailbox shared with the person is not theirs to share`() {
        assertFalse(session().mayShareOwn(SHARED))
    }

    @Test
    fun `an account without mail, or one that does not exist, has nothing to share`() {
        assertFalse(session().mayShareOwn(LOCAL))
        assertFalse(session().mayShareOwn(AccountId("99")))
    }

    /** Shares already there can still be ended with the policy off, as on the web (#231). */
    @Test
    fun `an own mailbox already shared stays shareable with the policy off`() {
        val off = """{"mailboxes":{"shareOwn":false}}"""

        assertTrue(session(policies = off, shared = true).mayShareOwn(OWN))
        assertFalse(session(policies = off, shared = false).mayShareOwn(OWN))
        assertFalse(session(policies = off, shared = true, managed = true).mayShareOwn(OWN))
    }

    /** A server without the policies capability predates sharing; there is no menu to link to. */
    @Test
    fun `a server without policies offers no sharing`() {
        assertFalse(session(policies = null).mayShareOwn(OWN))
    }

    private fun session(
        policies: String? = """{"mailboxes":{"shareOwn":true}}""",
        managed: Boolean = false,
        shared: Boolean? = null,
    ): Session {
        val mail = obj("{}")

        return Session(
            capabilities = policies?.let { mapOf(Capability.POLICIES to obj(it)) }.orEmpty(),
            accounts =
                mapOf(
                    OWN.value to
                        Account(
                            name = "me@example.org",
                            accountCapabilities =
                                mapOf(
                                    Capability.MAIL to mail,
                                    Capability.ACCOUNT to
                                        obj(
                                            """{"color":"#123456","managed":$managed""" +
                                                shared?.let { ""","shared":$it""" }.orEmpty() +
                                                "}"
                                        ),
                                ),
                        ),
                    SHARED.value to
                        Account(
                            name = "info@example.org",
                            isPersonal = false,
                            accountCapabilities =
                                mapOf(
                                    Capability.MAIL to mail,
                                    Capability.ACCOUNT to obj("""{"managed":false}"""),
                                    Capability.SHARED_MAILBOX to obj("""{"organisation":true}"""),
                                ),
                        ),
                    LOCAL.value to Account(name = "Local"),
                ),
            apiUrl = "https://nas.local/jmap/api",
            downloadUrl = "https://nas.local/jmap/download",
            uploadUrl = "https://nas.local/jmap/upload",
        )
    }

    private fun obj(json: String) = Json.parseToJsonElement(json) as JsonObject

    private companion object {
        val OWN = AccountId("1")
        val SHARED = AccountId("2")
        val LOCAL = AccountId("local")
    }
}
