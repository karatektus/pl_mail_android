package de.plmail.feature.search

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import de.plmail.core.database.ThreadEntity
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.core.ui.ThreadRow
import de.plmail.jmap.methods.SearchSnippet

/**
 * A search result: the list's own row, with what matched marked where it is (#205).
 *
 * The row is [ThreadRow], so a conversation looks the same wherever it is seen. It used to carry a
 * line of its own underneath for the server's snippet, which made results taller than the list,
 * repeated the subject when that was the hit, and left a lone "…" when the hit was in a quoted part
 * of the body. Now the subject line shows the subject snippet when the subject matched, and the
 * preview line shows the body snippet — the text around the hit — when the body did. Threads are
 * collapsed, so the matching message is often not the one the row would preview: the body snippet
 * is what keeps a search for a phrase from returning a row with no visible trace of it.
 */
@Composable
fun SearchResultRow(
    thread: ThreadEntity,
    snippet: SearchSnippet?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** An attachment chip was tapped; see [ThreadRow]'s `onFiles`. */
    onFiles: ((name: String?) -> Unit)? = null,
) {
    // The theme's own accent on its soft tint rather than a highlighter
    // yellow: this has to stay legible in every theme, dark ones included.
    val mark =
        SpanStyle(color = PlMailTheme.colors.accent, background = PlMailTheme.colors.accentSoft)

    ThreadRow(
        thread = thread,
        onClick = onClick,
        modifier = modifier,
        onFiles = onFiles,
        subject = snippet?.subject?.takeIf(Highlight::hasMark)?.let { Highlight.render(it, mark) },
        preview =
            snippet?.preview?.takeIf(Highlight::hasMark)?.let {
                Highlight.aroundFirstMark(Highlight.render(it, mark))
            },
    )
}
