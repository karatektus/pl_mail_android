package de.plmail.feature.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.plmail.core.data.ReachableAccount
import de.plmail.core.designsystem.PlMailTheme

/**
 * The end of sign-in (#215): what was connected, and one way on.
 *
 * **Not a question.** It used to be a dialog with "Save" and "Not this one". Someone who signed in
 * to this account wants it kept, so the only action continues — and back does too, rather than
 * returning to a form they have finished with. Continuing is what saves, because saving is what
 * moves the app off onboarding; the step is still worth its screen, because the mailboxes this
 * credential reaches are the plainest answer to "was that the right server?".
 *
 * **Summary first.** The mailboxes fold into one row of coloured initials — the web's own colours
 * for each account — and open on a tap, so the screen stays the same calm size for one mailbox or
 * twelve.
 */
@Composable
internal fun ConnectedScreen(
    username: String,
    host: String,
    accounts: List<ReachableAccount>,
    onContinue: () -> Unit,
    startOpen: Boolean = false,
) {
    BackHandler(onBack = onContinue)

    var open by rememberSaveable { mutableStateOf(startOpen) }
    val colors = PlMailTheme.colors

    Surface(color = colors.surface, modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Column(
                modifier =
                    Modifier.weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = PlMailTheme.spacing.gutter, vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
            ) {
                Box(
                    modifier = Modifier.size(72.dp).background(colors.accentSoft, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(36.dp),
                    )
                }

                Text(
                    text = stringResource(R.string.onboarding_confirm_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.ink,
                )

                Text(
                    text = stringResource(R.string.onboarding_connected_who, username, host),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.inkMuted,
                    textAlign = TextAlign.Center,
                )

                if (accounts.isNotEmpty()) {
                    MailboxSummary(accounts = accounts, open = open, onToggle = { open = !open })

                    AnimatedVisibility(visible = open) { MailboxList(accounts) }
                }
            }

            Button(
                onClick = onContinue,
                modifier =
                    Modifier.fillMaxWidth()
                        .padding(
                            horizontal = PlMailTheme.spacing.gutter,
                            vertical = PlMailTheme.spacing.large,
                        )
                        .heightIn(min = 52.dp),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = colors.accent,
                        contentColor = colors.onAccent,
                    ),
            ) {
                Text(
                    text = stringResource(R.string.onboarding_connected_continue),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}

/** "● ● ● ● 7 mailboxes ⌄": the count, with the first few faces, opening the list. */
@Composable
private fun MailboxSummary(accounts: List<ReachableAccount>, open: Boolean, onToggle: () -> Unit) {
    val colors = PlMailTheme.colors
    val count =
        pluralStringResource(R.plurals.onboarding_connected_mailboxes, accounts.size, accounts.size)
    val state =
        stringResource(
            if (open) R.string.onboarding_connected_expanded
            else R.string.onboarding_connected_collapsed
        )

    TextButton(
        onClick = onToggle,
        modifier =
            Modifier.heightIn(min = 48.dp).semantics {
                contentDescription = count
                stateDescription = state
            },
        shape = RoundedCornerShape(24.dp),
        colors =
            ButtonDefaults.textButtonColors(
                containerColor = colors.raised,
                contentColor = colors.ink,
            ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Overlapping, each ringed in the button's colour so the edges read.
            Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
                accounts.take(FACES).forEach { account -> Initial(account) }
            }
            Text(
                text = count,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(start = 12.dp),
            )
            Icon(
                imageVector = Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = colors.inkMuted,
                modifier = Modifier.padding(start = 8.dp).rotate(if (open) 180f else 0f),
            )
        }
    }
}

@Composable
private fun MailboxList(accounts: List<ReachableAccount>) {
    val colors = PlMailTheme.colors

    Column(
        modifier =
            Modifier.fillMaxWidth()
                .background(colors.raised, RoundedCornerShape(16.dp))
                .padding(vertical = 6.dp)
    ) {
        accounts.forEach { account ->
            Row(
                modifier =
                    Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(10.dp).background(account.paint(), CircleShape))
                Text(
                    text = account.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** A mailbox's first letter on its colour, ringed in the row's own colour so overlaps read. */
@Composable
private fun Initial(account: ReachableAccount, modifier: Modifier = Modifier) {
    Box(
        modifier =
            modifier
                .size(28.dp)
                .border(2.dp, PlMailTheme.colors.raised, CircleShape)
                .padding(2.dp)
                .background(account.paint(), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = account.name.take(1).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = PlMailTheme.colors.onAvatar,
        )
    }
}

/** The account's colour for the theme on screen, as the web picks it; the accent where unknown. */
@Composable
private fun ReachableAccount.paint(): Color {
    val colors = PlMailTheme.colors
    val hex = if (colors.isDark) darkColor ?: color else color

    return hex?.let(::parseHex) ?: colors.accent
}

private fun parseHex(hex: String): Color? =
    hex.removePrefix("#")
        .takeIf { it.length == 6 }
        ?.toLongOrNull(16)
        ?.let { Color(0xFF000000 or it) }

/** How many faces the summary shows before the count says the rest. */
private const val FACES = 4
