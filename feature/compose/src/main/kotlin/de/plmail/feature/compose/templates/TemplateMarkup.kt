package de.plmail.feature.compose.templates

import de.plmail.core.data.TemplateRecipientValues
import de.plmail.jmap.mail.Signatures
import de.plmail.jmap.methods.TemplateRendered

/**
 * A rendered template, made ready for the composer's editor.
 *
 * [bodyHtml] has no signature in it — the composer holds the sign-off beside the editor, not in it
 * — and its open recipient variables are editor chips. [signatureHtml] is the template's signature
 * when it brought one, and [isSignaturePinned] says the template named it, so changing From must
 * not swap it.
 */
data class TemplateInsertion(
    val bodyHtml: String,
    val subject: String?,
    val signatureHtml: String?,
    val isSignaturePinned: Boolean,
    val openVariables: List<String>,
)

/**
 * The HTML surgery templates need, kept apart from any screen so it can be tested on its own.
 *
 * Two kinds of chip live in the rich editor as its own token spans, `<span data-trigger="…"
 * data-id="…">Label</span>`, which it draws as a chip, keeps whole while the user types around it,
 * and writes back out unchanged:
 *
 * - **Open recipient variables** in a message ([OPEN_TRIGGER]). The server marks them `<span
 *   data-pl-var="…">`, which the editor would flatten to plain words; turned into tokens they stay
 *   findable until To gains somebody who can answer them.
 * - **Stored variables** in the template editor ([STORED_TRIGGER]), whose id is the variable as it
 *   is stored, `date|offset=+7d|format=long`, so writing the template back gives the server the
 *   same `{{…}}` it sent.
 */
object TemplateMarkup {

    const val OPEN_TRIGGER = "pl-var"
    const val STORED_TRIGGER = "pl-tpl"

    private const val SIGNATURE_OPEN = "<div class=\"pl-signature\" data-pl-signature>"
    private const val PINNED_OPEN =
        "<div class=\"pl-signature\" data-pl-signature data-pl-signature-pinned>"

    private val SERVER_MARKER = Regex("<span data-pl-var=\"([a-z_.]+)\">([^<]*)</span>")
    private val OPEN_CHIP =
        Regex("<span data-trigger=\"$OPEN_TRIGGER\" data-id=\"([a-z_.]+)\">([^<]*)</span>")
    private val STORED_CHIP =
        Regex("<span data-trigger=\"$STORED_TRIGGER\" data-id=\"([^\"]*)\">[^<]*</span>")
    private val SUBJECT_RECIPIENT = Regex("\\{\\{(recipient\\.[a-z_]+)\\}\\}")
    private val STORED_TOKEN = Regex("\\{\\{([^\\{\\}]+)\\}\\}")
    private val NUMERIC_ENTITY = Regex("&#(x?)([0-9a-fA-F]+);")

    /** Turns what `Template/render` answered into what the composer inserts. */
    fun insertion(rendered: TemplateRendered): TemplateInsertion {
        val pinned = PINNED_OPEN in rendered.htmlBody
        val normalised = rendered.htmlBody.replace(PINNED_OPEN, SIGNATURE_OPEN)
        val (body, signature) = Signatures.split(normalised)

        return TemplateInsertion(
            bodyHtml =
                SERVER_MARKER.replace(body) {
                    chip(OPEN_TRIGGER, it.groupValues[1], it.groupValues[2])
                },
            subject = rendered.subject,
            signatureHtml = signature,
            isSignaturePinned = signature != null && pinned,
            openVariables = rendered.openVariables,
        )
    }

    /** Whether a message still has an open recipient variable, in its body or its subject. */
    fun hasOpen(bodyHtml: String, subject: String): Boolean =
        OPEN_CHIP.containsMatchIn(bodyHtml) || SUBJECT_RECIPIENT.containsMatchIn(subject)

