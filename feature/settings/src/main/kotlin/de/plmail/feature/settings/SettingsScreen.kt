package de.plmail.feature.settings

import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Swipe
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
import androidx.compose.runtime.LaunchedEffect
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
import de.plmail.core.data.SettingsCatalogue
import de.plmail.core.data.SettingsState
import de.plmail.core.data.SwipeActions
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.jmap.methods.SettingsAreaNode
import de.plmail.jmap.methods.SettingsPageNode
import de.plmail.jmap.methods.UserSetting
import kotlin.math.roundToInt

/**
 * Settings as one screen (#206): the settings people change on a phone first, the rest one tap
 * further, in the web's own areas.
 *
 * **A fixed five under "Frequently used".** Chosen over a list ordered by use, so a row is where it
 * was last time; text size changes in place, the others open their page with the current value
 * shown beside them.
 *
 * **Everything else is the server's (#234).** It describes each setting of the web, and the pages
 * here are drawn from that, so a setting the web gains is here without a release. Only what is true
 * of this phone alone has a page of the app's own, under "This device". A server before v0.6.0
 * describes nothing: its settings are one link to the web.
 *
 * The pages inside are this composable's own state rather than `:app`'s flags: they are one screen
 * to the person using it, and back walks up through them before it leaves.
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
    catalogueModel: CatalogueViewModel = hiltViewModel(),
) {
    val appearance by appearanceModel.appearance.collectAsStateWithLifecycle()
    val swipes by swipeModel.actions.collectAsStateWithLifecycle()
    val accounts by accountsModel.state.collectAsStateWithLifecycle()
    val state by catalogueModel.state.collectAsStateWithLifecycle()
    val problems by catalogueModel.problems.collectAsStateWithLifecycle()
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

    // The pages open over the home page, the last on top.
    var open by rememberSaveable { mutableStateOf(listOf<String>()) }
    var query by rememberSaveable { mutableStateOf("") }
    val up = { open = open.dropLast(1) }

    // Each page asks again, as a setting may have been changed in the browser
    // it was just open in.
    LaunchedEffect(open) { catalogueModel.refresh() }
    BackHandler(enabled = open.isNotEmpty()) { up() }

    var isChoosingStart by rememberSaveable { mutableStateOf(false) }

    if (isChoosingStart) StartMailboxDialog(onDismiss = { isChoosingStart = false })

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
            startMailbox = { isChoosingStart = true },
        )
    val actions =
        CatalogueActions(
            problems = problems,
            onSet = catalogueModel::set,
            editor = links::editorFor,
            openUrl = uriHandler::openUri,
        )
    val catalogue = (state as? SettingsState.Ready)?.catalogue

    val home =
        SettingsHome(
            signedInAs = signedInAs,
            server = accounts.webAppBase?.substringAfter("://")?.substringBefore('/').orEmpty(),
            serverVersion = catalogue?.serverVersion,
            appVersion = appVersion,
            theme = catalogue?.chosenLabel(THEME),
            hasLook = catalogue?.page(GENERAL, LOOK) != null,
            fontScale = appearance.fontScale,
            swipes = swipes,
            accountCount = accounts.accounts.size,
            needingAttention = accounts.accounts.count { it.serverWindow?.needsAttention == true },
        )

    val openPage = { area: SettingsAreaNode, page: SettingsPageNode ->
        // A page that is nothing but one of this app's editors opens it.
        val only =
            catalogue
                ?.let { all -> page.cards.flatMap { all.shown(page, it.id) } }
                ?.singleOrNull()
                ?.let(links::editorFor)
        if (only != null) only() else open = open + "$PAGE${area.id}/${page.id}"
    }
    val openArea = { area: SettingsAreaNode ->
        val pages = catalogue?.shownPages(area).orEmpty()
        if (pages.size == 1) openPage(area, pages.single()) else open = open + "$AREA${area.id}"
    }

    val top = open.lastOrNull()
    val area = top?.removePrefix(AREA)?.takeIf { top.startsWith(AREA) }?.let { catalogue?.area(it) }
    val page =
        top?.removePrefix(PAGE)
            ?.takeIf { top.startsWith(PAGE) }
            ?.let { catalogue?.page(it.substringBefore('/'), it.substringAfter('/')) }

    when {
        top == DEVICE -> DevicePage(links = links, onBack = up)
        catalogue != null && page != null ->
            CataloguePage(
                catalogue = catalogue,
                page = page,
                actions = actions,
                onBack = up,
                note =
                    stringResource(R.string.settings_own_look).takeIf {
                        page.id == LOOK && !appearance.syncWithServer
                    },
            )
        catalogue != null && area != null ->
            CatalogueAreaPage(
                catalogue = catalogue,
                area = area,
                onPage = { openPage(area, it) },
                onBack = up,
            )
        catalogue != null && top == ALL ->
            CatalogueAreasPage(
                catalogue = catalogue,
                query = query,
                onQuery = { query = it },
                actions = actions,
                onArea = openArea,
                onBack = up,
            )
        else ->
            SettingsHomePage(
                home = home,
                links = links,
                onFontScale = { scale ->
                    // The account's, like the rest of the look, unless this
                    // phone keeps its own or the server cannot be told.
                    val setting = catalogue?.setting(FONT_SCALE)
                    if (setting != null && appearance.syncWithServer) {
                        catalogueModel.set(FONT_SCALE, setting.number(scale.toDouble()))
                    } else {
                        appearanceModel.setFontScale(scale)
                    }
                },
                onLook = { open = open + "$PAGE$GENERAL/$LOOK" },
                onProfile =
                    if (catalogue?.page(ACCOUNT, PROFILE) != null) {
                        { open = open + "$PAGE$ACCOUNT/$PROFILE" }
                    } else {
                        null
                    },
                onDevice = { open = open + DEVICE },
                state = state,
                onAll = { open = open + ALL },
                onRetry = catalogueModel::refresh,
                openWeb = openWeb,
                onBack = onBack,
            )
    }
}

private const val ALL = "all"
private const val DEVICE = "device"
private const val AREA = "area:"
private const val PAGE = "page:"

// The server's names for the few of its pages and settings the home page shows.
private const val ACCOUNT = "account"
private const val PROFILE = "profile"
private const val GENERAL = "general"
private const val LOOK = "appearance"
private const val THEME = "theme"
private const val FONT_SCALE = "fontScale"

private fun SettingsCatalogue.chosenLabel(id: String): String? =
    setting(id)
        ?.let { setting -> setting.choices().firstOrNull { it.value == setting.value } }
        ?.label

/** Where each page of the app's own is, as `:app` wires it. */
internal data class SettingsLinks(
    val appearance: () -> Unit,
    val gestures: () -> Unit,
    val notifications: () -> Unit,
    val accounts: () -> Unit,
    val push: () -> Unit,
    val encryption: () -> Unit,
    val diagnostics: () -> Unit,
    val templates: (() -> Unit)?,
    /** "Open on" (#282): a dialog of this screen's own. */
    val startMailbox: () -> Unit = {},
)

