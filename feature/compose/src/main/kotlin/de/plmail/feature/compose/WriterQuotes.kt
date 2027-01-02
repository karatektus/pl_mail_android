package de.plmail.feature.compose

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.mohamedrejeb.richeditor.model.RichTextState
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * The writer's own quotes and indents, between the message's HTML and the editor (#292).
 *
 * The web's Quote button (pl_mail#1386) writes `<blockquote data-pl-quote="1">` with the bar
 * inline, and its Indent the blockquote Chromium writes, with `margin: 0 0 0 40px`. The editor has
 * no blockquote: it reads one as plain paragraphs and writes them back unmarked, so before this a
 * draft started on the web lost its quotes here on the next save.
 *
 * What the editor does keep per paragraph is its `text-indent`, in both directions. So each kind is
 * carried as a text indent of its own, [QUOTE] or [INDENT], on every paragraph and list item inside
 * it, and turned back into the blockquote on the way out. Neither number is one the editor writes
 * for anything else.
 *
 * The answered message is not touched: it is kept out of the editor whole (`Quotes.split`), and a
 * writer's quote is their text like any other line, for the "no text" warning too.
 */
internal object WriterQuotes {

    /** The editor's mark for a line of the writer's quote. */
    val QUOTE: TextUnit = 18.sp

    /** The editor's mark for a line of an indent the web made. */
    val INDENT: TextUnit = 40.sp

    /** The paragraph style that marks a quoted line. */
    val QuoteStyle = ParagraphStyle(textIndent = TextIndent(QUOTE, QUOTE))

    /** What the recipient sees: the bar is inline, because their client has none of our CSS. */
    const val QUOTE_STYLE = "border-left:3px solid #ccc;margin:0.5em 0;padding-left:0.75em"

    private const val INDENT_STYLE = "margin: 0 0 0 40px; border: none; padding: 0px;"

    private const val BLOCKS = "p, li, h1, h2, h3, h4, h5, h6, div"

    private const val ZERO = 0f

    /** The message's HTML as the editor is given it: each writer's blockquote as marked lines. */
    fun toEditor(html: String): String {
        if (!html.contains("<blockquote", ignoreCase = true)) return html

        val document = parse(html)
        val body = document.body()
        var changed = false

        // Innermost first, so a quote inside an indent keeps the quote's mark.
        body.select("blockquote").reversed().forEach { quote ->
            val mark =
                when {
                    quote.hasAttr("data-pl-quote") -> QUOTE
                    isIndent(quote) -> INDENT
                    else -> return@forEach
                }

            markLines(quote, mark)
            quote.unwrap()
            changed = true
        }

        if (!changed) return html

        // The editor reads a paragraph's text indent into every paragraph after it that names
        // none, so the line under a quote would join it. An explicit zero stops that; it is taken
        // off again on the way out.
        body.children().forEach { element ->
            if (element.normalName() in setOf("ul", "ol")) {
                element.select("li").forEach { setIndent(it, ZERO) }
            } else {
                setIndent(element, ZERO)
            }
        }

        return body.html()
    }

    /** The editor's HTML as it is saved: each run of marked lines as one blockquote again. */
    fun fromEditor(html: String): String {
        if (!html.contains("text-indent", ignoreCase = true)) return html

        val document = parse(html)
        val body = document.body()

        body.select("[style*=text-indent]").forEach { if (isZero(it)) unmark(it) }
        splitMixedLists(body)

        var run: MutableList<Element> = mutableListOf()
        var runMark: Int? = null

        fun close() {
            val mark = runMark
            if (mark != null && run.isNotEmpty()) wrap(document, run, mark)
            run = mutableListOf()
            runMark = null
        }

        body.children().toList().forEach { element ->
            val mark = markOf(element)

            if (mark != runMark) close()
            if (mark != null) {
                runMark = mark
                run.add(element)
            }
        }
        close()

        return body.html()
    }

    /**
     * Enter on an empty last line of a quote leaves the quote, as on the web.
     *
     * Enter in a quoted line makes another quoted line; on an empty one, the result is two empty
     * quoted lines with the cursor in the second. Then the first is taken out again and the second
     * loses its bar, so the cursor is on a plain line under the quote. Only at a quote's end: an
     * empty line inside a quote is a paragraph break the writer wants.
     */
    fun leaveOnEmptyLine(state: RichTextState) {
        val selection = state.selection
        if (!selection.collapsed) return

        val annotated = state.annotatedString
        val text = annotated.text
        val position = selection.start

        // Each paragraph's range runs up to and over the separator after it; the last one, with
        // none, may be empty, and a cursor at the very end is in it.
        val paragraphs = annotated.paragraphStyles
        val index = paragraphs.indexOfLast {
            position >= it.start &&
                (position < it.end || (it.end == text.length && position == it.end))
        }
        if (index < 1) return

        val current = paragraphs[index]
        val previous = paragraphs[index - 1]
        val next = paragraphs.getOrNull(index + 1)

        fun quoted(range: AnnotatedString.Range<ParagraphStyle>?) =
            range?.item?.textIndent?.firstLine == QUOTE

        fun empty(range: AnnotatedString.Range<ParagraphStyle>) =
            text.substring(range.start, range.end.coerceAtMost(text.length)).isBlank()

        if (!quoted(current) || !quoted(previous) || quoted(next)) return
        if (!empty(current) || !empty(previous)) return

        state.removeTextRange(TextRange(previous.start, current.start))
        state.removeParagraphStyle(QuoteStyle)
    }

    /** Whether the cursor's paragraph is a quoted line in the editor. */
    fun isQuoted(state: RichTextState): Boolean =
        state.currentParagraphStyle.textIndent?.firstLine == QUOTE

    /** The character ranges of the editor's quoted paragraphs, for the bar beside them. */
    fun quotedRanges(annotated: AnnotatedString): List<IntRange> =
        annotated.paragraphStyles
            .filter { it.item.textIndent?.firstLine == QUOTE }
            .map { it.start..maxOf(it.start, it.end - 1) }

    private fun parse(html: String): Document =
        Jsoup.parseBodyFragment(html).apply {
            outputSettings().prettyPrint(false)
        }

    private fun isIndent(quote: Element): Boolean =
        quote.attr("style").replace(" ", "").contains("margin:0px0px0px40px") ||
            quote.attr("style").contains("0 0 0 40px")

    /** Every line inside [quote] carries [mark]; loose text gets a paragraph of its own. */
    private fun markLines(quote: Element, mark: TextUnit) {
        quote.childNodes().toList().forEach { node ->
            when {
                node is Element && node.normalName() in setOf("ul", "ol") ->
                    node.select("li").forEach { setMark(it, mark) }
                node is Element && node.`is`(BLOCKS) -> setMark(node, mark)
                node is Element && node.normalName() == "blockquote" -> Unit
                node is org.jsoup.nodes.TextNode && node.isBlank -> Unit
                else -> {
                    val paragraph = Element("p")
                    node.before(paragraph)
                    paragraph.appendChild(node)
                    setMark(paragraph, mark)
                }
            }
        }
    }

    /** Leaves a line alone that an inner quote already marked. */
    private fun setMark(element: Element, mark: TextUnit) {
        if (indentOf(element) == null) setIndent(element, mark.value)
    }

    /** Writes [px] as the line's text indent, unless it already has one. */
    private fun setIndent(element: Element, px: Float) {
        if (element.attr("style").contains("text-indent", ignoreCase = true)) return

        val others = element.attr("style").trim()
        element.attr("style", "text-indent: ${px}px;" + if (others.isEmpty()) "" else " $others")
    }

    /** The mark of a top-level element: a paragraph's own, or a list's when every item has it. */
    private fun markOf(element: Element): Int? =
        if (element.normalName() in setOf("ul", "ol")) {
            val items = element.children().filter { it.normalName() == "li" }
            val marks = items.map { indentOf(it) }.toSet()
            marks.singleOrNull()
        } else {
            indentOf(element)
        }

    private fun isZero(element: Element): Boolean =
        Regex("""text-indent:\s*0(\.0+)?(px)?\s*(;|$)""").containsMatchIn(element.attr("style"))

    private fun indentOf(element: Element): Int? {
        val value =
            Regex("""text-indent:\s*([0-9.]+)px""")
                .find(element.attr("style"))
                ?.groupValues
                ?.get(1)
                ?.toFloatOrNull()
                ?.toInt() ?: return null

        return value.takeIf { it == QUOTE.value.toInt() || it == INDENT.value.toInt() }
    }

    /** A list whose items are partly quoted becomes one list per run, so each can be wrapped. */
    private fun splitMixedLists(body: Element) {
        body
            .children()
            .filter { it.normalName() in setOf("ul", "ol") }
            .forEach { list ->
                val items = list.children().filter { it.normalName() == "li" }
                if (items.map { indentOf(it) }.toSet().size <= 1) return@forEach

                var current: Element? = null
                var currentMark: Int? = -1
                items.forEach { item ->
                    val mark = indentOf(item)
                    if (current == null || mark != currentMark) {
                        val next = list.shallowClone()
                        list.before(next)
                        current = next
                        currentMark = mark
                    }
                    current.appendChild(item)
                }
                list.remove()
            }
    }

    private fun wrap(document: Document, run: List<Element>, mark: Int) {
        val quote = document.createElement("blockquote")
        if (mark == QUOTE.value.toInt()) {
            quote.attr("data-pl-quote", "1")
            quote.attr("style", QUOTE_STYLE)
        } else {
            quote.attr("style", INDENT_STYLE)
        }

        run.first().before(quote)
        run.forEach { element ->
            unmark(element)
            element.select("li").forEach(::unmark)
            quote.appendChild(element)
        }
    }

    private fun unmark(element: Element) {
        val rest = styleWithout(element.attr("style"), "text-indent")
        if (rest.isEmpty()) element.removeAttr("style") else element.attr("style", rest)
    }

    private fun styleWithout(style: String, property: String): String =
        style
            .split(';')
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("$property:", ignoreCase = true) }
            .joinToString("; ")
            .let { if (it.isEmpty()) it else "$it;" }
}
