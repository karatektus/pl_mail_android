package de.plmail.feature.mail.reader

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddReaction
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.feature.mail.R
import de.plmail.jmap.mail.ReactionChip

/**
 * The emoji under a message (#237, pl_mail#1151), and the way to add one.
 *
 * Draws nothing for a message with no reactions that the user may not react to — which is every
 * message while "Send reactions" is off on the web, its default — so a person who never asked for
 * reactions sees only the ones people send them.
 *
 * Everything that decides whether reacting is offered is the server's `canReact`; the app adds no
 * rule of its own, not even Gmail's limits.
 */
@Composable
internal fun MessageReactions(
    chips: List<ReactionChip>,
    canReact: Boolean,
    onReact: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (chips.isEmpty() && !canReact) return

    val spacing = PlMailTheme.spacing

    FlowRow(
        modifier =
            modifier.fillMaxWidth().padding(horizontal = spacing.medium, vertical = spacing.small),
        horizontalArrangement = Arrangement.spacedBy(spacing.tiny),
        verticalArrangement = Arrangement.spacedBy(spacing.tiny),
    ) {
        chips.forEach { chip ->
            ReactionChipView(
                chip = chip,
                // Someone else's emoji sends the same one, as on the web; the
                // user's own cannot be taken back in Gmail, so it only names.
                onSame = if (canReact && !chip.mine) ({ onReact(chip.emoji) }) else null,
            )
        }

        if (canReact) AddReaction(onReact = onReact)
    }
}

/**
 * One emoji and how many chose it. A tap sends the same emoji where [onSame] is given; a long press
 * names who chose it, the user as "You".
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReactionChipView(chip: ReactionChip, onSame: (() -> Unit)?) {
    val colors = PlMailTheme.colors
    val shape = RoundedCornerShape(50)
    var showsPeople by remember { mutableStateOf(false) }

    val you = stringResource(R.string.reaction_you)
    val people = chip.people + if (chip.mine) listOf(you) else emptyList()
    val described =
        stringResource(R.string.reaction_chip_description, chip.emoji, people.joinToString(", "))

    Box {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier =
                Modifier.heightIn(min = 32.dp)
                    .clip(shape)
                    .background(if (chip.mine) colors.accentSoft else colors.sunken, shape)
                    .border(1.dp, if (chip.mine) colors.accent else colors.line, shape)
                    .combinedClickable(
                        onClick = { onSame?.invoke() ?: run { showsPeople = true } },
                        onLongClick = { showsPeople = true },
                    )
                    .semantics { contentDescription = described }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(text = chip.emoji, fontSize = 16.sp)

            if (chip.count > 1) {
                Text(
                    text = chip.count.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (chip.mine) colors.accent else colors.inkSoft,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }

        DropdownMenu(expanded = showsPeople, onDismissRequest = { showsPeople = false }) {
            people.forEach { name ->
                DropdownMenuItem(
                    text = { Text(name) },
                    onClick = { showsPeople = false },
                    enabled = false,
                )
            }
        }
    }
}

/**
 * The add button: the quick emoji the web offers, and "More" for any other.
 *
 * "More" is a field the keyboard's own emoji panel fills, rather than a picker library: every
 * Android keyboard carries one, it knows the person's recent and skin-tone choices, and the server
 * turns away anything that is not exactly one emoji with a sentence the snackbar shows.
 */
@Composable
private fun AddReaction(onReact: (String) -> Unit) {
    val colors = PlMailTheme.colors
    val shape = RoundedCornerShape(50)
    var menu by remember { mutableStateOf(false) }
    var other by remember { mutableStateOf(false) }

    Box {
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier.heightIn(min = 32.dp)
                    .clip(shape)
                    .border(1.dp, colors.line, shape)
                    .clickable { menu = true }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.AddReaction,
                contentDescription = stringResource(R.string.reaction_add),
                tint = colors.inkSoft,
                modifier = Modifier.size(18.dp),
            )
        }

        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            Row(modifier = Modifier.padding(horizontal = 8.dp)) {
                QUICK.forEach { emoji ->
                    TextButton(
                        onClick = {
                            menu = false
                            onReact(emoji)
                        }
                    ) {
                        Text(emoji, fontSize = 22.sp)
                    }
                }
            }

            DropdownMenuItem(
                text = { Text(stringResource(R.string.reaction_more)) },
                onClick = {
                    menu = false
                    other = true
                },
            )
        }
    }

    if (other) {
        OtherEmoji(
            onDismiss = { other = false },
            onPick = { emoji ->
                other = false
                onReact(emoji)
            },
        )
    }
}

/** Any emoji, from the keyboard's panel. */
@Composable
private fun OtherEmoji(onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }

    LaunchedEffect(Unit) { focus.requestFocus() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.reaction_more_title)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                textStyle = MaterialTheme.typography.headlineSmall,
                placeholder = { Text(stringResource(R.string.reaction_more_hint)) },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(onClick = { onPick(text.trim()) }, enabled = text.isNotBlank()) {
                Text(stringResource(R.string.reaction_send))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

/** The web's quick picks, in its order (pl_mail#1151). */
private val QUICK = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")
