package de.plmail.feature.mail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Drafts
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FilterAlt
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Report
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.Swipe
import androidx.compose.material.icons.outlined.Tab
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.plmail.core.data.AccountLabels
import de.plmail.core.data.Label
import de.plmail.core.data.MailCategory
import de.plmail.core.data.MailTab
import de.plmail.core.data.MailView
import de.plmail.core.data.SidebarSections
import de.plmail.core.data.within
import de.plmail.core.designsystem.PlMailDivider
import de.plmail.core.designsystem.PlMailLabelColor
import de.plmail.core.designsystem.PlMailSurface
import de.plmail.core.designsystem.PlMailSurfaceKind
import de.plmail.core.designsystem.PlMailTheme

/**
 * The label list, as the app's navigation.
 *
 * One row per label rather than per mailbox: the collapsing happens in `:core:data`, so what
 * arrives here is already the list the user believes they have. See `Labels.kt` for why that must
 * never be done by matching names.
 *
 * Flat, with nested labels drawn as `Work/Invoices`. A tree with disclosure triangles hides the
 * label somebody is looking for behind a control they have to remember to open, and mail labels are
 * two deep at most in practice.
 *
 * ## Three groups, which is the shape rather than a decoration
 *
 * The inbox and its categories, then **Important**, then **Labels**. This used to be one
 * undifferentiated column with a hairline in it, and the trouble was not that anything was in the
 * wrong place — it was that Starred, Trash and Sent sat in the same run as thirty labels somebody
 * made, so the five rows they use constantly were found by scanning. Gmail's drawer groups for the
 * same reason. See [de.plmail.core.data.sidebarSections], which owns the split, and note that the
 * middle group's membership is the user's: the default is five roles and every one of them can be
 * moved out, which is why the heading says Important and not System.
 *
 * **The inbox categories live at the top, in the Inbox row's place**, and that placement is Gmail's
 * rather than an invention. Gmail on Android does not put its tabs over the list — that is the web
 * — it puts them in the drawer above everything else. It also happens to be the only place they can
 * go here: this app's navigation *is* a list of destinations, and a tab strip over the list would
 * be a second navigation control disagreeing with the first about where the user is.
 *
 * **There is no whole-inbox row where the categories are drawn.** It used to sit above them and be
 * where the app opened, so every launch landed on the one list the tabs exist to break up. Gmail's
 * Inbox *becomes* Primary when tabs are on and so does this one: see [MailView], and
 * [de.plmail.core.data.FeedRepository.category] for how Primary stays honest on a plMail that
 * classifies nothing. On such a server there are no category rows and the Inbox label keeps its
 * own, which is the same destination under the name that is true there.
 */
