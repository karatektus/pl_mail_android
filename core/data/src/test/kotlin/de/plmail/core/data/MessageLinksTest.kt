package de.plmail.core.data

import kotlin.system.measureTimeMillis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The cases of the web's `BareAddressLinkerTest` (#266). */
class MessageLinksTest {

    private fun a(address: String) = "<a href=\"$address\">$address</a>"

    @Test
    fun `an address only written out becomes a link`() {
        assertEquals(
            "<p><span>Unsubscribe (${a("https://example.org/u/1a2b/jane@example.org")})</span></p>",
            MessageLinks.link(
                "<p><span>Unsubscribe (https://example.org/u/1a2b/jane&#64;example.org)</span></p>"
            ),
        )
        assertEquals(
            "<p>Café: ${a("https://example.org/a")}, ${a("http://example.org/b")}.</p>",
            MessageLinks.link("<p>Café: https://example.org/a, http://example.org/b.</p>"),
        )
        assertEquals(
            "<p>${a("https://example.org/?a=1&amp;b=2")}</p>",
            MessageLinks.link("<p>https://example.org/?a=1&amp;b=2</p>"),
        )
        assertEquals(
            "<p><a href=\"https://www.example.org\">www.example.org</a></p>",
            MessageLinks.link("<p>www.example.org</p>"),
        )
        assertEquals(
            "<p>${a("https://example.org")}<br>Jane</p>",
            MessageLinks.link("<p>https://example.org<br>Jane</p>"),
        )
        assertEquals(
            "<p><b>${a("https://example.org")}</b>.</p>",
            MessageLinks.link("<p><b>https://example.org</b>.</p>"),
        )
    }

    @Test
    fun `everything else is passed through as it was`() {
        for (html in
            listOf(
                "<p><a href=\"https://example.org/x\"><b>https://example.org</b></a></p>",
                "<p><img src=\"https://example.org/a.png\">Hello</p>",
                "<p>javascript:alert(1)//www</p>",
                "<p>example.org and report.md</p>",
                "<p>https://example.org/unsub/<wbr>1a2b</p>",
                "<p><span>https://example.org/unsub/</span><span>1a2b</span></p>",
                "<style>a { background: url(https://example.org/a.png) }</style><p>Hi</p>",
            )) {
            assertSame(html, MessageLinks.link(html), html)
        }
    }

    @Test
    fun `plain text keeps its lines and its escaping`() {
        assertEquals(
            "<pre>1 &lt; 2\n${a("https://example.org")}\n\n  bye</pre>",
            MessageLinks.link(DecryptedHtml.fromText("1 < 2\nhttps://example.org\n\n  bye")),
        )
    }

    @Test
    fun `text beside an address cannot become markup`() {
        assertEquals(
            "<p>&lt;script&gt;${a("https://example.org")}&lt;/script&gt;</p>",
            MessageLinks.link("<p>&lt;script&gt;https://example.org&lt;/script&gt;</p>"),
        )
    }

    @Test
    fun `a second pass changes nothing`() {
        val once = MessageLinks.link("<p>(https://example.org)</p>")

        assertEquals(once, MessageLinks.link(once))
    }

    @Test
    fun `mail built to be slow is not`() {
        val hostile =
            listOf(
                "<p>https://example.org" + ")".repeat(100_000) + "</p>",
                "<p>" + "https://example.org<br>".repeat(20_000) + "</p>",
                "<p>" + "https://example.org<b></b>".repeat(20_000) + "</p>",
                "<".repeat(100_000) + "www.",
                ">".repeat(100_000) + "<b>www.",
                "<b>https://example.org".repeat(20_000),
            )

        for (html in hostile) {
            val took = measureTimeMillis { MessageLinks.link(html) }

            assertTrue(took < 3_000, "${html.take(40)}: $took ms")
        }
    }
}
