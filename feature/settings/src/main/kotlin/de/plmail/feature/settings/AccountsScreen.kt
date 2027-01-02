package de.plmail.feature.settings

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PersonAddAlt
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.plmail.core.data.AccountSummary
import de.plmail.core.data.WebPages
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.jmap.protocol.SharedMailboxCapability
import de.plmail.jmap.protocol.SharedMailboxCapability.Ownership
import java.util.Date

/**
 * The mailboxes behind one credential (#218): a short list, and a page per account.
 *
 * **One line and one bar per account.** It used to be a screen per account — server address,
 * arrows, two links, a backfill sentence and a switch, seven times over. Now each row says the one
 * thing that differs between accounts: how far back this phone reaches, against how far back the
 * server does. Everything else is one tap deeper, on the account's own page.
 *
 * **Time, not counts.** The bar runs from the oldest mail on the server to today, filled as far
 * back as the phone holds. A count would sit near empty on every large mailbox, because the app
 * pages older mail in as the list scrolls; "how far back can I search" is the question this screen
 * is opened about.
 *
 * **Warnings first, the order on request.** An account that has stopped working is the most
 * important thing here, so it is a banner over the list rather than a line inside a row. The order
 * matters (the top account is where new mail and new labels start) but is set rarely, so the arrows
 * appear only after "Order", and the explanation with them.
 */
@Composable
fun AccountsScreen(onBack: () -> Unit, viewModel: AccountsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val uriHandler = LocalUriHandler.current
    val openWeb =
        state.webAppBase?.let { base -> { path: String -> uriHandler.openUri(base + path) } }

    var openKey by rememberSaveable { mutableStateOf<String?>(null) }
    var addressesOf by rememberSaveable { mutableStateOf<String?>(null) }
    var sorting by rememberSaveable { mutableStateOf(false) }
    val now = remember { System.currentTimeMillis() }

    // An account's sending addresses, opened from its page (#119).
    state.accounts
        .firstOrNull { it.accountKey == addressesOf }
        ?.let { account ->
            SendingAddressesScreen(
                accountKey = account.accountKey,
                accountName = account.name,
                accountColor = account.paint(),
                onBack = { addressesOf = null },
            )
            return
        }

    state.accounts
        .firstOrNull { it.accountKey == openKey }
        ?.let { account ->
            BackHandler { openKey = null }
            AccountPage(
                account = account,
                isDefault = state.accounts.firstOrNull()?.accountKey == account.accountKey,
                now = now,
                onNotifying = { viewModel.setNotifying(account.accountKey, it) },
                onShowLabels = { viewModel.setShowLabels(account.accountKey, it) },
                onAddresses = { addressesOf = account.accountKey },
                openWeb = openWeb,
                onBack = { openKey = null },
            )
            return
        }

    if (sorting) BackHandler { sorting = false }

    AccountsListPage(
        accounts = state.accounts,
        sorting = sorting,
        now = now,
        onSorting = { sorting = it },
        onOpen = { openKey = it },
        onMove = viewModel::move,
        openWeb = openWeb,
        onBack = onBack,
    )
}

/** The list: warnings, then one row per account, or the same rows with arrows while sorting. */
@Composable
internal fun AccountsListPage(
    accounts: List<AccountSummary>,
    sorting: Boolean,
    now: Long,
    onSorting: (Boolean) -> Unit,
    onOpen: (String) -> Unit,
    onMove: (String, Int) -> Unit,
    openWeb: ((String) -> Unit)?,
    onBack: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.accounts_title),
        onBack = onBack,
        actions = {
            if (accounts.size > 1) {
                TextButton(
                    onClick = { onSorting(!sorting) },
                    modifier = Modifier.heightIn(min = PlMailTheme.spacing.touchTarget),
                ) {
                    Text(
                        stringResource(
                            if (sorting) R.string.accounts_order_done else R.string.accounts_order
                        )
                    )
                }
            }
        },
    ) {
        if (accounts.isEmpty()) {
            Text(
                text = stringResource(R.string.accounts_none),
                style = MaterialTheme.typography.bodyMedium,
                color = PlMailTheme.colors.inkMuted,
            )
            return@SettingsPage
        }

        if (sorting) {
            // Said once, and only here: the reason to arrange the list at all.
            Text(
                text = stringResource(R.string.accounts_order_explains),
                style = MaterialTheme.typography.bodySmall,
                color = PlMailTheme.colors.inkMuted,
                modifier = Modifier.padding(horizontal = PlMailTheme.spacing.tiny),
            )
        } else {
            accounts
                .filter { it.serverWindow?.needsAttention == true }
                .forEach { Warning(it, onFix = it.fixOn(openWeb)) }
        }

        Group {
            accounts.forEachIndexed { index, account ->
                if (index > 0) Hairline()
                AccountRow(
                    account = account,
                    isDefault = index == 0,
                    now = now,
                    sorting = sorting,
                    isFirst = index == 0,
                    isLast = index == accounts.lastIndex,
                    onOpen = { onOpen(account.accountKey) },
                    onMove = { by -> onMove(account.accountKey, by) },
                )
            }
        }

        // One server behind them all today; said once rather than on every row.
        accounts
            .map { it.server }
            .distinct()
            .singleOrNull()
            ?.let { server ->
                Text(
                    text = stringResource(R.string.accounts_all_on, server.hostOf()),
                    style = MaterialTheme.typography.bodySmall,
                    color = PlMailTheme.colors.inkMuted,
                    modifier = Modifier.padding(horizontal = PlMailTheme.spacing.tiny),
                )
            }
    }
}

