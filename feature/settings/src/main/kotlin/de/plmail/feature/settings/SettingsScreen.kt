package de.plmail.feature.settings

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FilterAlt
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Swipe
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.plmail.core.data.SwipeActions
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.core.designsystem.PlMailThemeChoice
import kotlin.math.roundToInt

/**
 * Settings as one screen (#206): the settings people change on a phone first, the rest one tap
 * further, in the web's own areas.
 *
 * **A fixed five under "Frequently used".** Chosen over a list ordered by use, so a row is where it
 * was last time; text size changes in place, the others open their page with the current value
 * shown beside them.
 *
 * **The areas are the web's**, by the same names and in the same order as `SettingsNavigation` on
 * the server, so a setting found in one is found in the other. An area the app has no page for yet
 * opens the web's page for it, and says so before it is tapped. Every setting on the phone is the
 * goal; pages drawn from a list the server sends are pl_mail#1030.
 *
 * The pages inside — home, all areas, one area — are this composable's own state rather than three
 * of `:app`'s flags: they are one screen to the person using it, and back walks up through them
 * before it leaves.
 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    signedInAs: String,
    onAppearance: () -> Unit,
    onGestures: () -> Unit,
    onNotifications: () -> Unit,
    onAccounts: () -> Unit,
    onPush: () -> Unit,
    onEncryption: () -> Unit,
    onDiagnostics: () -> Unit,
    /** Null where the server has no templates; the row is then not drawn. */
    onTemplates: (() -> Unit)?,
    appearanceModel: AppearanceViewModel = hiltViewModel(),
    swipeModel: SwipeSettingsViewModel = hiltViewModel(),
    accountsModel: AccountsViewModel = hiltViewModel(),
) {
    val appearance by appearanceModel.appearance.collectAsStateWithLifecycle()
    val swipes by swipeModel.actions.collectAsStateWithLifecycle()
    val accounts by accountsModel.state.collectAsStateWithLifecycle()
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val appVersion =
        remember(context) {
            runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }
                .getOrNull()
                .orEmpty()
        }

    // Null is the home page; otherwise ALL or one area's key.
    var page by rememberSaveable { mutableStateOf<String?>(null) }
    val area = SettingsArea.entries.firstOrNull { it.key == page }

    // Where an area was opened from: "This device" on the home page goes
    // straight to its area, and back from it returns there, not to the list
    // of all areas the person never saw.
    var areaFromAll by rememberSaveable { mutableStateOf(false) }
    val up = { page = if (area != null && areaFromAll) ALL else null }

    BackHandler(enabled = page != null) { up() }

    val openWeb: ((String) -> Unit)? =
        accounts.webAppBase?.let { base -> { path -> uriHandler.openUri(base + path) } }

    val links =
        SettingsLinks(
            appearance = onAppearance,
            gestures = onGestures,
            notifications = onNotifications,
            accounts = onAccounts,
            push = onPush,
            encryption = onEncryption,
            diagnostics = onDiagnostics,
            templates = onTemplates,
        )

    val home =
        SettingsHome(
            signedInAs = signedInAs,
            server = accounts.webAppBase?.substringAfter("://")?.substringBefore('/').orEmpty(),
            appVersion = appVersion,
            theme = appearance.theme,
            fontScale = appearance.fontScale,
            swipes = swipes,
            accountCount = accounts.accounts.size,
            needingAttention = accounts.accounts.count { it.serverWindow?.needsAttention == true },
        )

    when {
        area != null ->
            SettingsAreaPage(
                area = area,
                links = links,
                home = home,
                openWeb = openWeb,
                onBack = up,
            )
        page == ALL ->
            AllSettingsPage(
                links = links,
                openWeb = openWeb,
                onArea = {
                    areaFromAll = true
                    page = it.key
                },
                onBack = { page = null },
            )
        else ->
            SettingsHomePage(
                home = home,
                links = links,
                onFontScale = appearanceModel::setFontScale,
                onDevice = {
                    areaFromAll = false
                    page = SettingsArea.DEVICE.key
                },
                onAll = { page = ALL },
                openWeb = openWeb,
                onBack = onBack,
            )
    }
}

