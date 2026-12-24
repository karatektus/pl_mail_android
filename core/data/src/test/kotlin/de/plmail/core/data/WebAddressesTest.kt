package de.plmail.core.data

import kotlin.system.measureTimeMillis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The cases of the web's `TextLinkifierTest`, so the two find the same addresses (#266). */
class WebAddressesTest {

    private fun found(text: String) = WebAddresses.find(text).map { it.text }

    @Test
    fun `http, https and a bare www are addresses, and nothing else is`() {
        assertEquals(listOf("https://example.org/a"), found("see https://example.org/a now"))
        assertEquals(listOf("http://example.org"), found("http://example.org"))
        assertEquals(emptyList(), found("javascript:alert(1)"))
        assertEquals(emptyList(), found("example.org, report.md"))
        assertEquals(emptyList(), found("https:// and www."))
        assertEquals(emptyList(), found("me@www.example.org"))
    }

    @Test
    fun `a bare www opens as https and is written as it was`() {
        assertEquals(
            listOf(WebAddress("www.example.org", "https://www.example.org", 4)),
            WebAddresses.find("see www.example.org now"),
        )
    }

    @Test
    fun `sentence punctuation stays outside`() {
        for (end in listOf(".", ",", ";", ":", "!", "?", "*", "?!", "...")) {
            assertEquals(listOf("https://example.org/a"), found("https://example.org/a$end"), end)
        }
    }

    @Test
    fun `a closing bracket stays outside unless the address opened it`() {
        assertEquals(listOf("https://example.org"), found("(https://example.org)"))
        assertEquals(listOf("https://example.org"), found("[https://example.org]."))
        assertEquals(
            listOf("https://example.org/Foo_(bar)"),
            found("https://example.org/Foo_(bar)"),
        )
        assertEquals(
            listOf("https://example.org/Foo_(bar)"),
            found("(https://example.org/Foo_(bar))"),
        )
    }

    @Test
    fun `quotes, an ellipsis, full-width punctuation and direction characters end it`() {
        for (end in
            listOf("\"x", "'", "’", "”", "…", "。次の文", "、", "（注）", "\u202Egpj.exe", "\u200Bx")) {
            assertEquals(listOf("https://example.org/a"), found("https://example.org/a$end"), end)
        }
    }

    @Test
    fun `an address ending in very many brackets is quick`() {
        val took = measureTimeMillis {
            assertEquals(
                listOf("https://example.org"),
                found("https://example.org" + ")".repeat(100_000)),
            )
        }

        assertTrue(took < 2_000, "took $took ms")
    }
}
