package de.plmail.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.plmail.core.data.AccountSummary
import de.plmail.core.data.WebPages
import de.plmail.core.designsystem.PaneTone
import de.plmail.core.designsystem.PlMailDivider
import de.plmail.core.designsystem.PlMailPane
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.jmap.protocol.SyncWindow

/**
 * The mailboxes behind one credential: what order they are in, how much of each is here, and which
 * of them may interrupt.
 *
 * Three things live together on this screen because they are three answers to the same question —
 * "what is this account to me" — and splitting them across three screens would mean navigating
 * between them to make one decision.
 *
 * **The order is the app's, not the server's.** It decides which mailbox the composer opens on and
 * which one a new label is created in, so it is a real setting rather than a cosmetic one. It is
 * stored in DataStore rather than on the account row, because the account row is a cache that gets
 * dropped and rebuilt on any schema change and an ordering nobody can reconstruct would go with it.
 *
 * **Two windows, and the row says which is which.** The device's own — how much is here, how far
 * back it reaches — is what search can actually find, because the app pages backwards as the user
 * scrolls. The server's is what it intends to hold at all, and it is read straight out of the
 * session's `urn:plmail:params:jmap:sync` rather than probed. That replaced a button that asked
 * every account for its oldest message: a round trip each, and an answer that quietly meant "the
 * oldest mail fetched so far" on precisely the mailboxes still being backfilled — which are the
 * ones somebody opens this screen about.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(onBack: () -> Unit, viewModel: AccountsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    // An account's sending addresses, opened from its row (#119).
    var addressesOf by rememberSaveable { mutableStateOf<String?>(null) }
    state.accounts
        .firstOrNull { it.accountKey == addressesOf }
        ?.let { account ->
            SendingAddressesScreen(
                accountKey = account.accountKey,
                accountName = account.name,
                onBack = { addressesOf = null },
            )
            return
        }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = PlMailTheme.colors.surface,
        topBar = {
            TopAppBar(
                colors =
                    TopAppBarDefaults.topAppBarColors(
                        containerColor = PlMailTheme.colors.surface,
                        scrolledContainerColor = PlMailTheme.colors.surface,
                        titleContentColor = PlMailTheme.colors.ink,
                        navigationIconContentColor = PlMailTheme.colors.inkSoft,
                        actionIconContentColor = PlMailTheme.colors.inkSoft,
                    ),
                title = { Text(stringResource(R.string.accounts_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
            )
        },
    ) { insets ->
        Column(
            modifier =
                Modifier.fillMaxSize()
                    .padding(insets)
                    .verticalScroll(rememberScrollState())
                    .padding(
                        horizontal = PlMailTheme.spacing.gutter,
                        vertical = PlMailTheme.spacing.medium,
                    ),
            verticalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.large),
        ) {
            if (state.accounts.isEmpty()) {
                Text(
                    text = stringResource(R.string.accounts_none),
                    style = MaterialTheme.typography.bodyMedium,
                    color = PlMailTheme.colors.inkMuted,
                )
                return@Column
            }

            Section(stringResource(R.string.accounts_order)) {
                // Said once, above the arrows, rather than repeated per row.
                // "Move up" on its own does not explain that the top account is
                // where a new message and a new label go, which is the only
                // reason the order is worth arranging.
                Text(
                    text = stringResource(R.string.accounts_order_explains),
                    style = MaterialTheme.typography.bodySmall,
                    color = PlMailTheme.colors.inkMuted,
                )
            }

            state.accounts.forEachIndexed { index, account ->
                AccountRow(
                    account = account,
                    isFirst = index == 0,
                    isLast = index == state.accounts.lastIndex,
                    onMove = { by -> viewModel.move(account.accountKey, by) },
                    onNotifying = { viewModel.setNotifying(account.accountKey, it) },
                    onAddresses = { addressesOf = account.accountKey },
                    webAppBase = state.webAppBase,
                )

                if (index != state.accounts.lastIndex) PlMailDivider()
            }
        }
    }
}

@Composable
private fun AccountRow(
    account: AccountSummary,
    isFirst: Boolean,
    isLast: Boolean,
    onMove: (Int) -> Unit,
    onNotifying: (Boolean) -> Unit,
    onAddresses: () -> Unit,
    webAppBase: String?,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = PlMailTheme.spacing.small),
        verticalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.tiny),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = account.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = PlMailTheme.colors.ink,
                )
                Text(
                    text = account.server,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = PlMailTheme.colors.inkFaint,
                )
            }

            // Arrows rather than drag-and-drop, and that is an accessibility
            // decision before it is a simplicity one. A long-press drag has no
            // TalkBack equivalent unless a custom action is written for it, and
            // the custom action is *these two buttons*. Building the accessible
            // version as the only version means there is one code path and it
            // is the one that gets tested.
            IconButton(onClick = { onMove(-1) }, enabled = !isFirst) {
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowUp,
                    contentDescription = stringResource(R.string.accounts_move_up, account.name),
                    tint = if (isFirst) PlMailTheme.colors.inkFaint else PlMailTheme.colors.inkSoft,
                )
            }

            IconButton(onClick = { onMove(1) }, enabled = !isLast) {
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.accounts_move_down, account.name),
                    tint = if (isLast) PlMailTheme.colors.inkFaint else PlMailTheme.colors.inkSoft,
                )
            }
        }

        // The count and the boundary in one sentence rather than two labelled
        // facts: "412 messages, back to 3 March" is the shape of the answer
        // somebody wants when they cannot find an old mail, and two separate
        // rows make them do the joining.
        Text(
            text =
                if (account.cachedMessages == 0) {
                    stringResource(R.string.accounts_window_empty)
                } else {
                    val messages =
                        pluralStringResource(
                            R.plurals.accounts_window_messages,
                            account.cachedMessages,
                            account.cachedMessages,
                        )

                    account.oldestCachedAt?.let {
                        stringResource(R.string.accounts_window, messages, asAbsoluteDate(it))
                    } ?: messages
                },
            style = MaterialTheme.typography.bodyMedium,
            color = PlMailTheme.colors.inkSoft,
        )

        account.serverWindow?.let { ServerWindow(it) }

        TextButton(onClick = onAddresses) {
            Text(stringResource(R.string.addresses_open))
        }

        webAppBase?.let { base -> OnTheWeb(account, base) }

        // Read out of composition, because a semantics block is not a composable
        // scope and cannot reach a string resource from inside itself.
        val notifyLabel = stringResource(R.string.accounts_notify_a11y, account.name)

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = PlMailTheme.spacing.tiny),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.accounts_notify),
                style = MaterialTheme.typography.bodyMedium,
                color = PlMailTheme.colors.ink,
                // The switch carries the whole control's semantics; leaving the
                // label focusable too makes TalkBack read the same setting twice
                // and offers a swipe stop that does nothing. The switch's own
                // description names the account, which the visible label cannot
                // — every row says "Notify me about new mail", so without it a
                // screen reader hears the same sentence once per mailbox with
                // nothing to tell them apart.
                modifier = Modifier.weight(1f).clearAndSetSemantics {},
            )

            Switch(
                checked = account.isNotifying,
                onCheckedChange = onNotifying,
                colors =
                    SwitchDefaults.colors(
                        checkedThumbColor = PlMailTheme.colors.onAccent,
                        checkedTrackColor = PlMailTheme.colors.accent,
                        uncheckedTrackColor = PlMailTheme.colors.sunken,
                        uncheckedBorderColor = PlMailTheme.colors.line,
                    ),
                modifier = Modifier.semantics { contentDescription = notifyLabel },
            )
        }

        if (!account.isNotifying) {
            // Said explicitly, because a muted account still syncs and still
            // shows a badge on the list — and "notifications off" is otherwise
            // indistinguishable from push being broken, which is the failure
            // this product can least afford to make ambiguous.
            Note(
                text = stringResource(R.string.accounts_muted_explains),
                tone = PaneTone.INFO,
            )
        }
    }
}

/**
 * The account's settings that only the web has (#121): services, folders, Gmailify, instant
 * delivery — and, when the server says the account has stopped working, the health page that
 * repairs it.
 *
 * Links rather than screens. None of these has a JMAP method, so a copy here could show them and
 * never save them; the browser is the honest place to send someone. Both say they leave the app.
 */
