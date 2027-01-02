package de.plmail.feature.compose

import com.mohamedrejeb.richeditor.model.RichTextState
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** #292: the writer's quotes and the web's indents survive the editor, which has no blockquote. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WriterQuotesTest {

    private val quote = "<blockquote data-pl-quote=\"1\" style=\"${WriterQuotes.QUOTE_STYLE}\">"

    private fun throughEditor(html: String): String {
        val state = RichTextState()
        state.setHtml(WriterQuotes.toEditor(html))
        return WriterQuotes.fromEditor(state.toHtml())
    }

    @Test
    fun `a quote from the web comes back out of the editor as a quote`() {
        val html = "<p>Above</p>$quote<p>One</p><p>Two</p></blockquote><p>Below</p>"

        assertEquals(html, throughEditor(html))
    }

    @Test
    fun `a list inside a quote stays inside it`() {
        val html = "$quote<ul><li>x</li><li>y</li></ul></blockquote>"

        assertEquals(html, throughEditor(html))
    }

    @Test
    fun `the web's indent is kept, and is not made a quote`() {
        val out =
            throughEditor(
                "<blockquote style=\"margin: 0 0 0 40px; border: none; padding: 0px;\"><p>In</p></blockquote>"
            )

        assertTrue(out.startsWith("<blockquote style=\"margin: 0 0 0 40px"), out)
        assertTrue(!out.contains("data-pl-quote"), out)
    }

    @Test
    fun `loose text in a quote becomes a quoted line`() {
        assertEquals("$quote<p>Loose</p></blockquote>", throughEditor("${quote}Loose</blockquote>"))
    }

    @Test
    fun `a list partly quoted is split where the quote starts`() {
        val editor = "<ul><li>a</li><li style=\"text-indent: 18.0px;\">b</li></ul>"

        assertEquals(
            "<ul><li>a</li></ul>$quote<ul><li>b</li></ul></blockquote>",
            WriterQuotes.fromEditor(editor),
        )
    }

    @Test
    fun `quoting lines in the editor writes a quote`() {
        val state = RichTextState()
        state.setHtml("<p>One</p><p>Two</p>")
        state.selection = androidx.compose.ui.text.TextRange(0, state.annotatedString.text.length)
        state.addParagraphStyle(WriterQuotes.QuoteStyle)

        assertEquals(
            "$quote<p>One</p><p>Two</p></blockquote>",
            WriterQuotes.fromEditor(state.toHtml()),
        )
        state.selection = androidx.compose.ui.text.TextRange(1)
        assertTrue(WriterQuotes.isQuoted(state))
    }

    @Test
    fun `a body without quotes passes through untouched`() {
        val html = "<p>Hi &amp; bye</p>"

        assertEquals(html, WriterQuotes.toEditor(html))
        assertEquals(html, WriterQuotes.fromEditor(html))
    }

    @Test
    fun `enter on an empty last quoted line leaves the quote`() {
        val state = RichTextState()
        val mark = "style=\"text-indent: 18.0px;\""
        state.setHtml("<p $mark>One</p><p $mark></p><p $mark></p>")
        state.selection = androidx.compose.ui.text.TextRange(state.annotatedString.text.length)

        WriterQuotes.leaveOnEmptyLine(state)

        val out = WriterQuotes.fromEditor(state.toHtml())
        assertTrue(out.startsWith("$quote<p>One</p></blockquote>"), out)
        assertEquals(1, Regex("<p").findAll(out).count(), out)
    }
}