private const val ALL = "all"

/** Where each hand-built page is, as `:app` wires it. */
internal data class SettingsLinks(
    val appearance: () -> Unit,
    val gestures: () -> Unit,
    val notifications: () -> Unit,
    val accounts: () -> Unit,
    val push: () -> Unit,
    val encryption: () -> Unit,
    val diagnostics: () -> Unit,
    val templates: (() -> Unit)?,
)

/** What the home page shows, gathered so the page can be drawn in a test without view models. */
internal data class SettingsHome(
    val signedInAs: String,
    val server: String,
    val appVersion: String,
    val theme: PlMailThemeChoice,
    val fontScale: Float,
    val swipes: SwipeActions,
    val accountCount: Int,
    val needingAttention: Int,
)

/**
 * The web's settings areas, in `SettingsNavigation`'s order, plus the one only the phone has.
 *
 * [webPage] is the slug of the area's first page; the web addresses pages, not areas, by
 * `/settings/<slug>`. Null for [DEVICE], which has no web counterpart.
 */
internal enum class SettingsArea(
    val key: String,
    @param:StringRes val title: Int,
    val icon: ImageVector,
    val webPage: String?,
) {
    ACCOUNT("account", R.string.settings_area_account, Icons.Outlined.Person, "profile"),
    GENERAL("general", R.string.settings_area_general, Icons.Outlined.Tune, "region"),
    MAIL_ACCOUNTS(
        "mail_accounts",
        R.string.settings_area_mail_accounts,
        Icons.Outlined.AlternateEmail,
        "accounts",
    ),
    INBOX("inbox", R.string.settings_area_inbox, Icons.Outlined.Inbox, "inboxes"),
    SEARCH("search", R.string.settings_area_search, Icons.Outlined.Search, "mail-search"),
    READING_WRITING(
        "reading_writing",
        R.string.settings_area_reading_writing,
        Icons.Outlined.Edit,
        "reading",
    ),
    CALENDAR_CONTACTS(
        "calendar_contacts",
        R.string.settings_area_calendar_contacts,
        Icons.Outlined.CalendarMonth,
        "calendars",
    ),
    ASSISTANT("assistant", R.string.settings_area_assistant, Icons.Outlined.AutoAwesome, "ai"),
    INTEGRATIONS(
        "integrations",
        R.string.settings_area_integrations,
        Icons.Outlined.Extension,
        "integrations",
    ),
    DEVICE("device", R.string.settings_device, Icons.Outlined.Smartphone, null),
}

/**
 * One row on an area's page: a hand-built page of the app's, or — where [webPage] is set — one the
 * app links to on the web because it has no page for it yet, like the filters, which have no JMAP
 * methods (#121).
 */
internal data class SettingsEntry(
    @param:StringRes val title: Int,
    val icon: ImageVector,
    val onClick: () -> Unit = {},
    val webPage: String? = null,
)

/** The app's own pages in [area]; empty where everything about it is still on the web. */
internal fun SettingsLinks.entriesOf(area: SettingsArea): List<SettingsEntry> =
    when (area) {
        SettingsArea.GENERAL ->
            listOf(SettingsEntry(R.string.appearance_title, Icons.Outlined.Palette, appearance))
        SettingsArea.MAIL_ACCOUNTS ->
            listOf(SettingsEntry(R.string.accounts_title, Icons.Outlined.AlternateEmail, accounts))
        SettingsArea.INBOX ->
            listOf(
                SettingsEntry(
                    R.string.notifications_title,
                    Icons.Outlined.Notifications,
                    notifications,
                ),
                SettingsEntry(R.string.swipe_title, Icons.Outlined.Swipe, gestures),
                SettingsEntry(
                    R.string.settings_filters,
                    Icons.Outlined.FilterAlt,
                    webPage = "filters",
                ),
            )
        SettingsArea.READING_WRITING ->
            listOfNotNull(
                templates?.let {
                    SettingsEntry(
                        R.string.settings_templates,
                        Icons.AutoMirrored.Outlined.Article,
                        it,
                    )
                }
            )
        SettingsArea.DEVICE ->
            listOf(
                SettingsEntry(R.string.push_title, Icons.Outlined.NotificationsActive, push),
                SettingsEntry(R.string.encryption_title, Icons.Outlined.Lock, encryption),
                SettingsEntry(R.string.diagnostics_title, Icons.Outlined.MonitorHeart, diagnostics),
            )
        else -> emptyList()
    }

