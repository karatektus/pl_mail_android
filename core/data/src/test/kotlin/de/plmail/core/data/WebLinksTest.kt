package de.plmail.core.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
        assertEquals("/account/7/edit", WebPages.account("7"))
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
}