@Composable
fun LabelSidebar(
    sections: SidebarSections,
    /**
     * Whether to draw the category rows at all.
     *
     * False on a plMail that predates the extension, where every conversation's category is null
     * and all five destinations would be permanently empty. Five dead rows in a drawer is worse
     * than no rows: it says the server has a feature it does not have, and the only way to find out
     * is to open each one. The Inbox row is drawn instead, and means the same list.
     */
    showCategories: Boolean,
    /**
     * The inbox tabs, in the order the strip draws them.
     *
     * The reader's own arrangement where the server serves it — switched-off built-ins left out,
     * their own tabs in among the five where they put them — and the five built-ins in their usual
     * order where it does not. See [de.plmail.core.data.InboxTabRepository.strip].
     */
    tabs: List<MailTab>,
    /**
     * Which tabs hold mail, by key, as the local cache sees it.
     *
     * The web's own rule, and worth copying exactly so the phone and the browser show the same tabs
     * rather than each being defensibly different: Primary is always drawn, a tab is drawn while it
     * holds a conversation, and the one being *read* survives its own emptying until the user
     * navigates away — otherwise archiving the last promotion pulls the list out from under the
     * person reading it. The reader's own tabs obey the same rule, as they do on the web.
     */
    populatedTabs: Set<String>,
    /**
     * Which tabs have mail that has arrived and never been looked at, by key.
     *
     * Drawn as a dot rather than a number, for the reason the rows carry no count: the device can
     * honestly say *that* something arrived without being able to say how much the server thinks
     * there is. The same signal [de.plmail.core.data.CategoryDigest] puts at the top of Primary.
     */
    newTabs: Set<String>,
    selected: MailView,
    onSelect: (MailView) -> Unit,
    onCreate: () -> Unit,
    /** Whether the drawer is in the mode where a row's star moves it between the two groups. */
    isEditing: Boolean,
    onEditingChange: (Boolean) -> Unit,
    onImportantChange: (Label, Boolean) -> Unit,
    /**
     * Null where this install has no calendar, and then the row is not drawn at all.
     *
     * A callback rather than a boolean, because that is what makes the absence unforgeable: an
     * instance that publishes no calendars capability has nothing for the row to open, and a
     * disabled entry would say the feature is somewhere else rather than absent. `:feature:mail`
     * deliberately learns nothing about calendars beyond whether there is one — the screen behind
     * this is its own module, and a dependency from one feature onto another is what the module
     * boundary exists to prevent.
     */
    onCalendar: (() -> Unit)?,
    onPush: () -> Unit,
    onNotifications: () -> Unit,
    onDiagnostics: () -> Unit,
    onAppearance: () -> Unit,
    onGestures: () -> Unit,
    onAccounts: () -> Unit,
    modifier: Modifier = Modifier,
    /** End-to-end encryption on this device (#9). Defaulted, so callers that predate it compile. */
    onEncryption: () -> Unit = {},
    /** Settings → Templates (#116); null hides the row. */
    onTemplates: (() -> Unit)? = null,
    /** The web's Filters page, in the browser (#121); null hides the row. */
    onFilters: (() -> Unit)? = null,
    /** Contacts (#117); null hides the row, as for the calendar. */
    onContacts: (() -> Unit)? = null,
    /** Tasks (#130); null hides the row, as for the calendar. */
    onTasks: (() -> Unit)? = null,
    /** The unified inboxes, one row each; empty for one inbox over every account. */
    inboxes: List<SidebarInbox> = emptyList(),
    /** Each account's own labels where the user lists them so (#108); null for one list. */
    accountLabels: List<AccountLabels>? = null,
) {
    // The user's sidebar density, where they have chosen one that differs from the
    // overall setting. Wrapping the whole drawer rather than its rows: the group
    // headings, the row heights and the "New label" button all read the same
    // scale, and a density that moved only the rows would leave them sitting at
    // gaps chosen for a different one.
    PlMailSurface(PlMailSurfaceKind.SIDEBAR) {
        SidebarContent(
            sections = sections,
            showCategories = showCategories,
            tabs = tabs,
            inboxes = inboxes,
            populatedTabs = populatedTabs,
            newTabs = newTabs,
            selected = selected,
            onSelect = onSelect,
            onCreate = onCreate,
            isEditing = isEditing,
            onEditingChange = onEditingChange,
            onImportantChange = onImportantChange,
            onCalendar = onCalendar,
            onPush = onPush,
            onNotifications = onNotifications,
            onDiagnostics = onDiagnostics,
            onAppearance = onAppearance,
            onGestures = onGestures,
            onAccounts = onAccounts,
            onEncryption = onEncryption,
            onTemplates = onTemplates,
            onFilters = onFilters,
            onContacts = onContacts,
            onTasks = onTasks,
            modifier = modifier,
            accountLabels = accountLabels,
        )
    }
}