@Composable
internal fun SettingsHomePage(
    home: SettingsHome,
    links: SettingsLinks,
    onFontScale: (Float) -> Unit,
    onDevice: () -> Unit,
    onAll: () -> Unit,
    openWeb: ((String) -> Unit)?,
    onBack: () -> Unit,
) {
    SettingsPage(title = stringResource(R.string.settings_title), onBack = onBack) {
        AccountCard(
            home = home,
            onClick = openWeb?.let { open -> { open(webPath(SettingsArea.ACCOUNT)) } },
        )

        Group(heading = stringResource(R.string.settings_frequent)) {
            SettingsRow(
                icon = Icons.Outlined.Notifications,
                title = stringResource(R.string.notifications_title),
                onClick = links.notifications,
            )
            // The whole Appearance page rather than the theme alone: it is where
            // the theme is, and density, type and layout beside it.
            SettingsRow(
                icon = Icons.Outlined.Palette,
                title = stringResource(R.string.appearance_title),
                value = stringResource(home.theme.label()),
                onClick = links.appearance,
            )
            ChoiceRow(
                icon = Icons.Outlined.FormatSize,
                title = stringResource(R.string.appearance_font_scale),
                options = FONT_SCALES,
                chosen = home.fontScale,
                label = { stringResource(R.string.settings_percent, (it * 100).roundToInt()) },
                onChoose = onFontScale,
            )
            SettingsRow(
                icon = Icons.Outlined.Swipe,
                title = stringResource(R.string.swipe_title),
                // Under the title rather than beside it: two action names do
                // not fit beside "Wischgesten", and the title wrapped.
                summary =
                    stringResource(
                        R.string.settings_swipe_value,
                        stringResource(home.swipes.toEnd.label()),
                        stringResource(home.swipes.toStart.label()),
                    ),
                onClick = links.gestures,
            )
            links.templates?.let { open ->
                SettingsRow(
                    icon = Icons.AutoMirrored.Outlined.Article,
                    title = stringResource(R.string.settings_templates),
                    onClick = open,
                )
            }
        }

        Group {
            SettingsRow(
                icon = Icons.Outlined.AlternateEmail,
                title = stringResource(R.string.accounts_title),
                summary =
                    if (home.needingAttention > 0) {
                        pluralStringResource(
                            R.plurals.settings_accounts_attention,
                            home.needingAttention,
                            home.needingAttention,
                        )
                    } else {
                        pluralStringResource(
                            R.plurals.settings_accounts_count,
                            home.accountCount,
                            home.accountCount,
                        )
                    },
                summaryColor = if (home.needingAttention > 0) PlMailTheme.colors.warning else null,
                onClick = links.accounts,
            )
            SettingsRow(
                icon = Icons.Outlined.Smartphone,
                title = stringResource(R.string.settings_device),
                summary = stringResource(R.string.settings_device_summary),
                onClick = onDevice,
            )
        }

        AllSettingsRow(onClick = onAll)
    }
}