@Composable
private fun AccountRow(
    account: AccountSummary,
    isDefault: Boolean,
    now: Long,
    sorting: Boolean,
    isFirst: Boolean,
    isLast: Boolean,
    onOpen: () -> Unit,
    onMove: (Int) -> Unit,
) {
    val colors = PlMailTheme.colors
    val line = account.reachLine()

    Row(
        modifier =
            Modifier.fillMaxWidth()
                .heightIn(min = 72.dp)
                .then(
                    if (sorting) Modifier
                    else Modifier.clickable(role = Role.Button, onClick = onOpen)
                )
                .padding(start = PlMailTheme.spacing.medium, end = PlMailTheme.spacing.small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.medium),
    ) {
        Initial(account, size = 36.dp)

        Column(
            modifier = Modifier.weight(1f).padding(vertical = PlMailTheme.spacing.small),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = account.name,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (isDefault) DefaultBadge()
            }
            Text(
                text = line.text,
                style = MaterialTheme.typography.bodySmall,
                color = if (line.isWarning) colors.warning else colors.inkMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TimeBar(account, now = now, height = 5.dp, modifier = Modifier.padding(top = 3.dp))
        }

        if (sorting) {
            IconButton(onClick = { onMove(-1) }, enabled = !isFirst) {
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowUp,
                    contentDescription = stringResource(R.string.accounts_move_up, account.name),
                    tint = if (isFirst) colors.inkFaint else colors.inkSoft,
                )
            }
            IconButton(onClick = { onMove(1) }, enabled = !isLast) {
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.accounts_move_down, account.name),
                    tint = if (isLast) colors.inkFaint else colors.inkSoft,
                )
            }
        } else {
            if (!account.isNotifying) {
                Icon(
                    imageVector = Icons.Outlined.NotificationsOff,
                    contentDescription = stringResource(R.string.accounts_muted),
                    tint = colors.inkMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = colors.inkFaint,
            )
        }
    }
}

/** One account's page: how far back it reaches, and what can be set for it. */
@Composable
internal fun AccountPage(
    account: AccountSummary,
    isDefault: Boolean,
    now: Long,
    onNotifying: (Boolean) -> Unit,
    onAddresses: () -> Unit,
    openWeb: ((String) -> Unit)?,
    onBack: () -> Unit,
    onShowLabels: (Boolean) -> Unit = {},
) {
    val colors = PlMailTheme.colors

    SettingsPage(title = "", onBack = onBack) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.medium),
            modifier = Modifier.padding(horizontal = PlMailTheme.spacing.tiny),
        ) {
            Initial(account, size = 56.dp)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = account.name,
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text =
                        listOfNotNull(
                                if (isDefault) stringResource(R.string.accounts_default_long)
                                else null,
                                account.shared?.ownershipLabel(),
                                account.server.hostOf(),
                            )
                            .joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkMuted,
                )
            }
        }

        if (account.serverWindow?.needsAttention == true) {
            Warning(account, onFix = account.fixOn(openWeb))
        }

        Group(heading = stringResource(R.string.accounts_on_device)) {
            Reach(account, now)
        }

        Group {
            NotifyRow(account, onNotifying)
            // Whether its labels join the person's own list, as on the web (#293).
            account.showLabels?.let { shown ->
                Hairline()
                SwitchRow(
                    icon = Icons.AutoMirrored.Outlined.Label,
                    title = stringResource(R.string.accounts_show_labels),
                    summary = stringResource(R.string.accounts_show_labels_summary),
                    checked = shown,
                    onChange = onShowLabels,
                )
            }
            // A shared mailbox's addresses are its managers' to edit (#193).
            if (account.shared?.manage != false) {
                Hairline()
                SettingsRow(
                    icon = Icons.Outlined.AlternateEmail,
                    title = stringResource(R.string.addresses_open),
                    onClick = onAddresses,
                )
            }
        }

        if (!account.isNotifying) {
            // A muted account still syncs and still shows a badge on the list; without this
            // "notifications off" is indistinguishable from push being broken.
            Text(
                text = stringResource(R.string.accounts_muted_explains),
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkMuted,
                modifier = Modifier.padding(horizontal = PlMailTheme.spacing.tiny),
            )
        }

        // Settings only the web has (#121): services, folders, Gmailify, instant delivery.
        if (openWeb != null && account.accountId.isNotBlank()) {
            Group(heading = stringResource(R.string.accounts_on_the_web)) {
                SettingsRow(
                    icon = Icons.AutoMirrored.Outlined.OpenInNew,
                    title = stringResource(R.string.accounts_on_web),
                    summary = stringResource(R.string.accounts_on_web_summary),
                    onClick = { openWeb(WebPages.ACCOUNTS) },
                    leavesApp = true,
                )
                // Sharing one's own mailbox (#226, pl_mail#1094) has no JMAP method. The link opens
                // the account's share dialog on the web (#231, pl_mail#1105); an older server
                // shows the accounts list, where the account's menu has Share.
                if (account.shareable) {
                    Hairline()
                    SettingsRow(
                        icon = Icons.Outlined.PersonAddAlt,
                        title = stringResource(R.string.accounts_share),
                        summary = stringResource(R.string.accounts_share_summary),
                        onClick = { openWeb(WebPages.share(account.accountId)) },
                        leavesApp = true,
                    )
                }
            }
        }
    }
}