@Composable
private fun SidebarContent(
    sections: SidebarSections,
    showCategories: Boolean,
    tabs: List<MailTab>,
    populatedTabs: Set<String>,
    newTabs: Set<String>,
    selected: MailView,
    onSelect: (MailView) -> Unit,
    onCreate: () -> Unit,
    isEditing: Boolean,
    onEditingChange: (Boolean) -> Unit,
    onImportantChange: (Label, Boolean) -> Unit,
    onCalendar: (() -> Unit)?,
    onPush: () -> Unit,
    onNotifications: () -> Unit,
    onDiagnostics: () -> Unit,
    onAppearance: () -> Unit,
    onGestures: () -> Unit,
    onAccounts: () -> Unit,
    onEncryption: () -> Unit,
    onTemplates: (() -> Unit)?,
    onFilters: (() -> Unit)?,
    onContacts: (() -> Unit)?,
    onTasks: (() -> Unit)?,
    modifier: Modifier,
    inboxes: List<SidebarInbox>,
    accountLabels: List<AccountLabels>?,
) {
    val theme = PlMailTheme.values

    // Which accounts are open (#108). Any number at once, as on the web; kept
    // across a rotation, and every one closed to begin with so the drawer opens
    // as short as it was.
    var openAccounts by rememberSaveable { mutableStateOf(listOf<String>()) }

    // Before the first sync there is no list to draw, and an empty drawer with a
    // "New label" button under it reads as an account with no mailboxes rather
    // than as one that has not been read yet.
    if (sections.isEmpty) {
        EmptySidebar(modifier)
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize().padding(horizontal = theme.spacing.small),
        verticalArrangement = Arrangement.spacedBy(theme.spacing.hair),
    ) {
        item { SidebarTitle(isEditing = isEditing, onEditingChange = onEditingChange) }

        // The categories *are* the inbox where the server classifies, so there is
        // no whole-inbox row beside them: that would be a sixth destination
        // holding the union of the other five, which is the list this navigation
        // was reorganised to stop opening on.
        if (inboxes.isNotEmpty()) {
            inboxRows(
                inboxes = inboxes,
                showCategories = showCategories,
                tabs = tabs,
                selected = selected,
                onSelect = onSelect,
            )
        } else if (showCategories) {
            items(
                items = tabs.filter { it.key in populatedTabs || selected == it.view },
                // The built-ins keep the keys they have always had, so a server
                // gaining the extension does not recompose the rows it already drew.
                key = { tab -> tab.builtIn?.let { "category:${it.wire}" } ?: "tab:${tab.key}" },
            ) { tab ->
                SidebarRow(
                    selected = selected == tab.view,
                    onClick = { onSelect(tab.view) },
                    icon = tab.icon(),
                    text = tab.displayName(),
                    // No count: the only number this device could show is how
                    // many unread of that category it has *paged*, and a badge
                    // that disagreed with the web's would be worse than no badge
                    // — the server publishes no per-category total over JMAP.
                    // What it shows instead is a dot for mail that has arrived
                    // and not been looked at, which is a claim it can keep.
                    hasNew = tab.key in newTabs,
                )
            }
        } else {
            sections.inbox?.let { inbox ->
                item(key = "label:${inbox.key}") {
                    SidebarRow(
                        selected = selected.selects(inbox),
                        onClick = { onSelect(MailView.Labelled(inbox)) },
                        icon = inbox.icon(),
                        tint = PlMailLabelColor.fromWire(inbox.color),
                        text = inbox.displayName(),
                        badge = inbox.unreadThreads,
                    )
                }
            }
        }

        // The heading is drawn while editing even with nothing under it, because
        // that is the state somebody has to be able to get *out* of: a group
        // emptied to nothing with its heading gone would leave no target to star
        // a label back into.
        if (sections.important.isNotEmpty() || isEditing) {
            item { GroupHeading(stringResource(R.string.sidebar_important)) }

            if (sections.important.isEmpty()) {
                item { GroupHint(stringResource(R.string.sidebar_important_empty)) }
            }

            labelRows(
                labels = sections.important,
                selected = selected,
                onSelect = onSelect,
                isEditing = isEditing,
                isImportant = true,
                onImportantChange = onImportantChange,
            )
        }

        if (sections.other.isNotEmpty()) {
            item { GroupHeading(stringResource(R.string.sidebar_labels)) }

            labelRows(
                labels = sections.other,
                selected = selected,
                onSelect = onSelect,
                isEditing = isEditing,
                isImportant = false,
                onImportantChange = onImportantChange,
            )
        }

        // Each account with its own labels under it (#108). Not while the
        // drawer is being arranged: the star there moves a label between the
        // two groups above, which an account's own label is in neither of.
        if (accountLabels != null && !isEditing) {
            accountLabels.forEach { account ->
                val isOpen = account.accountKey in openAccounts

                item(key = "account:${account.accountKey}") {
                    AccountHeading(
                        name = account.name,
                        isOpen = isOpen,
                        onToggle = {
                            openAccounts =
                                if (isOpen) openAccounts - account.accountKey
                                else openAccounts + account.accountKey
                        },
                    )
                }

                if (isOpen) {
                    if (account.labels.isEmpty()) {
                        item(key = "account-empty:${account.accountKey}") {
                            GroupHint(stringResource(R.string.sidebar_account_no_labels))
                        }
                    }

                    items(items = account.labels, key = { "label:${it.feedId}" }) { label ->
                        SidebarRow(
                            selected = selected.selects(label),
                            onClick = { onSelect(MailView.Labelled(label)) },
                            icon = label.icon(),
                            tint = PlMailLabelColor.fromWire(label.color),
                            // Nested as on the account: the leaf, indented by
                            // its depth, under the parent drawn above it.
                            text = label.name,
                            indent = theme.spacing.large * label.path.count { it == '/' },
                            badge = label.unreadThreads,
                            sharedMark =
                                if (label.isShared)
                                    stringResource(R.string.sidebar_label_shared_a11y)
                                else null,
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = theme.spacing.small),
                horizontalArrangement = Arrangement.Start,
            ) {
                // 48dp, and no density exception. The rows above take one --
                // see `PlMailDensity.sidebarRowHeight` -- because each is the
                // full width of the drawer and reached in a list that is
                // scrolled rather than aimed at. This is a button: small,
                // isolated, and exactly the kind of control `touchTarget`
                // exists to protect. Material's own TextButton is 40dp high,
                // which an audit of the semantics tree flagged at every density.
                TextButton(
                    onClick = onCreate,
                    modifier = Modifier.heightIn(min = theme.spacing.touchTarget),
                ) {
                    Icon(imageVector = Icons.Filled.Add, contentDescription = null)
                    Text(
                        text = stringResource(R.string.label_new),
                        modifier = Modifier.padding(start = theme.spacing.small),
                    )
                }
            }
        }

        item {
            // Below the labels and below the rule, because none of these is one.
            // Appearance sits above diagnostics because it is the one people go
            // looking for; diagnostics is the one they need at the moment
            // something is wrong, which is not a moment they browse for.
            PlMailDivider(
                modifier = Modifier.padding(vertical = theme.spacing.small),
                startIndent = theme.spacing.large,
            )

            // First under the rule, because it is a *place* like the labels
            // above it and the four below are settings. It is the only entry
            // here that draws mail's peer rather than something about mail.
            onCalendar?.let { open ->
                SidebarRow(
                    selected = false,
                    onClick = open,
                    icon = Icons.Outlined.CalendarMonth,
                    text = stringResource(R.string.calendar),
                )
            }

            // A place too, the calendar's neighbour: the people the mail is with.
            onContacts?.let { open ->
                SidebarRow(
                    selected = false,
                    onClick = open,
                    icon = Icons.Outlined.Contacts,
                    text = stringResource(R.string.contacts),
                )
            }

            // A place as well: what there is to do, beside when and with whom (#130).
            onTasks?.let { open ->
                SidebarRow(
                    selected = false,
                    onClick = open,
                    icon = Icons.Outlined.TaskAlt,
                    text = stringResource(R.string.tasks),
                )
            }

            SidebarRow(
                selected = false,
                onClick = onAccounts,
                icon = Icons.Outlined.AccountCircle,
                text = stringResource(R.string.accounts),
            )

            SidebarRow(
                selected = false,
                onClick = onEncryption,
                icon = Icons.Outlined.Lock,
                text = stringResource(R.string.encryption),
            )

            onTemplates?.let { open ->
                SidebarRow(
                    selected = false,
                    onClick = open,
                    icon = Icons.AutoMirrored.Outlined.Article,
                    text = stringResource(R.string.templates),
                )
            }

            // Beside templates: both are about what mail says and where it goes.
            // It leaves the app, so the row says so to TalkBack as well as with
            // its icon -- a row that opens a browser unannounced is a surprise.
            onFilters?.let { open ->
                val leaves = stringResource(R.string.opens_in_browser)

                SidebarRow(
                    selected = false,
                    onClick = open,
                    icon = Icons.Outlined.FilterAlt,
                    text = stringResource(R.string.filters),
                    trailing = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                            contentDescription = leaves,
                            tint = PlMailTheme.colors.inkFaint,
                            modifier = Modifier.size(PlMailTheme.values.density.sidebarIconSize),
                        )
                    },
                )
            }

            SidebarRow(
                selected = false,
                onClick = onAppearance,
                icon = Icons.Outlined.Palette,
                text = stringResource(R.string.appearance),
            )

            // Under appearance and not inside it: what a swipe does is how the
            // app behaves, and it was looked for here before it was found there.
            SidebarRow(
                selected = false,
                onClick = onGestures,
                icon = Icons.Outlined.Swipe,
                text = stringResource(R.string.gestures),
            )

            // Directly above push, and that pairing is the point. The two answer
            // the opposite halves of "my phone is too quiet": this one is what
            // the user *chose* to hear about, push is whether anything can reach
            // the device at all. Somebody who has just found that every label is
            // switched off should not have to go looking for the other
            // explanation, or the reverse.
            SidebarRow(
                selected = false,
                onClick = onNotifications,
                icon = Icons.Outlined.Notifications,
                text = stringResource(R.string.notifications),
            )

            // Above diagnostics and below appearance: it is a setting people go
            // looking for -- "why is my phone not ringing" is answered by
            // choosing a transport, not by reading a report -- while diagnostics
            // is the screen they need once that has not worked.
            SidebarRow(
                selected = false,
                onClick = onPush,
                icon = Icons.Outlined.NotificationsActive,
                text = stringResource(R.string.push),
            )

            SidebarRow(
                selected = false,
                onClick = onDiagnostics,
                icon = Icons.Outlined.MonitorHeart,
                text = stringResource(R.string.diagnostics),
            )
        }
    }
}