@Composable
internal fun AllSettingsPage(
    links: SettingsLinks,
    openWeb: ((String) -> Unit)?,
    onArea: (SettingsArea) -> Unit,
    onBack: () -> Unit,
) {
    SettingsPage(title = stringResource(R.string.settings_all), onBack = onBack) {
        Group {
            SettingsArea.entries.forEach { area ->
                val native = links.entriesOf(area).isNotEmpty()

                // An area with nothing of the app's own goes straight to the web,
                // and says so on the row: a page holding only "More on the web"
                // would be a tap that does nothing but announce another one.
                if (native) {
                    SettingsRow(
                        icon = area.icon,
                        title = stringResource(area.title),
                        onClick = { onArea(area) },
                    )
                } else if (openWeb != null) {
                    SettingsRow(
                        icon = area.icon,
                        title = stringResource(area.title),
                        leavesApp = true,
                        onClick = { openWeb(webPath(area)) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun SettingsAreaPage(
    area: SettingsArea,
    links: SettingsLinks,
    home: SettingsHome,
    openWeb: ((String) -> Unit)?,
    onBack: () -> Unit,
) {
    SettingsPage(title = stringResource(area.title), onBack = onBack) {
        Group {
            links.entriesOf(area).forEach { entry ->
                if (entry.webPage != null) {
                    if (openWeb != null) {
                        SettingsRow(
                            icon = entry.icon,
                            title = stringResource(entry.title),
                            leavesApp = true,
                            onClick = { openWeb("/settings/${entry.webPage}") },
                        )
                    }
                    return@forEach
                }
                val warns = entry.onClick == links.accounts && home.needingAttention > 0
                SettingsRow(
                    icon = entry.icon,
                    title = stringResource(entry.title),
                    summary =
                        if (warns) {
                            pluralStringResource(
                                R.plurals.settings_accounts_attention,
                                home.needingAttention,
                                home.needingAttention,
                            )
                        } else {
                            null
                        },
                    summaryColor = if (warns) PlMailTheme.colors.warning else null,
                    onClick = entry.onClick,
                )
            }
        }

        if (area.webPage != null && openWeb != null) {
            Group {
                SettingsRow(
                    icon = area.icon,
                    title = stringResource(R.string.settings_more_on_web),
                    leavesApp = true,
                    onClick = { openWeb(webPath(area)) },
                )
            }
        }
    }
}

private fun webPath(area: SettingsArea): String = "/settings/${area.webPage.orEmpty()}"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsPage(
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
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
                title = { Text(title) },
                actions = actions,
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.size(PlMailTheme.spacing.touchTarget),
                    ) {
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
                        vertical = PlMailTheme.spacing.small,
                    ),
            verticalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.large),
            content = content,
        )
    }
}

/** Rows on one calm surface, with an optional small heading over it. */
@Composable
internal fun Group(heading: String? = null, rows: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.small)) {
        heading?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelMedium,
                color = PlMailTheme.colors.inkMuted,
                modifier = Modifier.padding(horizontal = PlMailTheme.spacing.tiny),
            )
        }
        Column(
            modifier =
                Modifier.fillMaxWidth()
                    .background(PlMailTheme.colors.raised, RoundedCornerShape(GROUP_RADIUS)),
            content = rows,
        )
    }
}

private val GROUP_RADIUS = 16.dp

@Composable
internal fun SettingsRow(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    summary: String? = null,
    summaryColor: Color? = null,
    value: String? = null,
    leavesApp: Boolean = false,
) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .heightIn(min = PlMailTheme.spacing.touchTarget + 8.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(
                    horizontal = PlMailTheme.spacing.medium,
                    vertical = PlMailTheme.spacing.small,
                ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.medium),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = PlMailTheme.colors.accent)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = PlMailTheme.colors.ink,
            )
            summary?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = summaryColor ?: PlMailTheme.colors.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        value?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = PlMailTheme.colors.inkMuted,
            )
        }
        if (leavesApp) {
            WebBadge()
        } else {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = PlMailTheme.colors.inkFaint,
            )
        }
    }
}

