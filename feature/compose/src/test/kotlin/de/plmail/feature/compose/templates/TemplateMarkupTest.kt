package de.plmail.feature.compose.templates

import androidx.compose.ui.text.TextRange
import com.mohamedrejeb.richeditor.annotation.ExperimentalRichTextApi
import com.mohamedrejeb.richeditor.model.RichTextState
import de.plmail.jmap.methods.TemplateRendered
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The bodies here are the ones the v0.5.0 test stack answered (see core:jmap's
 * `template-render-*.json`), shortened only where the middle says nothing.
 */
@OptIn(ExperimentalRichTextApi::class)
class TemplateMarkupTest {

    private val open =
        TemplateRendered(
            subject = "Reminder: invoice from Nov 18, 2026",
            htmlBody =
                "<p>Hi <span data-pl-var=\"recipient.first_name\">First name</span>,</p>" +
                    "<p>Thanks,<br />Demo</p>",
            openVariables = listOf("recipient.first_name"),
        )

    @Test
    fun `an open variable becomes an editor chip`() {
        val insertion = TemplateMarkup.insertion(open)

        assertEquals(
            "<p>Hi <span data-trigger=\"pl-var\" data-id=\"recipient.first_name\">First name</span>,</p>" +
                "<p>Thanks,<br />Demo</p>",
            insertion.bodyHtml,
        )
        assertNull(insertion.signatureHtml)
        assertTrue(TemplateMarkup.hasOpen(insertion.bodyHtml, "Reminder"))
    }

    @Test
    fun `the chip survives the editor`() {
        val editor = RichTextState()
        editor.setHtml(TemplateMarkup.insertion(open).bodyHtml)

        assertEquals(
            TemplateMarkup.insertion(open).bodyHtml.replace("<br />", "<br>"),
            editor.toHtml(),
        )
        assertTrue(TemplateMarkup.hasOpen(editor.toHtml(), ""))
    }

    @Test
    fun `a signature comes out of the body, and a pinned one says so`() {
        val signed =
            TemplateMarkup.insertion(
                TemplateRendered(
                    htmlBody =
                        "<p>Best,<br />Demo</p><div class=\"pl-signature\" data-pl-signature>" +
                            "<p>Demo<br />Workshop Demo &amp; Sons</p></div>"
                )
            )

        assertEquals("<p>Best,<br />Demo</p>", signed.bodyHtml)
        assertEquals("<p>Demo<br />Workshop Demo &amp; Sons</p>", signed.signatureHtml)
        assertFalse(signed.isSignaturePinned)

        val pinned =
            TemplateMarkup.insertion(
                TemplateRendered(
                    htmlBody =
                        "<p>Hi</p><div class=\"pl-signature\" data-pl-signature " +
                            "data-pl-signature-pinned><p>Demo</p></div>"
                )
            )

        assertEquals("<p>Hi</p>", pinned.bodyHtml)
        assertEquals("<p>Demo</p>", pinned.signatureHtml)
        assertTrue(pinned.isSignaturePinned)
    }

    @Test
    fun `a recipient fills what it can and leaves the rest open`() {
        val body = TemplateMarkup.insertion(open).bodyHtml

        // A typed address has no name: nothing to fill, nothing changes.
        assertNull(TemplateMarkup.fill(body, TemplateMarkup.valuesFor(null, "dana@example.org")))

        val filled =
            TemplateMarkup.fill(
                body,
                TemplateMarkup.valuesFor("Whitfield, Dana", "dana@example.org"),
            )
        assertEquals("<p>Hi Dana,</p><p>Thanks,<br />Demo</p>", filled)
        assertFalse(TemplateMarkup.hasOpen(filled!!, ""))

        assertEquals(
            "<p>Hi R&amp;D,</p><p>Thanks,<br />Demo</p>",
            TemplateMarkup.fill(body, mapOf("recipient.first_name" to "R&D")),
            "a value is text, not markup",
        )
    }

    @Test
    fun `the subject fills the same way`() {
        val values = TemplateMarkup.valuesFor("Dana Whitfield", "dana@example.org")

        assertEquals(
            "For Dana Whitfield ({{recipient.unknown}})",
            TemplateMarkup.fillSubject("For {{recipient.name}} ({{recipient.unknown}})", values),
        )
        assertTrue(TemplateMarkup.hasOpen("", "Hi {{recipient.first_name}}"))
        assertEquals(
            "Hi {{recipient.first_name}}",
            TemplateMarkup.fillSubject(
                "Hi {{recipient.first_name}}",
                TemplateMarkup.valuesFor(null, "dana@example.org"),
            ),
        )
    }

    @Test
    fun `an open chip leaves as its words`() {
        assertEquals(
            "<p>Hi First name,</p>",
            TemplateMarkup.withoutChips(
                "<p>Hi <span data-trigger=\"pl-var\" data-id=\"recipient.first_name\">First name</span>,</p>"
            ),
        )
    }

    private val known = setOf("recipient.first_name", "sender.name", "signature", "date")

    @Test
    fun `stored variables become chips and come back as they were`() {
        // As Template/get answered it: `=` and `+` escaped inside the token.
        val stored =
            "<p>Hi {{recipient.first_name}}, by {{date|offset&#61;&#43;7d|format&#61;long}}." +
                " {{not a variable}}</p><p>{{signature}}</p>"

        val editorHtml = TemplateMarkup.storedToEditor(stored, known) { "[" + it + "]" }

        assertTrue("data-id=\"date|offset=+7d|format=long\"" in editorHtml)
        assertTrue("{{not a variable}}" in editorHtml, "unknown braces stay text")

        val editor = RichTextState()
        editor.setHtml(editorHtml)

        assertEquals(
            "<p>Hi {{recipient.first_name}}, by {{date|offset=+7d|format=long}}." +
                " {{not a variable}}</p><p>{{signature}}</p>",
            TemplateMarkup.editorToStored(editor.toHtml()),
        )
    }

    @Test
    fun `a pattern with quotes survives the attribute`() {
        val token = "date|format=pattern:EEEE, d 'of' MMMM"
        val editor = RichTextState()
        editor.setHtml("<p>${TemplateMarkup.chipFor(token, "Date")}</p>")

        assertEquals("<p>{{$token}}</p>", TemplateMarkup.editorToStored(editor.toHtml()))
    }

    @Test
    fun `a template goes below a line with writing on it`() {
        val editor = RichTextState()
        editor.setHtml("<p>Dear all</p>")
        editor.selection = TextRange(8)
        editor.insertHtmlAfterSelection("<p></p><p>One</p><p>Two</p>")

        assertEquals("<p>Dear all</p><p>One</p><p>Two</p>", editor.toHtml())
    }

    @Test
    fun `saving a message as a template keeps the signature and open variables as variables`() {
        assertEquals(
            "<p>Hi {{recipient.first_name}}</p><p>{{signature}}</p>",
            TemplateMarkup.asTemplateBody(
                "<p>Hi <span data-trigger=\"pl-var\" data-id=\"recipient.first_name\">First name</span></p>",
                hasSignature = true,
            ),
        )
        assertEquals("<p>x</p>", TemplateMarkup.asTemplateBody("<p>x</p>", hasSignature = false))
    }

    @Test
    fun `a body of tags and spaces is blank`() {
        assertTrue(TemplateMarkup.isBlank("<p></p><p>&nbsp;<br></p>"))
        assertFalse(TemplateMarkup.isBlank("<p>x</p>"))
    }
}