/**
 * One group's labels.
 *
 * A `LazyListScope` extension rather than a composable, so the rows stay individual items: a
 * `Column` of thirty labels inside one item is one item as far as the list is concerned, and it
 * composes all of them to draw the two that are on screen.
 */
/**
 * One row per unified inbox (pl_mail#265), in the reader's order, as the web's sidebar draws them.
 *
 * The row opens the inbox's Primary, which is the whole of it where there are no tabs. The open
 * inbox's other tabs are listed under it, indented; the others fold theirs into the row's new-mail
 * dot, so the drawer stays short however many inboxes there are.
 */
private fun LazyListScope.inboxRows(
    inboxes: List<SidebarInbox>,
    showCategories: Boolean,
    tabs: List<MailTab>,
    selected: MailView,
    onSelect: (MailView) -> Unit,
) {
    inboxes.forEach { entry ->
        val id = entry.inbox.id
        val home = MailView.Category(MailCategory.PRIMARY, id)
        val isOpen = selected.inbox == id

        item(key = "inbox:$id") {
            SidebarRow(
                selected = selected == home,
                onClick = { onSelect(home) },
                icon = inboxIcon(entry.inbox.icon),
                text = entry.inbox.displayName(),
                badge = entry.unread,
                hasNew = !isOpen && entry.newTabs.isNotEmpty(),
            )
        }

        if (showCategories && isOpen) {
            items(
                items =
                    tabs.filter {
                        it.builtIn != MailCategory.PRIMARY &&
                            (it.key in entry.populatedTabs || selected == it.view.within(id))
                    },
                key = { tab -> "inbox:$id:${tab.key}" },
            ) { tab ->
                val view = tab.view.within(id)

                SidebarRow(
                    selected = selected == view,
                    onClick = { onSelect(view) },
                    icon = tab.icon(),
                    text = tab.displayName(),
                    hasNew = tab.key in entry.newTabs,
                    indent = PlMailTheme.spacing.large,
                )
            }
        }
    }
}