    /**
     * Fills the open chips [values] can answer, as plain text from then on; the rest stay open.
     * Answers null when nothing changed, so the caller can leave the editor alone.
     */
    fun fill(bodyHtml: String, values: Map<String, String>): String? {
        var changed = false
        val filled =
            OPEN_CHIP.replace(bodyHtml) { match ->
                val value = values[match.groupValues[1]].orEmpty()

                if (value.isEmpty()) {
                    match.value
                } else {
                    changed = true
                    value.escapedForHtml()
                }
            }

        return filled.takeIf { changed }
    }

    /** The subject with the recipient variables [values] can answer filled in. */
    fun fillSubject(subject: String, values: Map<String, String>): String =
        SUBJECT_RECIPIENT.replace(subject) { match ->
            values[match.groupValues[1]].orEmpty().ifEmpty { match.value }
        }

    /** The values for the first To address, by the rule the server uses. */
    fun valuesFor(name: String?, email: String): Map<String, String> =
        TemplateRecipientValues.of(name, email)

    /**
     * A message's HTML as it leaves the app: an open chip becomes its words.
     *
     * That is what the web sends too when somebody sends past the question — "Hi First name," — and
     * the composer asks before it lets that happen. The token attributes are the editor's, and mean
     * nothing to anybody reading the mail.
     */
    fun withoutChips(bodyHtml: String): String = OPEN_CHIP.replace(bodyHtml) { it.groupValues[2] }

    /**
     * A stored template body for the template editor: each `{{variable}}` the server knows becomes
     * a chip named by [label]; anything else in braces is ordinary text, as it is on the server.
     *
     * The server escapes `=` and `+` inside a stored variable (`{{date|offset&#61;&#43;7d}}`), so
     * the token is unescaped before it is read.
     */
    fun storedToEditor(htmlBody: String, known: Set<String>, label: (String) -> String): String =
        STORED_TOKEN.replace(htmlBody) { match ->
            val token = match.groupValues[1].unescapedEntities()
            val name = token.substringBefore('|').trim()

            if (name in known) chip(STORED_TRIGGER, token, label(token)) else match.value
        }

    /** The template editor's HTML as it is stored: each chip back to its `{{variable}}`. */
    fun editorToStored(html: String): String =
        STORED_CHIP.replace(html) { "{{" + it.groupValues[1].unescapedAttribute() + "}}" }

    /** A subject as the template editor shows it — the stored text, tokens and all. */
    fun chipFor(token: String, label: String): String = chip(STORED_TRIGGER, token, label)

    /**
     * A message turned back into a template, for "Save this message as a template".
     *
     * The body is what the editor holds — the quote is kept beside it, not in it, so it is already
     * left out — a signature becomes the `{{signature}}` variable rather than today's text, and a
     * variable still open goes back to being its token, as on the web.
     */
    fun asTemplateBody(editorHtml: String, hasSignature: Boolean): String {
        val body = OPEN_CHIP.replace(editorHtml) { "{{" + it.groupValues[1] + "}}" }

        return if (hasSignature) "$body<p>{{signature}}</p>" else body
    }

    /** Whether [html] holds no words at all — tags, spaces and line breaks only. */
    fun isBlank(html: String): Boolean =
        html.replace(Regex("<[^>]+>"), "").replace("&nbsp;", " ").isBlank()

    private fun chip(trigger: String, id: String, label: String): String =
        "<span data-trigger=\"$trigger\" data-id=\"${id.escapedForAttribute()}\">" +
            "${label.escapedForHtml()}</span>"

    private fun String.escapedForHtml(): String =
        replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun String.escapedForAttribute(): String = escapedForHtml().replace("\"", "&quot;")

    private fun String.unescapedAttribute(): String =
        replace("&quot;", "\"")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .unescapedEntities()
            .replace("&amp;", "&")

    private fun String.unescapedEntities(): String =
        NUMERIC_ENTITY.replace(this) { match ->
                val radix = if (match.groupValues[1].isEmpty()) 10 else 16
                match.groupValues[2].toIntOrNull(radix)?.let { String(Character.toChars(it)) }
                    ?: match.value
            }
            .replace("&quot;", "\"")
            .replace("&#34;", "\"")
}
