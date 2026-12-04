package de.plmail.feature.mail.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.plmail.core.designsystem.AiLabel
import de.plmail.core.designsystem.AiLook
import de.plmail.core.designsystem.AiPendingDots
import de.plmail.core.designsystem.AiSheet
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.feature.mail.R
import java.util.Locale

/**
 * The conversation's summary (#184), under the subject: an offer to summarise while there is none,
 * and once there is, the model's paragraph on the AI sheet. The web's card, in the order the web
 * draws it — a stored summary is there at once and still; one being written grows in place.
 */
@Composable
internal fun ConversationSummary(
    summary: AiAnswer?,
    isFullRun: Boolean,
    onSummarise: (full: Boolean) -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = PlMailTheme.spacing
    val colors = PlMailTheme.colors

    if (summary == null) {
        Row(
            modifier = modifier.fillMaxWidth().padding(horizontal = spacing.small),
            horizontalArrangement = Arrangement.End,
        ) {
            AiPill(
                text = stringResource(R.string.ai_summary_button),
                onClick = { onSummarise(false) },
            )
        }

        return
    }

    if (summary.isFailed) {
        Column(
            modifier =
                modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.medium, vertical = spacing.tiny)
        ) {
            Text(
                text = errorText(summary.error, R.string.ai_summary_failed),
                style = MaterialTheme.typography.bodySmall,
                color = colors.danger,
            )
            TextButton(onClick = { onSummarise(false) }) {
                Text(stringResource(R.string.ai_summary_again))
            }
        }

        return
    }

    AiSheet(
        tag = stringResource(R.string.ai_summary_tag),
        modifier = modifier.padding(horizontal = spacing.small, vertical = spacing.tiny),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.ai_summary_heading),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                modifier = Modifier.weight(1f),
            )

            if (summary.isRunning) {
                TextButton(onClick = onStop) { Text(stringResource(R.string.ai_summary_stop)) }
            }
        }

        if (summary.isRunning) {
            RunningLine(
                text =
                    stringResource(
                        when {
                            summary.isWaiting && isFullRun -> R.string.ai_summary_waiting_full
                            summary.isWaiting -> R.string.ai_summary_waiting
                            else -> R.string.ai_summary_working
                        }
                    )
            )
        }

        if (summary.shownText.isNotBlank()) {
            SelectionContainer {
                Text(
                    text = summary.shownText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.ink,
                    modifier = Modifier.padding(top = spacing.tiny),
                )
            }
        }

        if (summary.isDone) {
            if (summary.isStale) Note(stringResource(R.string.ai_summary_stale))
            if (summary.isPartial) Note(stringResource(R.string.ai_summary_partial))
            Note(stringResource(R.string.ai_summary_disclaimer))

            Row(horizontalArrangement = Arrangement.spacedBy(spacing.tiny)) {
                TextButton(onClick = { onSummarise(false) }) {
                    Text(stringResource(R.string.ai_summary_again))
                }
            }

            if (summary.isPartial && !summary.isFull) {
                TextButton(onClick = { onSummarise(true) }) {
                    Text(
                        stringResource(R.string.ai_summary_full),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

/**
 * "Original · French" | "✦ English · AI" (#184), under the sender, as the web's #713 switch: the
 * half that is the model's is the assistant's gradient when pressed. The switch itself says which
 * is on screen; nothing beside it repeats that.
 */
@Composable
internal fun TranslationSwitch(
    showingTranslation: Boolean,
    sourceLabel: String?,
    targetLabel: String,
    onOriginal: () -> Unit,
    onTranslation: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = PlMailTheme.colors
    val outer = RoundedCornerShape(9.dp)
    val inner = RoundedCornerShape(7.dp)

    Row(
        modifier = modifier.background(colors.ink.copy(alpha = 0.06f), outer).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        val original =
            sourceLabel?.let { stringResource(R.string.ai_translation_original_from, it) }
                ?: stringResource(R.string.ai_translation_original)

        Segment(
            text = original,
            isSelected = !showingTranslation,
            onClick = onOriginal,
            selectedBackground = SolidColor(colors.raised),
            shape = inner,
            selectedColor = colors.ink,
        )

        Segment(
            text = "${AiLook.SPARKLE} " + stringResource(R.string.ai_translation_ai, targetLabel),
            isSelected = showingTranslation,
            onClick = onTranslation,
            selectedBackground = AiLook.gradient,
            shape = inner,
            selectedColor = Color.White,
        )
    }
}

@Composable
private fun Segment(
    text: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    selectedBackground: Brush,
    shape: Shape,
    selectedColor: Color,
) {
    val colors = PlMailTheme.colors

    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
        color = if (isSelected) selectedColor else colors.inkMuted,
        modifier =
            Modifier.then(
                    if (isSelected) Modifier.background(selectedBackground, shape) else Modifier
                )
                .clickable(role = Role.Tab, onClick = onClick)
                .semantics { selected = isSelected }
                .heightIn(min = 28.dp)
                .padding(horizontal = 11.dp, vertical = 5.dp),
    )
}

/**
 * The translation, in place of the mail (#184): what has arrived while it is written, then the
 * finished text with what the web says under it — where it came from, that it is not the original,
 * and what was left out.
 */
@Composable
internal fun TranslationSheet(
    answer: AiAnswer,
    targetLabel: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = PlMailTheme.spacing
    val colors = PlMailTheme.colors

    if (answer.isFailed) {
        Column(modifier = modifier.padding(horizontal = spacing.medium, vertical = spacing.small)) {
            Text(
                text =
                    when (answer.error) {
                        "empty" -> stringResource(R.string.ai_translation_empty)
                        "encrypted" -> stringResource(R.string.ai_translation_encrypted)
                        else -> errorText(answer.error, R.string.ai_translation_failed)
                    },
                style = MaterialTheme.typography.bodySmall,
                color = colors.danger,
            )
            TextButton(onClick = onRetry) { Text(stringResource(R.string.ai_translation_again)) }
        }

        return
    }

    AiSheet(tag = stringResource(R.string.ai_translation_tag), modifier = modifier) {
        if (answer.isRunning) {
            RunningLine(
                text =
                    if (answer.isWaiting) stringResource(R.string.ai_translation_waiting)
                    else stringResource(R.string.ai_translation_working, targetLabel)
            )
        }

        if (answer.isDone && answer.isAlreadyInTarget) {
            Text(
                text = stringResource(R.string.ai_translation_already_in, targetLabel),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkMuted,
            )
        } else if (answer.shownText.isNotBlank()) {
            SelectionContainer {
                Text(
                    text = answer.shownText,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.ink,
                    modifier = Modifier.padding(top = spacing.tiny),
                )
            }
        }

        if (answer.isDone && !answer.isAlreadyInTarget) {
            Note(
                answer.fromLabel?.let { stringResource(R.string.ai_translation_from, it) }
                    ?: stringResource(R.string.ai_translation_generated)
            )
            if (answer.isPartial) Note(stringResource(R.string.ai_translation_partial))
            if (answer.leavesOutQuote) Note(stringResource(R.string.ai_translation_quote_left_out))
            if (answer.isStale) Note(stringResource(R.string.ai_translation_stale))
        }

        // Room for the watermark under the last line.
        Text(
            text = "",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(bottom = spacing.small),
        )
    }
}

/** A pill that asks a model for something: "✦ Summarise this conversation". */
@Composable
private fun AiPill(text: String, onClick: () -> Unit) {
    val colors = PlMailTheme.colors
    val shape = RoundedCornerShape(50)

    AiLabel(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        modifier =
            Modifier.border(1.dp, colors.line, shape)
                .clip(shape)
                .clickable(role = Role.Button, onClick = onClick)
                .heightIn(min = 32.dp)
                .padding(horizontal = 12.dp, vertical = 7.dp),
    )
}

@Composable
private fun RunningLine(text: String) {
    val colors = PlMailTheme.colors

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(vertical = 4.dp),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides AiLook.violet
        ) {
            AiPendingDots()
        }
        Text(text = text, style = MaterialTheme.typography.bodySmall, color = colors.inkMuted)
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text = text,
        style =
            MaterialTheme.typography.bodySmall.merge(
                TextStyle(fontSize = MaterialTheme.typography.labelSmall.fontSize)
            ),
        color = PlMailTheme.colors.inkMuted,
        modifier = Modifier.padding(top = 10.dp),
    )
}

/** The web's sentence for an error kind from the server; [fallback] for any other. */
@Composable
private fun errorText(kind: String?, fallback: Int): String =
    stringResource(
        when (kind) {
            "timeout" -> R.string.ai_error_timeout
            "unreachable" -> R.string.ai_error_unreachable
            "http_404" -> R.string.ai_error_model_missing
            "http_status",
            "refused" -> R.string.ai_error_refused
            "no_answer",
            "bad_response" -> R.string.ai_error_no_answer
            "forbidden" -> R.string.ai_error_disabled
            "tooShort" -> R.string.ai_summary_too_short
            else -> fallback
        }
    )

/**
 * A language's name in the app's own language, capitalised as a label: `fr` → "French" on an
 * English phone, "Französisch" on a German one.
 */
@Composable
internal fun languageName(tag: String): String {
    val locale = LocalConfiguration.current.locales[0]

    return Locale.forLanguageTag(tag).getDisplayLanguage(locale).replaceFirstChar {
        it.titlecase(locale)
    }
}