private fun LazyListScope.labelRows(
    labels: List<Label>,
    selected: MailView,
    onSelect: (MailView) -> Unit,
    isEditing: Boolean,
    isImportant: Boolean,
    onImportantChange: (Label, Boolean) -> Unit,
) {
    items(items = labels, key = { "label:${it.key}" }) { label ->
        SidebarRow(
            // Nothing is *navigated to* while editing, so nothing reads as
            // where you are either: a selected row that cannot be opened is
            // the drawer contradicting itself.
            selected = !isEditing && selected.selects(label),
            onClick = {
                if (isEditing) onImportantChange(label, !isImportant)
                else onSelect(MailView.Labelled(label))
            },
            icon = label.icon(),
            // The label's own colour on its glyph, which is the leading slot and
            // where Gmail puts its colour too. Not on the text: the sidebar
            // already uses ink weight and colour to say which row is selected,
            // and a coloured *label* would compete with that for the same
            // signal. The glyph is a mark, and a mark is what a colour is for.
            tint = PlMailLabelColor.fromWire(label.color),
            text = label.displayName(),
            badge = if (isEditing) 0 else label.unreadThreads,
            trailing =
                if (!isEditing) null
                else
                    ({
                        // Not a nested clickable: the whole row is the target,
                        // which is what makes this usable one-handed and what
                        // stops a 20dp star being the only way to hit it.
                        Icon(
                            imageVector =
                                if (isImportant) Icons.Filled.Star else Icons.Outlined.StarOutline,
                            contentDescription =
                                stringResource(
                                    if (isImportant) R.string.sidebar_unpin_a11y
                                    else R.string.sidebar_pin_a11y
                                ),
                            tint =
                                if (isImportant) PlMailTheme.colors.accent
                                else PlMailTheme.colors.inkMuted,
                            modifier = Modifier.size(PlMailTheme.density.sidebarIconSize),
                        )
                    }),
        )
    }
}

