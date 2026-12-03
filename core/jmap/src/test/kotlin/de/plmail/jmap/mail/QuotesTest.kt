package de.plmail.jmap.mail

import kotlin.test.Test
import kotlin.test.assertEquals

/** #33: a reopened draft is taken apart at the quote, as the web marks it. */
class QuotesTest {

    @Test
    fun `a quote comes off from its marker to the end`() {
        val quote =
            "<div data-quoted=\"1\"><p>On Monday, Ada wrote:</p><blockquote>Hi</blockquote></div>"

        assertEquals("<p>Mine</p>" to quote, Quotes.split("<p>Mine</p>$quote"))
    }

    @Test
    fun `the marker is found however the server spells it`() {
        val body = "<p>Mine</p><div style=\"color:#555\" data-quoted=\"\">Theirs</div>"

        assertEquals("<p>Mine</p>", Quotes.split(body).first)
    }

    @Test
    fun `a similar attribute is not the marker`() {
        val body = "<p>Mine</p><div data-quote-wrapped>Not a quote</div>"

        assertEquals(body to "", Quotes.split(body))
    }

    @Test
    fun `what the composer marks is what it finds again`() {
        val quote = Quotes.block("<p>Ada wrote:</p><blockquote>Hi</blockquote>")

        assertEquals("<p>Mine</p>" to quote, Quotes.split("<p>Mine</p>$quote"))
    }

    /** The quote first, so a signature inside the quoted mail is not taken for this draft's. */
    @Test
    fun `a signature inside the quote is left in the quote`() {
        val quote = Quotes.block("<blockquote><div data-pl-signature>Theirs</div></blockquote>")
        val (above, quoted) = Quotes.split("<p>Mine</p>$quote")

        assertEquals("<p>Mine</p>" to null, Signatures.split(above))
        assertEquals(quote, quoted)
    }
}
