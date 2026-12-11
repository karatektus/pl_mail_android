package de.plmail.core.data

import de.plmail.jmap.protocol.SharedMailboxCapability
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The pages the app sends people to for what it cannot do itself, and which server warnings are
 * loud enough to sit over the mail list.
 *
 * The paths are the web app's routes, so a typo here is a 404 in the browser that no other test
 * would notice.
 */
class WebLinksTest {

    @Test
    fun `paths match the web app's routes`() {
        assertEquals("/settings/filters", WebPages.FILTERS)
        assertEquals("/settings/health", WebPages.HEALTH)
        assertEquals("/settings/accounts", WebPages.ACCOUNTS)
        assertEquals("/settings/accounts?share=7", WebPages.share("7"))
    }

    /** A server too old to send a severity has only ever flagged the serious cases. */
    @Test
    fun `critical and unspecified warnings interrupt, the rest wait on the accounts screen`() {
        fun attention(severity: String?) =
            AccountAttention("k", "1", "a@b", "account_reconnect", severity)

        assertTrue(attention("critical").interrupts)
        assertTrue(attention(null).interrupts)
        assertFalse(attention("warning").interrupts)
        assertFalse(attention("notice").interrupts)
    }

    /**
     * #225: a reconnect is offered only where this person can make it. Their own account on the
     * health page; an organisation mailbox they manage on the accounts list (pl_mail#1093); for
     * everything else, nowhere: the banner names who has to instead.
     */
    @Test
    fun `reconnect is offered only where this person can repair the account`() {
        val organisation = SharedMailboxCapability(isOrganisation = true, manage = true)
        val reconnect = "account_reconnect"

        assertEquals(WebPages.HEALTH, WebPages.repair(null, reconnect), "their own")
        assertEquals(WebPages.ACCOUNTS, WebPages.repair(organisation, reconnect), "they manage it")
        assertEquals(WebPages.ACCOUNTS, WebPages.repair(organisation, null))
        assertNull(
            WebPages.repair(organisation.copy(manage = false), reconnect),
            "a member without Manage",
        )
        assertNull(
            WebPages.repair(organisation, "account_organisation_sign_in_refused"),
            "an organisation sign-in is the administrators' to fix",
        )
        assertNull(
            WebPages.repair(
                SharedMailboxCapability(
                    owner = SharedMailboxCapability.Owner("7", "Ada", "ada@example.org"),
                    manage = true,
                ),
                reconnect,
            ),
            "a personal mailbox is its owner's to sign in again, Manage or not",
        )
    }

    @Test
    fun `the banner and the accounts screen agree on where the repair is`() {
        val member = SharedMailboxCapability(isOrganisation = true, manage = false)

        assertEquals(
            WebPages.HEALTH,
            AccountAttention("k", "1", "a@b", "account_reconnect", "critical").repairPage,
        )
        assertNull(
            AccountAttention("k", "1", "a@b", "account_reconnect", "critical", member).repairPage
        )
        assertNull(
            AccountSummary("k", "1", "a@b", "s", null, null, true, 0, null, shared = member)
                .repairPage
        )
        assertEquals(
            WebPages.HEALTH,
            AccountSummary("k", "1", "a@b", "s", null, null, true, 0, null).repairPage,
        )
    }
}