/** The drawer's name, and the way into rearranging what is under it. */
@Composable
private fun SidebarTitle(isEditing: Boolean, onEditingChange: (Boolean) -> Unit) {
    val theme = PlMailTheme.values

    Row(
        modifier =
            Modifier.fillMaxWidth()
                .padding(start = theme.spacing.large, end = theme.spacing.tiny)
                .padding(vertical = theme.spacing.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.drawer_title),
            style = MaterialTheme.typography.titleMedium,
            color = theme.colors.ink,
            modifier = Modifier.weight(1f),
        )

        // "Edit" is enough beside a heading somebody can see and far too little
        // read out on its own, so the spoken name says what it edits.
        val editDescription = stringResource(R.string.sidebar_customize_a11y)

        TextButton(
            onClick = { onEditingChange(!isEditing) },
            modifier =
                Modifier.semantics(mergeDescendants = true) {
                    contentDescription = editDescription
                },
        ) {
            Text(
                text =
                    stringResource(
                        if (isEditing) R.string.sidebar_customize_done
                        else R.string.sidebar_customize
                    )
            )
        }
    }
}

/** A group's name: quiet, and not a destination. */
@Composable
private fun GroupHeading(text: String) {
    val theme = PlMailTheme.values

    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = theme.colors.inkMuted,
        modifier =
            Modifier.padding(horizontal = theme.spacing.large)
                .padding(top = theme.spacing.medium, bottom = theme.spacing.tiny),
    )
}

/**
 * An account's name over its own labels (#108), and the way to show or hide them: the whole row is
 * the target, as a label's is.
 */
@Composable
private fun AccountHeading(name: String, isOpen: Boolean, onToggle: () -> Unit) {
    val theme = PlMailTheme.values

    Row(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(percent = 50))
                .clickable(onClick = onToggle)
                .heightIn(min = theme.density.sidebarRowHeight)
                .padding(horizontal = theme.spacing.large),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = theme.colors.inkMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )

        Icon(
            imageVector = if (isOpen) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
            contentDescription =
                stringResource(
                    if (isOpen) R.string.sidebar_account_hide_a11y
                    else R.string.sidebar_account_show_a11y
                ),
            tint = theme.colors.inkMuted,
            modifier = Modifier.size(theme.density.sidebarIconSize),
        )
    }
}

