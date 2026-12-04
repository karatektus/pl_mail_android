package de.plmail.jmap.methods

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** #57: a sender is matched as the server matches it (pl_mail#934), and what `/set` sends. */
class TrustedImageSenderTest {

    @Test
    fun `an address matches itself in any case`() {
        val entry = TrustedImageSender(address = "news@shop.example")

        assertTrue(entry.trusts("News@Shop.Example"))
        assertFalse(entry.trusts("other@shop.example"))
    }

    @Test
    fun `a domain matches every sender there and no subdomain`() {
        val entry = TrustedImageSender(address = "*@shop.example", kind = TrustedImageSender.DOMAIN)

        assertTrue(entry.trusts("anyone@shop.example"))
        assertFalse(entry.trusts("anyone@mail.shop.example"))
    }

    @Test
    fun `a pattern's star matches anything and the rest is literal`() {
        val entry =
            TrustedImageSender(address = "alerts*@bank.example", kind = TrustedImageSender.PATTERN)

        assertTrue(entry.trusts("alerts@bank.example"))
        assertTrue(entry.trusts("alerts-card@bank.example"))
        assertFalse(entry.trusts("alerts@bankxexample"))
        assertFalse(entry.trusts("news@bank.example"))
    }

    @Test
    fun `trusting creates and stop-showing distrusts`() {
        val trust = TrustedImageSenderSet(trust = listOf("a@b.example")).arguments()
        val distrust = TrustedImageSenderSet(distrust = listOf("a@b.example")).arguments()

        assertEquals(
            "a@b.example",
            trust["create"]!!.jsonObject["t0"]!!.jsonObject["address"]!!.jsonPrimitive.content,
        )
        assertFalse("accountId" in trust)
        assertEquals("a@b.example", distrust["distrust"]!!.jsonArray.single().jsonPrimitive.content)
        assertFalse("create" in distrust)
    }

    @Test
    fun `the list decodes with its kinds`() {
        val result =
            TrustedImageSenderGet()
                .decode(
                    Json { ignoreUnknownKeys = true },
                    Json.parseToJsonElement(
                            """{"state":"s","list":[{"id":"1","address":"*@x.org","kind":"domain"}],"notFound":[]}"""
                        )
                        .jsonObject,
                )

        assertEquals(TrustedImageSender.DOMAIN, result.list.single().kind)
    }
}
