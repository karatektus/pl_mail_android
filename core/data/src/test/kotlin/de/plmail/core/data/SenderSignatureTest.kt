package de.plmail.core.data

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What each kind of mail signs with (#247), and an address typed at a catch-all domain (#246). */
class SenderSignatureTest {

    private val sales =
        SendIdentity(
            accountKey = "a",
            accountName = "Shop",
            identityId = "3",
            name = "Sales",
            email = "sales@shop.test",
            htmlSignature = "<p>Full</p>",
        )

    @Test
    fun `a reply signs with the reply signature, new mail with the full one`() {
        val short = sales.copy(replyHtmlSignature = "<p>S.</p>")

        assertEquals("<p>Full</p>", short.signatureFor(MailKind.NEW))
        assertEquals("<p>S.</p>", short.signatureFor(MailKind.REPLY))
        assertEquals("", short.signatureFor(MailKind.FORWARD))
    }

    @Test
    fun `an empty reply signature is none, a missing one the full one`() {
        assertEquals("", sales.copy(replyHtmlSignature = "").signatureFor(MailKind.REPLY))
        assertEquals("<p>Full</p>", sales.signatureFor(MailKind.REPLY))
    }

    @Test
    fun `a typed address carries the id the server spells it with`() {
        val typed = typedSender(" Yo ", "shop.test", sales)!!

        assertEquals("yo@shop.test", typed.email)
        assertEquals(
            "yo@shop.test",
            Base64.getUrlDecoder().decode(typed.identityId.removePrefix("addr-")).decodeToString(),
        )
        assertEquals("Sales", typed.name)
        assertNull(typedSender("  ", "shop.test", sales))
    }
}