@Composable
private fun OnTheWeb(account: AccountSummary, base: String) {
    val uriHandler = LocalUriHandler.current
    val leaves = stringResource(R.string.accounts_opens_in_browser)
    val settingsLabel = stringResource(R.string.accounts_on_web_a11y, account.name)

    Row(horizontalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.small)) {
        if (account.serverWindow?.needsAttention == true) {
            Button(
                onClick = { uriHandler.openUri(base + WebPages.HEALTH) },
                modifier =
                    Modifier.semantics {
                        stateDescription = leaves
                    },
            ) {
                Text(stringResource(R.string.accounts_fix_on_web))
            }
        }

        if (account.accountId.isNotBlank()) {
            TextButton(
                onClick = { uriHandler.openUri(base + WebPages.account(account.accountId)) },
                modifier = Modifier.semantics { contentDescription = settingsLabel },
            ) {
                Text(stringResource(R.string.accounts_on_web))
                Spacer(Modifier.width(PlMailTheme.spacing.tiny))
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/**
 * How much of the mailbox the server has, in one sentence.
 *
 * There is no cap to report any more -- the server keeps everything -- so the backfill is the whole
 * of it. It is counted in *messages* rather than dated, because that is what the server publishes,
 * and inventing a date from a count would be the same guess the old probe made.
 *
 * `backfillPending` is worded as mail still to come rather than as work in progress. It is derived
 * from a number the sync engine records, not from a running job, so "the server is fetching older
 * mail right now" would be a promise nothing here can keep.
 */
@Composable
private fun ServerWindow(window: SyncWindow) {
    val reached = window.backfillTarget

    val backfill =
        when {
            window.backfillPending -> stringResource(R.string.accounts_server_backfill_pending)
            reached == 0 -> stringResource(R.string.accounts_server_backfill_all)
            reached != null ->
                pluralStringResource(R.plurals.accounts_server_backfill_reached, reached, reached)
            // Not reachable from this server -- a null target is what makes
            // `backfillPending` true -- but the two arrive as separate fields
            // and the screen must not depend on them agreeing.
            else -> null
        }

    backfill?.let {
        Text(
            text = it,
            style = MaterialTheme.typography.bodySmall,
            color = PlMailTheme.colors.inkMuted,
        )
    }

    // Above the backfill line in importance and below it on screen, because it
    // is drawn in the warning tone and a coloured line at the top of the block
    // would pull the eye before the account's own name has been read.
    if (window.needsAttention) {
        Text(
            text = window.attentionSentence(),
            style = MaterialTheme.typography.bodySmall,
            color = PlMailTheme.colors.warning,
        )
    }
}

/**
 * What to say about an account that has stopped working.
 *
 * Written from the server's *token* rather than rendered from its card. plMail's health cards are
 * translated Twig with Symfony routes attached, and a phone can use neither — so the wire carries
 * `attentionKind` and each surface writes its own sentence.
 *
 * The fallback is the important branch. A kind this build has never heard of still means the
 * account has stopped working, and saying so vaguely is far better than saying nothing: the failure
 * this whole signal exists to end is an inbox that goes quiet with no explanation anywhere.
 */
@Composable
private fun SyncWindow.attentionSentence(): String =
    when (attentionKind) {
        "account_reconnect" -> stringResource(R.string.accounts_attention_reconnect)
        "push_degraded",
        "push_lapsed" -> stringResource(R.string.accounts_attention_push)
        else -> stringResource(R.string.accounts_attention_generic)
    }

/** A short block of prose carrying a tone. Local twin of the diagnostics screen's, same shape. */
@Composable
private fun Note(text: String, tone: PaneTone) {
    PlMailPane(modifier = Modifier.fillMaxWidth(), tone = tone) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = PlMailTheme.colors.inkSoft,
            modifier = Modifier.padding(PlMailTheme.spacing.small),
        )
    }
}
