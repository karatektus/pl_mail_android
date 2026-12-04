package de.plmail.feature.mail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.core.layout.WindowSizeClass
import de.plmail.core.data.ActionTarget
import de.plmail.core.data.MailView
import de.plmail.core.data.isHome
import de.plmail.core.designsystem.PlMailTheme
import kotlinx.coroutines.launch

/**
 * The app's navigation frame: the label list beside, or behind, the mail.
 *
 * A drawer rather than a bottom bar, and that changed with M9. Three destinations fitted a bottom
 * bar; a label list does not — it is as long as the user made it, and it grows. The presentation
 * still adapts: modal and reached from the app bar where the window is narrow, permanently open
 * where there is room for it beside two panes.
 *
 * Inside it sits [MailPane], which owns the list/detail split independently. The two adapt on
 * different axes and must not be conflated: a tablet shows the sidebar *and* both panes, a phone
 * shows a drawer over one pane at a time.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MailShell(
    onSearch: () -> Unit,
    onPush: () -> Unit,
    onNotifications: () -> Unit,
    onDiagnostics: () -> Unit,
    onAppearance: () -> Unit,
    onGestures: () -> Unit,
    onAccounts: () -> Unit,
    /** End-to-end encryption on this device (#9). */
    onEncryption: () -> Unit = {},
    /** Settings → Templates (#116); null where the server has no templates. */
    onTemplates: (() -> Unit)? = null,
    /** The web's Filters page (#121); null before pairing. */
    onFilters: (() -> Unit)? = null,
    /** Contacts (#117); null where the server serves none. */
    onContacts: (() -> Unit)? = null,
    /** Tasks (#130); null where the server serves none. */
    onTasks: (() -> Unit)? = null,
    /** A message's sender in the contacts (#117); null where the server serves none. */
    onSenderContact: ((name: String?, address: String) -> Unit)? = null,
    /** Null where this install has no calendar. See [LabelSidebar]. */
    onCalendar: (() -> Unit)?,
    onCompose: () -> Unit,
    onReply: (accountKey: String, emailId: String, all: Boolean) -> Unit,
    onForward: (accountKey: String, emailId: String) -> Unit,
    /** Opens a draft from a conversation in the composer. */
    onEditDraft: (accountKey: String, emailId: String) -> Unit,
    /** A conversation to open straight away, from a notification tap. */
    openThread: ThreadTarget? = null,
    onThreadOpened: () -> Unit = {},
    viewModel: SidebarViewModel = hiltViewModel(),
) {
    val labels by viewModel.labels.collectAsStateWithLifecycle()
    val sections by viewModel.sections.collectAsStateWithLifecycle()
    val hasCategories by viewModel.hasCategories.collectAsStateWithLifecycle()
    val tabs by viewModel.tabs.collectAsStateWithLifecycle()
    val populatedTabs by viewModel.populatedTabs.collectAsStateWithLifecycle()
    val newTabs by viewModel.newTabs.collectAsStateWithLifecycle()
    val wantsTabs by viewModel.wantsTabs.collectAsStateWithLifecycle()
    val inboxes by viewModel.inboxes.collectAsStateWithLifecycle()
    val accountLabels by viewModel.accountLabels.collectAsStateWithLifecycle()

    // The key rather than the MailView, because a Labelled view carries a Label,
    // and a Label carries its bindings and its counts -- both of which change
    // under it on every sync. Saving the key and resolving it back is what keeps
    // the selection through a process death pointing at the same destination
    // rather than at a stale copy of it.
    var selectedKey by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable(stateSaver = LabelEditorSaver) { mutableStateOf(null) }

    // The mail a new label is being made *for*, when the dialog was opened from
    // "Label as". Not saved: after a process death the dialog comes back as a
    // plain "new label", which makes the label and applies nothing — the lesser
    // surprise next to applying it to a selection nobody can see any more.
    var labelling by remember { mutableStateOf(emptyList<ActionTarget>()) }

    // Not saved across a process death, and deliberately: rearranging the drawer
    // is something somebody does once and finishes, so coming back to a phone
    // that has been in a pocket and finding every row wearing a star -- and no
    // row navigating -- would be the app remembering the wrong thing.
    var rearranging by remember { mutableStateOf(false) }

    // The unified inboxes the drawer draws, by id (pl_mail#265). Where it draws
    // several, the app opens on the first one's Primary.
    val inboxIds = inboxes.orEmpty().map { it.inbox.id }
    val home = MailView.home(inboxIds)

    val selected =
        MailView.restore(
            selectedKey,
            // The accounts' own labels too (#108), so one opened under its
            // account stays that account's list.
            labels + accountLabels.orEmpty().flatMap { it.labels },
            tabs,
            tabbed = wantsTabs,
            inboxes = inboxIds,
        )

    val isWide =
        currentWindowAdaptiveInfoV2()
            .windowSizeClass
            .isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND)

    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    // Back from any other list returns to Primary, which is Gmail's behaviour and
    // the answer to a specific complaint: tapping a new-mail bundle took you to
    // Promotions and back then closed the app, because nothing had been pushed
    // anywhere. Registered here, at the outermost level of the screen, so the
    // handlers nested below it -- the open drawer, an open conversation, a live
    // selection -- all take the gesture first. Only from somewhere else: back on
    // Primary itself still leaves, because Primary is where the app opens and a
    // start destination that swallowed back would be a screen with no exit.
    BackHandler(enabled = !selected.isHome(home)) { selectedKey = null }

    val sidebar =
        @Composable {
            LabelSidebar(
                sections = sections,
                showCategories = hasCategories,
                tabs = tabs,
                inboxes = inboxes.orEmpty(),
                accountLabels = accountLabels,
                populatedTabs = populatedTabs,
                newTabs = newTabs,
                selected = selected,
                onSelect = { view ->
                    selectedKey = view.toKey()
                    scope.launch { drawer.close() }
                },
                isEditing = rearranging,
                onEditingChange = { rearranging = it },
                onImportantChange = viewModel::setImportant,
                onCreate = {
                    labelling = emptyList()
                    editing = LabelEditorRequest.New
                    scope.launch { drawer.close() }
                },
                onPush = {
                    scope.launch { drawer.close() }
                    onPush()
                },
                onNotifications = {
                    scope.launch { drawer.close() }
                    onNotifications()
                },
                onDiagnostics = {
                    // Closed first, so returning from diagnostics does not come
                    // back to an open drawer over the mail the user was reading.
                    scope.launch { drawer.close() }
                    onDiagnostics()
                },
                onAppearance = {
                    scope.launch { drawer.close() }
                    onAppearance()
                },
                onGestures = {
                    scope.launch { drawer.close() }
                    onGestures()
                },
                onAccounts = {
                    scope.launch { drawer.close() }
                    onAccounts()
                },
                onEncryption = {
                    scope.launch { drawer.close() }
                    onEncryption()
                },
                onTemplates =
                    onTemplates?.let { open ->
                        {
                            scope.launch { drawer.close() }
                            open()
                        }
                    },
                onFilters =
                    onFilters?.let { open ->
                        {
                            scope.launch { drawer.close() }
                            open()
                        }
                    },
                onCalendar =
                    onCalendar?.let { open ->
                        {
                            scope.launch { drawer.close() }
                            open()
                        }
                    },
                onContacts =
                    onContacts?.let { open ->
                        {
                            scope.launch { drawer.close() }
                            open()
                        }
                    },
                onTasks =
                    onTasks?.let { open ->
                        {
                            scope.launch { drawer.close() }
                            open()
                        }
                    },
            )
        }

    val content =
        @Composable
        content@{
            // Not drawn until the inboxes are known: until then it is not known
            // whether the app opens on every account's Primary or on one inbox's.
            if (inboxes == null) return@content

            MailPane(
                view = selected,
                // Null where the sidebar is already on screen: a hamburger that
                // opens something already open is a control that does nothing.
                onOpenSidebar = if (isWide) null else ({ scope.launch { drawer.open() } }),
                onEditLabel = { editing = LabelEditorRequest.Edit(it.key) },
                onCreateLabel = {
                    labelling = emptyList()
                    editing = LabelEditorRequest.New
                },
                onCreateLabelFor = { targets ->
                    labelling = targets
                    editing = LabelEditorRequest.New
                },
                // The same state a sidebar tap writes, which is the whole point:
                // a new-mail bundle is a way of *going somewhere*, so it has to
                // move the one thing that knows where the app is.
                onNavigate = { selectedKey = it.toKey() },
                onSearch = onSearch,
                // The callback as it arrived, without the drawer-closing wrapper
                // the sidebar's copy carries: there is no drawer open when the
                // top bar is being tapped, and closing a closed drawer on a
                // tablet's permanent one is a request to hide the navigation.
                // Same destination, same mechanism -- :app flips one flag either
                // way, so back from the calendar lands on the list whichever
                // entry was used.
                onCalendar = onCalendar,
                onCompose = onCompose,
                onReply = onReply,
                onForward = onForward,
                onEditDraft = onEditDraft,
                openThread = openThread,
                onThreadOpened = onThreadOpened,
                onSenderContact = onSenderContact,
            )
        }

    if (isWide) {
        PermanentNavigationDrawer(
            drawerContent = {
                PermanentDrawerSheet(
                    drawerContainerColor = PlMailTheme.colors.surface,
                    modifier = Modifier.width(SIDEBAR_WIDTH).fillMaxHeight(),
                ) {
                    sidebar()
                }
            },
            content = content,
        )
    } else {
        // Closing the drawer is a navigation step of its own. Without this, back
        // on an open drawer leaves the screen entirely and the drawer is still
        // open when the user comes back.
        BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }

        // Shutting the drawer ends the rearranging, so it cannot be reopened
        // later in a mode nothing on screen explains. Only here: the permanent
        // drawer on a tablet is never closed, so the same effect there would
        // cancel the mode on the frame it was entered.
        LaunchedEffect(drawer.currentValue) {
            if (drawer.currentValue == DrawerValue.Closed) rearranging = false
        }

        ModalNavigationDrawer(
            drawerState = drawer,
            drawerContent = {
                ModalDrawerSheet(
                    drawerState = drawer,
                    drawerContainerColor = PlMailTheme.colors.surface,
                    modifier = Modifier.width(SIDEBAR_WIDTH),
                ) {
                    sidebar()
                }
            },
            content = content,
        )
    }

    editing?.let { request ->
        LabelEditor(
            request = request,
            labels = labels,
            applyTo = labelling,
            onDismiss = {
                editing = null
                labelling = emptyList()
            },
            onDeleted = { deleted ->
                // Back to where the app opens rather than to a label that no
                // longer exists -- otherwise the list keeps paging a mailbox the
                // server has forgotten and reports it as an unreachable account.
                if (selected == MailView.Labelled(deleted)) selectedKey = null
                editing = null
            },
        )
    }
}

/**
 * How wide the sidebar is.
 *
 * Fixed rather than a fraction. Material's default drawer is 360dp, which on a 1280dp tablet leaves
 * the list pane too narrow to hold a subject; 280dp is enough for `Work/Invoices` and a count.
 */
private val SIDEBAR_WIDTH = 280.dp