/** The account page's bar, large and labelled at both ends, with what it means underneath. */
@Composable
private fun Reach(account: AccountSummary, now: Long) {
    val colors = PlMailTheme.colors
    val window = account.serverWindow

    Column(
        modifier = Modifier.fillMaxWidth().padding(PlMailTheme.spacing.medium),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text =
                    account.oldestCachedAt?.let {
                        stringResource(R.string.accounts_reach_back_to, monthYear(it))
                    } ?: stringResource(R.string.accounts_reach_nothing),
                style = MaterialTheme.typography.titleLarge,
                color = colors.ink,
                modifier = Modifier.weight(1f),
            )
            Text(
                text =
                    pluralStringResource(
                        R.plurals.accounts_window_messages,
                        account.cachedMessages,
                        account.cachedMessages,
                    ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkMuted,
            )
        }

        TimeBar(account, now = now, height = 8.dp)

        account.serverOldestAt?.let { since ->
            Row {
                Text(
                    text = stringResource(R.string.accounts_server_from, year(since)),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkMuted,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(R.string.accounts_today),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkMuted,
                )
            }
        }

        Text(
            text =
                stringResource(
                    if (window?.backfillPending == true) R.string.accounts_reach_pending
                    else R.string.accounts_reach_scroll
                ),
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkMuted,
        )
    }
}

@Composable
private fun SwitchRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    summary: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    val colors = PlMailTheme.colors

    Row(
        modifier =
            Modifier.fillMaxWidth()
                .heightIn(min = PlMailTheme.spacing.touchTarget + 8.dp)
                .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
                .padding(horizontal = PlMailTheme.spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.medium),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = colors.accent)
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, color = colors.ink)
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkMuted,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors =
                SwitchDefaults.colors(
                    checkedThumbColor = colors.onAccent,
                    checkedTrackColor = colors.accent,
                    uncheckedTrackColor = colors.sunken,
                    uncheckedBorderColor = colors.line,
                ),
        )
    }
}

@Composable
private fun NotifyRow(account: AccountSummary, onNotifying: (Boolean) -> Unit) {
    val colors = PlMailTheme.colors
    val label = stringResource(R.string.accounts_notify_a11y, account.name)

    Row(
        modifier =
            Modifier.fillMaxWidth()
                .heightIn(min = PlMailTheme.spacing.touchTarget + 8.dp)
                .padding(horizontal = PlMailTheme.spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.medium),
    ) {
        Icon(
            imageVector = Icons.Outlined.NotificationsNone,
            contentDescription = null,
            tint = colors.accent,
        )
        Text(
            text = stringResource(R.string.accounts_notify),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.ink,
            // The switch carries the semantics, naming the account the label cannot.
            modifier = Modifier.weight(1f).clearAndSetSemantics {},
        )
        Switch(
            checked = account.isNotifying,
            onCheckedChange = onNotifying,
            colors =
                SwitchDefaults.colors(
                    checkedThumbColor = colors.onAccent,
                    checkedTrackColor = colors.accent,
                    uncheckedTrackColor = colors.sunken,
                    uncheckedBorderColor = colors.line,
                ),
            modifier = Modifier.semantics { contentDescription = label },
        )
    }
}

