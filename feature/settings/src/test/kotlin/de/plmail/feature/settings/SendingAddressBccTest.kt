package de.plmail.feature.settings

import kotlin.test.Test
import kotlin.test.assertEquals

class SendingAddressBccTest {

    /** #931: the Bcc field takes a list however it was typed or pasted. */
    @Test
    fun `typed addresses are split, trimmed, lowercased and kept once`() {
        assertEquals(
            listOf("a@x.org", "b@y.org"),
            addressList(" A@x.org; b@y.org,\na@x.org  "),
        )
        assertEquals(emptyList(), addressList(" , "))
    }

    @Test
    fun `a signature's words are what the list shows`() {
        assertEquals(
            "Dana Whitfield & Co",
            signatureText("<p>Dana</p><p><b>Whitfield</b> &amp; Co</p>"),
        )
    }
}