/**
 * This app's editor for a setting of the server's, or null where the web has the only one.
 *
 * The swipes are the one pair of choices with an editor here although they are not links: this
 * phone also swipes to snooze, to move and to ask first, none of which the server's setting can
 * hold.
 */
internal fun SettingsLinks.editorFor(setting: UserSetting): (() -> Unit)? =
    when {
        setting.card == "card-swipe-actions" -> gestures
        setting.type != UserSetting.LINK -> null
        else ->
            when (setting.screen) {
                "accounts",
                "aliases",
                "signature" -> accounts
                "templates" -> templates
                "encryptionKeys",
                "contactKeys" -> encryption
                "notificationRules" -> notifications
                "startMailbox" -> startMailbox
                else -> null
            }
    }

/** What the home page shows, gathered so the page can be drawn in a test without view models. */
internal data class SettingsHome(
    val signedInAs: String,
    val server: String,
    val appVersion: String,
    /** The theme's name as the server words it, or null where it does not. */
    val theme: String?,
    val fontScale: Float,
    val swipes: SwipeActions,
    val accountCount: Int,
    val needingAttention: Int,
    val serverVersion: String? = null,
    /** Whether the server describes its Appearance page. */
    val hasLook: Boolean = true,
)

@Composable
internal fun SettingsHomePage(
    home: SettingsHome,
    links: SettingsLinks,
    onFontScale: (Float) -> Unit,
    onLook: () -> Unit,
    onProfile: (() -> Unit)?,
    onDevice: () -> Unit,
    state: SettingsState,
    onAll: () -> Unit,
    onRetry: () -> Unit,
    openWeb: ((String) -> Unit)?,
    onBack: () -> Unit,
) {
    SettingsPage(title = stringResource(R.string.settings_title), onBack = onBack) {
        AccountCard(home = home, onClick = onProfile)

        Group(heading = stringResource(R.string.settings_frequent)) {
            SettingsRow(
                icon = Icons.Outlined.Notifications,
                title = stringResource(R.string.notifications_title),
                onClick = links.notifications,
            )
            // The whole Appearance page rather than the theme alone: it is where
            // the theme is, and density, type and layout beside it.
            if (home.hasLook) {
                SettingsRow(
                    icon = Icons.Outlined.Palette,
                    title = stringResource(R.string.appearance_title),
                    value = home.theme,
                    onClick = onLook,
                )
            }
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

        when (state) {
            is SettingsState.Ready ->
                AllSettingsRow(
                    title = stringResource(R.string.settings_all),
                    summary = stringResource(R.string.settings_all_summary),
                    onClick = onAll,
                )
            SettingsState.Unavailable ->
                openWeb?.let { web ->
                    AllSettingsRow(
                        title = stringResource(R.string.settings_on_web),
                        summary = stringResource(R.string.settings_on_web_summary),
                        leavesApp = true,
                        onClick = { web("/settings/profile") },
                    )
                }
            SettingsState.Failed ->
                AllSettingsRow(
                    title = stringResource(R.string.settings_all),
                    summary = stringResource(R.string.settings_unreachable),
                    onClick = onRetry,
                )
            SettingsState.Loading -> Unit
        }
    }
}

/** What is true of this phone alone, and so is not the server's to describe. */
@Composable
internal fun DevicePage(links: SettingsLinks, onBack: () -> Unit) {
    SettingsPage(title = stringResource(R.string.settings_device), onBack = onBack) {
        Group {
            SettingsRow(
                icon = Icons.Outlined.Palette,
                title = stringResource(R.string.settings_device_look),
                onClick = links.appearance,
            )
            SettingsRow(
                icon = Icons.Outlined.Swipe,
                title = stringResource(R.string.swipe_title),
                onClick = links.gestures,
            )
            SettingsRow(
                icon = Icons.Outlined.NotificationsActive,
                title = stringResource(R.string.push_title),
                onClick = links.push,
            )
            SettingsRow(
                icon = Icons.Outlined.Lock,
                title = stringResource(R.string.encryption_title),
                onClick = links.encryption,
            )
            SettingsRow(
                icon = Icons.Outlined.MonitorHeart,
                title = stringResource(R.string.diagnostics_title),
                onClick = links.diagnostics,
            )
        }
    }
}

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
            val versions =
                listOfNotNull(
                    home.serverVersion?.let {
                        stringResource(R.string.settings_server_version, it)
                    },
                    home.appVersion
                        .takeIf { it.isNotEmpty() }
                        ?.let { stringResource(R.string.settings_app_version, it) },
                )
            if (versions.isNotEmpty()) {
                Text(
                    text = versions.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = PlMailTheme.colors.inkMuted,
                )
            }
        }
        if (onClick != null) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = PlMailTheme.colors.inkFaint,
            )
        }
    }
}

/** The way to everything else, set apart from the rows above it by an outline. */
@Composable
private fun AllSettingsRow(
    title: String,
    summary: String,
    onClick: () -> Unit,
    leavesApp: Boolean = false,
) {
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
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = PlMailTheme.colors.ink,
            )
            Text(
                text = summary,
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
                tint = PlMailTheme.colors.inkMuted,
            )
        }
    }
}
