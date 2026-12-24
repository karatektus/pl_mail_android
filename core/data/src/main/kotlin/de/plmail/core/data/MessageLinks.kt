package de.plmail.core.data

import org.jsoup.Jsoup
import org.jsoup.nodes.DataNode
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeTraversor

/**
 * Makes the web addresses a mail only wrote out tappable (#266), as `BareAddressLinker` does on the
 * web.
 *
 * Applied to what the reader draws and never to what is stored, so a reply or a forward quotes the
 * mail as it was sent. The link's text is always the address it opens, so it cannot claim to lead
 * somewhere else.
 */
object MessageLinks {

    /** Already a link, a control, or text nobody reads as prose. */
    private val LEFT_ALONE = setOf("a", "button", "select", "textarea", "script", "style", "title")

    /** Elements that can split a word without breaking the line. */
    private val INLINE =
        setOf("b", "em", "font", "i", "mark", "s", "small", "span", "strong", "u", "wbr")

    /** How a text goes on where an address was split across two elements. */
    private const val GOES_ON = "/_%=&?#+-"

    /** @param html the body as the reader would show it: a fragment, already sanitised */
    fun link(html: String): String {
        if (!html.writesOutAnAddress()) return html

        val document = Jsoup.parseBodyFragment(html)
        document.outputSettings().prettyPrint(false)

        val texts = mutableListOf<TextNode>()
        NodeTraversor.traverse(
            { node, _ -> if (node is TextNode) texts += node },
            document.body(),
        )

        // Every one looked at, so `count` rather than `any`, which stops at the first.
        return if (texts.count(::linkIn) > 0) document.body().html() else html
    }

    /**
     * Whether an address stands outside a tag. Most mail has them only in its attributes, and that
     * mail is passed through without being parsed at all.
     */
    private fun String.writesOutAnAddress(): Boolean {
        var from = 0

        while (from < length) {
            val tag = indexOf('<', from).let { if (it < 0) length else it }
            val text = substring(from, tag)
            if (text.contains("://") || text.contains("www.", ignoreCase = true)) return true

            from = indexOf('>', tag).let { if (it < 0) length else it + 1 }
        }

        return false
    }

    private fun linkIn(node: TextNode): Boolean {
        val text = node.wholeText
        var addresses = WebAddresses.find(text)
        if (addresses.isEmpty() || node.isLeftAlone()) return false

        if (addresses.last().end == text.length && continuesAfter(node)) {
            addresses = addresses.dropLast(1)
        }
        if (addresses.isEmpty()) return false

        val linked = buildString {
            var from = 0
            addresses.forEach { address ->
                append(text.substring(from, address.start).escaped())
                append("<a href=\"").append(address.href.escaped()).append("\">")
                append(address.text.escaped()).append("</a>")
                from = address.end
            }
            append(text.substring(from).escaped())
        }

        // One node for one: inserting several would renumber every sibling after them, for each
        // address in a mail that can hold a hundred thousand.
        node.replaceWith(DataNode(linked))

        return true
    }

    private fun TextNode.isLeftAlone(): Boolean =
        generateSequence(parent()) { it.parent() }.any { it.nodeName() in LEFT_ALONE }

    /**
     * Whether the address runs on in the next element, as in `https://example.org/<wbr>path`. Half
     * an address opens the wrong page, so that one stays text.
     */
    private fun continuesAfter(start: Node): Boolean {
        var node = start

        while (true) {
            while (node.nextSibling() == null) {
                node = node.parent() ?: return false
                if (!node.isInline) return false
            }
            node = requireNotNull(node.nextSibling())

            if (node !is TextNode && !node.isInline) return false

            node.firstCharacter()?.let {
                return it.isLetterOrDigit() || it in GOES_ON
            }
        }
    }

    private val Node.isInline: Boolean
        get() = this is Element && normalName() in INLINE

    /** The first character of the text in here, without reading the rest of it. */
    private fun Node.firstCharacter(): Char? =
        when (this) {
            is TextNode -> wholeText.firstOrNull()
            else ->
                nodeStream(TextNode::class.java).iterator().asSequence().firstNotNullOfOrNull {
                    it.wholeText.firstOrNull()
                }
        }

    private fun String.escaped(): String =
        replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
