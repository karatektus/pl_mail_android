package de.plmail.core.data

/** An address written out in a text: [text] as it stands there, [href] what it opens. */
data class WebAddress(val text: String, val href: String, val start: Int) {
    val end: Int
        get() = start + text.length
}

/**
 * Finds the web addresses somebody only wrote out (#266), by the web's rules: `TextLinkifier` in
 * plMail, whose cases `WebAddressesTest` repeats.
 *
 * Only `http`, `https` and a bare `www.`, so no other scheme ever becomes a link, and `example.org`
 * on its own stays text because so would have to `report.md`.
 */
object WebAddresses {

    /**
     * What no address holds unencoded, so it ends there: typographic quotes, an ellipsis, the
     * full-width punctuation Chinese and Japanese put straight after an address, and the invisible
     * characters that would let a link read differently from where it goes.
     */
    private const val ENDS = "“”„‘’«»…。、，．；：！？（）「」『』【】《》\\u200B\\u202A-\\u202E\\u2066-\\u2069"

    private val ADDRESS =
        Regex(
            "(?:(?<![\\p{L}\\p{N}_])https?://(?=[\\p{L}\\p{N}\\[])" +
                "|(?<![\\p{L}\\p{N}_.@/-])www\\.(?=[\\p{L}\\p{N}]))[^\\s<>\"'$ENDS]+",
            RegexOption.IGNORE_CASE,
        )

    /** What ends a sentence after an address and is not part of it. */
    private const val TRAILING = ".,;:!?*"

    private val OPENING = mapOf(')' to '(', ']' to '[', '}' to '{')

    /** The addresses in [text], in order. */
    fun find(text: String): List<WebAddress> =
        ADDRESS.findAll(text)
            .map { match ->
                val address = withoutTrailing(match.value)

                WebAddress(address, hrefOf(address), match.range.first)
            }
            .toList()

    private fun hrefOf(address: String): String =
        if (address.startsWith("www.", ignoreCase = true)) "https://$address" else address

    /**
     * Sentence punctuation comes off the end, and so does a closing bracket the address did not
     * open: "(see https://example.org)" loses it, Wikipedia's "Foo_(bar)" keeps its own.
     *
     * The brackets are counted once and not again for each one taken off, because a stranger's mail
     * can end an address in a hundred thousand of them.
     */
    private fun withoutTrailing(address: String): String {
        val unopened =
            OPENING.mapValuesTo(mutableMapOf()) { (closing, opening) ->
                address.count { it == closing } - address.count { it == opening }
            }
        var end = address.length

        while (end > 0) {
            val last = address[end - 1]
            val spare = unopened[last] ?: 0

            if (spare > 0) unopened[last] = spare - 1 else if (last !in TRAILING) break
            end--
        }

        return address.take(end)
    }
}