/**
 * An account that has stopped working, over the list and on its page.
 *
 * Written from the server's attention *token* rather than its card: the web's health cards are
 * translated Twig with routes attached, which a phone can use neither of.
 */
@Composable
private fun Warning(account: AccountSummary, onFix: (() -> Unit)?) {
    val colors = PlMailTheme.colors

    Row(
        modifier =
            Modifier.fillMaxWidth()
                .background(colors.warningSoft, RoundedCornerShape(16.dp))
                .padding(start = PlMailTheme.spacing.medium, end = PlMailTheme.spacing.small)
                .heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.medium),
    ) {
        Icon(
            imageVector = Icons.Outlined.WarningAmber,
            contentDescription = null,
            tint = colors.warning,
        )
        Column(modifier = Modifier.weight(1f).padding(vertical = PlMailTheme.spacing.small)) {
            Text(
                text =
                    stringResource(
                        R.string.accounts_warning,
                        account.name,
                        account.attentionShort(),
                    ),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.ink,
            )
            // Not theirs to fix (#225): who has to, instead of a button that leads nowhere.
            account.whoRepairs()?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkMuted,
                )
            }
        }
        onFix?.let {
            TextButton(
                onClick = it,
                modifier = Modifier.heightIn(min = PlMailTheme.spacing.touchTarget),
            ) {
                Text(stringResource(R.string.accounts_fix), color = colors.warning)
            }
        }
    }
}

/**
 * How far back the phone reaches, against the server: oldest on the server at the left, today at
 * the right, filled from today back to the phone's oldest message.
 *
 * A hatched left end while the server is still fetching older mail, because its oldest date is then
 * only the oldest *so far*. No bar at all until the server's date is known, rather than one drawn
 * against a guess.
 */
@Composable
private fun TimeBar(account: AccountSummary, now: Long, height: Dp, modifier: Modifier = Modifier) {
    val since = account.serverOldestAt ?: return
    val colors = PlMailTheme.colors
    val paint = account.paint()
    val faded = account.serverWindow?.needsAttention == true
    val pending = account.serverWindow?.backfillPending == true
    val hatch = colors.lineStrong
    // While the server is still fetching, its oldest date is only the oldest *so far*: the known
    // span gets the bar's right part and the hatched part stays visible, so "everything fetched
    // so far is on the phone" never draws as a full bar.
    val reach =
        reachFraction(account.oldestCachedAt, since, now) * if (pending) 1f - HATCHED else 1f

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(height)
                .clip(RoundedCornerShape(height / 2))
                .background(colors.sunken)
    ) {
        if (pending) {
            Box(
                Modifier.fillMaxWidth(HATCHED).fillMaxHeight().drawBehind {
                    val step = 6.dp.toPx()
                    var x = -size.height
                    while (x < size.width) {
                        drawLine(
                            hatch,
                            Offset(x, size.height),
                            Offset(x + size.height, 0f),
                            strokeWidth = 1.5.dp.toPx(),
                        )
                        x += step
                    }
                }
            )
        }
        if (reach > 0f) {
            Box(
                Modifier.align(Alignment.CenterEnd)
                    .fillMaxWidth(reach)
                    .fillMaxHeight()
                    .background(if (faded) paint.copy(alpha = 0.4f) else paint)
            )
        }
    }
}

/** The share of the server's span, from today backwards, that the phone holds. */
internal fun reachFraction(phoneOldest: Long?, serverOldest: Long, now: Long): Float {
    phoneOldest ?: return 0f
    val span = (now - serverOldest).coerceAtLeast(1)

    return ((now - phoneOldest).toFloat() / span).coerceIn(0f, 1f)
}

private class ReachLine(val text: String, val isWarning: Boolean)

/** The row's one line: what is wrong, or how far back the phone reaches and whether more is due. */
@Composable
private fun AccountSummary.reachLine(): ReachLine {
    val window = serverWindow
    if (window?.needsAttention == true) return ReachLine(attentionShort(), isWarning = true)

    // Whose it is comes first on a shared mailbox (#225), so the row says it without opening.
    val owner = shared?.ownershipLabel()

    val oldest =
        oldestCachedAt
            ?: return ReachLine(
                listOfNotNull(owner, stringResource(R.string.accounts_reach_nothing))
                    .joinToString(" · "),
                isWarning = false,
            )
    val since = serverOldestAt
    val complete = window?.backfillPending == false && since != null && oldest <= since + DAY_MILLIS

    val text =
        when {
            complete -> stringResource(R.string.accounts_reach_all, year(oldest))
            window?.backfillPending == true ->
                stringResource(R.string.accounts_reach_more_coming, monthYear(oldest))
            else -> stringResource(R.string.accounts_reach_back_to, monthYear(oldest))
        }

    return ReachLine(listOfNotNull(owner, text).joinToString(" · "), isWarning = false)
}