/** "Web ↗": this row leaves the app, said before the tap rather than discovered after it. */
@Composable
internal fun WebBadge() {
    val leaves = stringResource(R.string.accounts_opens_in_browser)
    Row(
        modifier =
            Modifier.border(
                    BorderStroke(1.dp, PlMailTheme.colors.lineStrong),
                    RoundedCornerShape(10.dp),
                )
                .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = stringResource(R.string.settings_web_badge),
            style = MaterialTheme.typography.labelSmall,
            color = PlMailTheme.colors.inkMuted,
        )
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
            contentDescription = leaves,
            tint = PlMailTheme.colors.inkMuted,
            modifier = Modifier.size(12.dp),
        )
    }
}

/**
 * The text sizes offered in place: the slider's range on the Appearance page in even steps. A size
 * set there between two of these is shown as it is, with none of them ticked.
 */
private val FONT_SCALES = listOf(0.875f, 1f, 1.125f, 1.25f)

/**
 * A setting chosen where it is shown: text size, the one of the five that is a single choice from a
 * short list. The menu ticks the current one, so opening it says what is set as well as what else
 * there is.
 */
@Composable
private fun <T> ChoiceRow(
    icon: ImageVector,
    title: String,
    options: List<T>,
    chosen: T,
    label: @Composable (T) -> String,
    onChoose: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }

    Box {
        SettingsRow(icon = icon, title = title, value = label(chosen), onClick = { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(label(option)) },
                    trailingIcon =
                        if (option == chosen) {
                            {
                                Icon(
                                    imageVector = Icons.Outlined.Check,
                                    contentDescription = null,
                                    tint = PlMailTheme.colors.accent,
                                )
                            }
                        } else {
                            null
                        },
                    onClick = {
                        open = false
                        onChoose(option)
                    },
                )
            }
        }
    }
}

@Composable
private fun AccountCard(home: SettingsHome, onClick: (() -> Unit)?) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .background(PlMailTheme.colors.raised, RoundedCornerShape(GROUP_RADIUS))
                .then(
                    if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick)
                    else Modifier
                )
                .padding(PlMailTheme.spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.medium),
    ) {
        Box(
            modifier = Modifier.size(44.dp).background(PlMailTheme.colors.accentSoft, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = home.signedInAs.take(1).uppercase(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = PlMailTheme.colors.accent,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = home.signedInAs,
                style = MaterialTheme.typography.bodyLarge,
                color = PlMailTheme.colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (home.server.isNotEmpty()) {
                Text(
                    text = home.server,
                    style = MaterialTheme.typography.bodySmall,
                    color = PlMailTheme.colors.inkMuted,
                )
            }
            // The server's version joins this line once the session carries it
            // (pl_mail#1030); until then only the app's is known here.
            if (home.appVersion.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.settings_app_version, home.appVersion),
                    style = MaterialTheme.typography.bodySmall,
                    color = PlMailTheme.colors.inkMuted,
                )
            }
        }
        if (onClick != null) WebBadge()
    }
}

/** The way to everything else, set apart from the rows above it by an outline. */
@Composable
private fun AllSettingsRow(onClick: () -> Unit) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .border(
                    BorderStroke(1.dp, PlMailTheme.colors.lineStrong),
                    RoundedCornerShape(GROUP_RADIUS),
                )
                .clickable(role = Role.Button, onClick = onClick)
                .heightIn(min = PlMailTheme.spacing.touchTarget + 12.dp)
                .padding(
                    horizontal = PlMailTheme.spacing.medium,
                    vertical = PlMailTheme.spacing.small,
                ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(PlMailTheme.spacing.medium),
    ) {
        Icon(Icons.Outlined.Menu, contentDescription = null, tint = PlMailTheme.colors.ink)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.settings_all),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = PlMailTheme.colors.ink,
            )
            Text(
                text = stringResource(R.string.settings_all_summary),
                style = MaterialTheme.typography.bodySmall,
                color = PlMailTheme.colors.inkMuted,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            contentDescription = null,
            tint = PlMailTheme.colors.inkMuted,
        )
    }
}