/** A line of explanation under a heading, for a group that is empty on purpose. */
@Composable
private fun GroupHint(text: String) {
    val theme = PlMailTheme.values

    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = theme.colors.inkMuted,
        modifier =
            Modifier.padding(horizontal = theme.spacing.large, vertical = theme.spacing.tiny),
    )
}

/**
 * One navigable row, so a label, a category and a settings entry are drawn by the same code.
 *
 * They are different kinds of destination and they must not *look* different: a category row with
 * its own spacing or its own selected treatment would read as a control rather than as a place to
 * go, which is the whole trouble with bolting tabs onto a drawer.
 *
 * **Written out rather than Material's `NavigationDrawerItem`**, which was what this used. That
 * component is a fixed 56dp with fixed padding whatever any density says, so the one setting people
 * reach for when a drawer shows too little did nothing at all to it — a compact plMail drawer held
 * about half the rows Gmail's does at the same setting. Everything else here is unchanged from what
 * it drew; only the box it draws in now answers to `PlMailDensity.sidebarRowHeight`.
 */
@Composable
private fun SidebarRow(
    selected: Boolean,
    onClick: () -> Unit,
    icon: ImageVector,
    text: String,
    tint: PlMailLabelColor? = null,
    badge: Int = 0,
    /**
     * Whether to mark this row as holding mail that has arrived and not been seen.
     *
     * A dot rather than a count, and it takes the badge slot rather than sitting beside it: two
     * marks in one row would have the reader working out which of them they are being told about. A
     * row never has both — the categories carry no count and the labels carry no dot.
     */
    hasNew: Boolean = false,
    /** Replaces the badge entirely, for the star the editing mode puts there. */
    trailing: (@Composable () -> Unit)? = null,
    /** How far in the row starts: a tab under its unified inbox. */
    indent: Dp = 0.dp,
    /**
     * Non-null marks the row as a label that is on another account too (#108), and says so to a
     * screen reader. Beside the count rather than in its place.
     */
    sharedMark: String? = null,
) {
    val theme = PlMailTheme.values
    val colored = tint?.let { theme.colors.labelColor(it) }

    // Resolved out here: the badge slot is not a composable scope a string
    // resource can be reached from once it is inside a `semantics` block.
    val newMailDescription = stringResource(R.string.category_has_new_a11y)

    // The label's colour wins over the accent even while selected, and that is
    // deliberate: selection is already said twice, by the container tint and by
    // the text, so the glyph is free to keep saying which label this is. Losing
    // the colour at the moment you are inside the label would be the one place
    // it could not be checked against the row chips.
    val iconColor = colored ?: if (selected) theme.colors.accent else theme.colors.inkMuted

    Row(
        modifier =
            Modifier.padding(start = indent)
                .fillMaxWidth()
                .clip(RoundedCornerShape(percent = 50))
                .background(if (selected) theme.colors.accentSoft else Color.Transparent)
                .clickable(onClick = onClick)
                .heightIn(min = theme.density.sidebarRowHeight)
                .padding(horizontal = theme.spacing.large),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconColor,
            modifier = Modifier.size(theme.density.sidebarIconSize),
        )

        Spacer(Modifier.width(theme.spacing.large))

        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) theme.colors.accent else theme.colors.inkSoft,
            maxLines = 1,
            // Both ends kept. A nested label needs its leaf to say what it is and
            // its parent to say which one -- an ordinary trailing ellipsis drops
            // the leaf, which is the half being looked for.
            overflow = TextOverflow.MiddleEllipsis,
            modifier = Modifier.weight(1f),
        )

        sharedMark?.let { mark ->
            Icon(
                imageVector = Icons.Outlined.Link,
                contentDescription = mark,
                tint = theme.colors.inkMuted,
                modifier =
                    Modifier.padding(end = theme.spacing.small)
                        .size(theme.density.sidebarIconSize * SHARED_MARK_SCALE),
            )
        }

        when {
            trailing != null -> trailing()

            badge > 0 ->
                Text(
                    text = badge.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = theme.colors.accent,
                )

            hasNew ->
                Box(
                    modifier =
                        Modifier.size(NEW_DOT)
                            .background(color = theme.colors.accent, shape = CircleShape)
                            .semantics {
                                contentDescription = newMailDescription
                            }
                )
        }
    }
}

