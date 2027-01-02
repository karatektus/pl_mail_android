package de.plmail.feature.compose

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mohamedrejeb.richeditor.model.RichTextState

/**
 * The bar beside the writer's quoted lines in the editor (#292), where the web draws its
 * `border-left`.
 *
 * The editor itself only indents those lines (see [WriterQuotes]); the bar is drawn here from the
 * text's own layout, one per run of quoted lines, in the indent they leave free.
 */
internal fun Modifier.drawQuoteBars(
    state: RichTextState,
    layout: () -> TextLayoutResult?,
    padding: PaddingValues,
    color: Color,
): Modifier = drawWithContent {
    // Over the content, not behind it: the editor paints its container colour opaquely, and
    // the bar sits in the indent the quoted lines leave free, so it covers no text.
    drawContent()
    val text = layout() ?: return@drawWithContent
    val runs = WriterQuotes.quotedRanges(state.annotatedString)
    if (runs.isEmpty()) return@drawWithContent

    val length = text.layoutInput.text.length
    if (length == 0) return@drawWithContent

    val rtl = layoutDirection == LayoutDirection.Rtl
    val start = padding.calculateStartPadding(layoutDirection).toPx()
    val top = padding.calculateTopPadding().toPx()
    val width = 3.dp.toPx()
    val inset = 2.dp.toPx()

    runs.forEach { run ->
        val first = text.getLineForOffset(run.first.coerceIn(0, length))
        val last = text.getLineForOffset(run.last.coerceIn(0, length))
        val y = top + text.getLineTop(first)
        val height = text.getLineBottom(last) - text.getLineTop(first)
        val x = if (rtl) size.width - start - inset - width else start + inset

        drawRect(color, topLeft = Offset(x, y), size = Size(width, height))
    }
}