/**
 * The repair button's action: the web page this person fixes [AccountSummary] on (#225), or null
 * when there is none for them, or no web to open.
 */
private fun AccountSummary.fixOn(openWeb: ((String) -> Unit)?): (() -> Unit)? {
    val web = openWeb ?: return null
    val page = repairPage ?: return null

    return { web(page) }
}

/** Who has to fix a shared mailbox this person cannot (#225), or null when they can. */
@Composable
private fun AccountSummary.whoRepairs(): String? {
    val shared = shared ?: return null
    if (repairPage != null) return null

    return when (val ownership = shared.ownership) {
        Ownership.Organisation -> stringResource(R.string.accounts_repair_by_manager)
        is Ownership.Person -> stringResource(R.string.accounts_repair_by_owner, ownership.name)
        Ownership.Unnamed -> stringResource(R.string.accounts_repair_by_owner_unnamed)
    }
}

/**
 * Whose a shared mailbox is, where the app names it (#225): the owner, or "Organisation mailbox"
 * for one nobody owns. Never blank: a mailbox the server names no owner for is "Shared with you".
 */
@Composable
internal fun SharedMailboxCapability.ownershipLabel(): String =
    when (val ownership = ownership) {
        Ownership.Organisation -> stringResource(R.string.accounts_organisation_mailbox)
        is Ownership.Person -> stringResource(R.string.accounts_shared_by, ownership.name)
        Ownership.Unnamed -> stringResource(R.string.accounts_shared_with_you)
    }

/** A few words for the list; the account page and the web say the rest. */
@Composable
private fun AccountSummary.attentionShort(): String =
    when (serverWindow?.attentionKind) {
        "account_reconnect" -> stringResource(R.string.accounts_attention_reconnect_short)
        "push_degraded",
        "push_lapsed" -> stringResource(R.string.accounts_attention_push_short)
        else -> stringResource(R.string.accounts_attention_generic_short)
    }

/** The account's first letter on its web colour. */
@Composable
private fun Initial(account: AccountSummary, size: Dp) {
    Box(
        modifier = Modifier.size(size).background(account.paint(), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = account.name.take(1).uppercase(),
            style =
                if (size > 40.dp) MaterialTheme.typography.titleLarge
                else MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = PlMailTheme.colors.onAvatar,
        )
    }
}

@Composable
internal fun DefaultBadge() {
    Text(
        text = stringResource(R.string.accounts_default),
        style = MaterialTheme.typography.labelSmall,
        color = PlMailTheme.colors.accent,
        modifier =
            Modifier.background(PlMailTheme.colors.accentSoft, RoundedCornerShape(8.dp))
                .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

@Composable
private fun Hairline() {
    Box(
        Modifier.fillMaxWidth()
            .padding(start = PlMailTheme.spacing.medium)
            .height(1.dp)
            .background(PlMailTheme.colors.line)
    )
}

/** The account's colour for the theme on screen, as the web picks it; the accent where unknown. */
@Composable
internal fun AccountSummary.paint(): Color {
    val colors = PlMailTheme.colors
    val hex = if (colors.isDark) darkColor ?: color else color

    return hex?.let(::parseHex) ?: colors.accent
}

private fun parseHex(hex: String): Color? =
    hex.removePrefix("#")
        .takeIf { it.length == 6 }
        ?.toLongOrNull(16)
        ?.let { Color(0xFF000000 or it) }

/** "April 2016", in the phone's language. */
@Composable private fun monthYear(epochMillis: Long): String = formatted(epochMillis, "MMMMyyyy")

@Composable private fun year(epochMillis: Long): String = formatted(epochMillis, "yyyy")

@Composable
private fun formatted(epochMillis: Long, skeleton: String): String {
    val locale = LocalLocale.current.platformLocale
    val pattern = DateFormat.getBestDateTimePattern(locale, skeleton)

    return java.text.SimpleDateFormat(pattern, locale).format(Date(epochMillis))
}

/** `https://mail.example.org/` → `mail.example.org`. */
private fun String.hostOf(): String = substringAfter("://").substringBefore('/')

private const val HATCHED = 0.14f
private const val DAY_MILLIS = 86_400_000L
