package de.plmail.jmap.mail

/**
 * The quoted original under a reply or forward, and finding it again in a saved draft.
 *
 * The composer keeps the quote beside the editor and joins it on at save, so the editor never
 * rewrites it. A reopened draft has to be taken apart the same way, or its quote goes into the
 * editor and is reformatted on the next save (#33). The quote is marked as the web marks it, `<div
 * data-quoted="1">`, around the attribution line and the original both (`ReplyDraftBuilder`), so a
 * draft started in one place is taken apart the same way in the other.
 */
object Quotes {

    private const val MARKER = "data-quoted"

    /** Wraps a quote in the web's marker. */
    fun block(html: String): String = if (html.isBlank()) html else "<div $MARKER=\"1\">$html</div>"

    /**
     * The body split into what was written above the quote and the quote itself, which is empty
     * when there is none.
     *
     * From the first marked element to the end of the body. Matched by the attribute rather than
     * the exact tag, because the server keeps the attribute and may spell it differently.
     */
    fun split(bodyHtml: String): Pair<String, String> {
        val start = OPEN_TAG.find(bodyHtml)?.range?.first ?: return bodyHtml to ""

        return bodyHtml.substring(0, start) to bodyHtml.substring(start)
    }

    /** Any element carrying the marker; `data-quote-wrapped` and the like are not it. */
    private val OPEN_TAG =
        Regex("""<[a-z][a-z0-9]*\b[^>]*\s$MARKER(?=[\s=>/])[^>]*>""", RegexOption.IGNORE_CASE)
}
