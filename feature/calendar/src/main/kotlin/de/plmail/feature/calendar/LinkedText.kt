package de.plmail.feature.calendar

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import de.plmail.core.data.WebAddresses
import de.plmail.core.designsystem.PlMailTheme

/** A run of a description, and where it leads when it is a link. */
data class TextPiece(val text: String, val url: String? = null)

/**
 * A plain-text description with its links found (#207).
 *
 * Invitations write a link as `the words<https://…>`, which is how a mail program flattens HTML:
 * the words are shown and lead there, and the address is not. An address on its own is a link to
 * itself, found by the same rules as in mail ([WebAddresses], #266). Lines that are nothing but a
 * rule of underscores are dropped, since on a phone they wrap into three.
 */
fun linkPieces(text: String): List<TextPiece> {
    val source = text.lines().filterNot(RULE::matches).joinToString("\n").trim()
    val pieces = mutableListOf<TextPiece>()
    var from = 0

    /** Up to [end], with the addresses on their own as links to themselves. */
    fun plain(end: Int) {
        WebAddresses.find(source.substring(from, end)).let { found ->
            val offset = from
            found.forEach { address ->
                pieces += TextPiece(source.substring(from, offset + address.start))
                pieces += TextPiece(address.text, address.href)
                from = offset + address.end
            }
        }
        pieces += TextPiece(source.substring(from, end))
        from = end
    }

    BRACKETED.findAll(source).forEach { match ->
        val url = match.groupValues[1]
        val before = source.substring(from, match.range.first)
        // The words on the same line, after the bar that separates one link
        // from the next, or the colon that introduces it.
        val words = before.substringAfterLast('\n').substringAfterLast('|').substringAfterLast(": ")
        val label = words.trim()
        // `https://x<https://x>` is one link, already written.
        val isWritten = label == url

        plain(match.range.first - if (isWritten) 0 else words.length)
        if (label.isEmpty()) {
            pieces += TextPiece(words)
            pieces += TextPiece(url, url)
        } else if (!isWritten) {
            pieces += TextPiece(words.takeWhile(Char::isWhitespace))
            pieces += TextPiece(label, url)
        }
        from = match.range.last + 1
    }
    plain(source.length)

    return pieces.filter { it.text.isNotEmpty() }
}

@Composable
internal fun LinkedText(text: String, modifier: Modifier = Modifier) {
    val accent = PlMailTheme.colors.accent
    val linked =
        remember(text, accent) {
            val style =
                TextLinkStyles(SpanStyle(color = accent, textDecoration = TextDecoration.Underline))

            buildAnnotatedString {
                linkPieces(text).forEach { piece ->
                    if (piece.url == null) append(piece.text)
                    else withLink(LinkAnnotation.Url(piece.url, style)) { append(piece.text) }
                }
            }
        }

    Text(
        text = linked,
        style = MaterialTheme.typography.bodyLarge,
        color = PlMailTheme.colors.ink,
        modifier = modifier,
    )
}

private val BRACKETED = Regex("""<(https?://[^\s<>]+)>""", RegexOption.IGNORE_CASE)

private val RULE = Regex("""\s*[_\-=*~]{5,}\s*""")