/**
 * Whether this view is the one that label draws.
 *
 * Primary lights the Inbox row, because on a server with no classifier that row is how Primary is
 * reached and what it is called — the feed layer collapses the two for the same reason. Where the
 * categories *are* drawn there is no Inbox row for this to light, so the case costs nothing there.
 */
private fun MailView.selects(label: Label): Boolean =
    when (this) {
        // By list rather than by label: the same label under an account and in
        // the merged list are two lists (#108), and only one of them is open.
        is MailView.Labelled -> this.label.feedId == label.feedId
        is MailView.Category ->
            inbox == null && category == MailCategory.PRIMARY && label.role == INBOX_ROLE
        // A tab of the reader's own is never reached through a label row.
        is MailView.Tab -> false
    }

/** Nothing to draw yet, which is not the same as an account with no mailboxes. */
private val SidebarSections.isEmpty: Boolean
    get() = inbox == null && important.isEmpty() && other.isEmpty()

/**
 * The glyph for a label.
 *
 * By role, never by name — a label called "Trash" that the user made is one of their labels, and
 * giving it the bin icon says the app will empty it.
 */
private fun Label.icon(): ImageVector =
    when (role) {
        INBOX_ROLE -> Icons.Outlined.Inbox
        "sent" -> Icons.AutoMirrored.Outlined.Send
        "drafts" -> Icons.Outlined.Drafts
        "junk" -> Icons.Outlined.Report
        "trash" -> Icons.Outlined.Delete
        "archive" -> Icons.Outlined.Archive
        "snoozed" -> Icons.Outlined.Bedtime
        "flagged" -> Icons.Outlined.Star
        else -> Icons.AutoMirrored.Outlined.Label
    }

/**
 * The glyph for a tab: a built-in's own, and one generic glyph for every tab the reader made.
 *
 * Generic rather than chosen per tab, because the web gives the reader's tabs no icon to choose and
 * a phone that invented one would be decorating their data. A tab outline rather than the label
 * glyph, so "Shipping" the tab and "Shipping" the label do not look like one thing.
 */
internal fun MailTab.icon(): ImageVector = builtIn?.icon() ?: Icons.Outlined.Tab

/** The glyph for a category, matching what Gmail uses for the same five tabs. */
internal fun MailCategory.icon(): ImageVector =
    when (this) {
        MailCategory.PRIMARY -> Icons.Outlined.Person
        MailCategory.SOCIAL -> Icons.Outlined.People
        MailCategory.PROMOTIONS -> Icons.Outlined.LocalOffer
        MailCategory.UPDATES -> Icons.Outlined.Campaign
        MailCategory.FORUMS -> Icons.Outlined.Forum
    }

/**
 * The new-mail dot, in the slot a count would occupy.
 *
 * Small enough to read as punctuation rather than as a control: it is not tappable on its own, the
 * whole row is.
 */
private val NEW_DOT = 8.dp

private const val INBOX_ROLE = "inbox"

/** A column of nothing, for the moment before the first sync has any labels to show. */
@Composable
internal fun EmptySidebar(modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxSize().padding(PlMailTheme.spacing.large)) {
        Text(
            text = stringResource(R.string.labels_loading),
            style = MaterialTheme.typography.bodyMedium,
            color = PlMailTheme.colors.inkMuted,
        )
    }
}

/** The shared mark is smaller than the row's glyph: it qualifies the label, it does not name it. */
private const val SHARED_MARK_SCALE = 0.75f
