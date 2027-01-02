package de.plmail.feature.settings

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.plmail.core.data.AppLanguage
import de.plmail.core.data.SeparateApp
import de.plmail.core.designsystem.PlMailAppearance
import de.plmail.core.designsystem.PlMailLayout
import de.plmail.core.designsystem.PlMailTheme

/**
 * How plMail looks on this phone, where that is this phone's to say (#234).
 *
 * The theme, density, type and list are the person's settings on the server, drawn with the rest of
 * them by [CataloguePage]. Here is what the server has no word for: the language of the app,
 * whether it follows the browser's look at all, the wallpaper's colours, and the home screen.
 *
 * Every control is live and written at once; there is no apply button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceScreen(onBack: () -> Unit, viewModel: AppearanceViewModel = hiltViewModel()) {
    val appearance by viewModel.appearance.collectAsStateWithLifecycle()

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
                title = { Text(stringResource(R.string.settings_device_look)) },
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
            Language()
            MatchTheWeb(appearance, onChange = viewModel::setSyncWithServer)
            DynamicColour(appearance, onChange = viewModel::setDynamicColor)
            Layouts(appearance, onChoose = viewModel::choose)
            Accessibility(
                appearance = appearance,
                onReduceTransparency = viewModel::setReduceTransparency,
            )
            HomeScreen()
        }
    }
}

/**
 * The separate apps' own launcher icons: calendar, tasks and contacts.
 *
 * **Here rather than on a settings screen of their own**, and the choice is worth stating because
 * this is not a theme. There is no general settings screen in this app — the drawer opens Accounts,
 * Appearance, Push and Diagnostics, each of which is one subject — so a screen for these switches
 * would have added a fifth drawer row that says "Miscellaneous". What they actually change is what
 * the product looks like from outside itself, which is the same question as the icon's colours, and
 * they are last on the screen because they are the only controls here that leave the app.
 *
 * Each is hidden outright where the server does not publish it, exactly as the drawer's row is: a
 * switch offering a home-screen icon for a calendar that does not exist is worse than no switch.
 *
 * Their own view model, and not fields bolted onto [AppearanceViewModel]. Everything else on this
 * screen is a preference that syncs to the server and comes back to every device; these are facts
 * held by this phone's package manager, and mixing the two would put values that cannot sync into
 * the object whose whole contract is that it does.
 */
@Composable
private fun HomeScreen(viewModel: SeparateAppsViewModel = hiltViewModel()) {
    val offered by viewModel.offered.collectAsStateWithLifecycle()

    if (offered.isEmpty()) return

    // On resume rather than once, because the answer is the system's and the
    // system can have been asked by somebody else while this screen was in the
    // background. See SeparateAppsViewModel.refresh.
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose {}
    }

    Section(stringResource(R.string.appearance_home_screen)) {
        offered.forEach { app ->
            Toggle(
                title = stringResource(app.title),
                body = null,
                isOn = app in viewModel.isOn,
                onChange = { viewModel.setEnabled(app, it) },
            )
        }

        // Three separate honesties, and every one of them is something a user
        // would otherwise report as a fault: an icon may not appear at once,
        // the app becomes a second entry in the recent-apps list, and none of
        // this follows them to another device. Said once for the group rather
        // than under every switch.
        Text(
            text = stringResource(R.string.appearance_separate_app_body),
            style = MaterialTheme.typography.bodySmall,
            color = PlMailTheme.values.colors.inkMuted,
        )
    }
}

private val SeparateApp.title: Int
    get() =
        when (this) {
            SeparateApp.CALENDAR -> R.string.appearance_calendar_icon
            SeparateApp.TASKS -> R.string.appearance_tasks_icon
            SeparateApp.CONTACTS -> R.string.appearance_contacts_icon
        }

/**
 * The language the app is drawn in — **this device's, and never the account's**.
 *
 * Above [MatchTheWeb] deliberately: everything that switch decides the meaning of is below it, and
 * this is not one of those things. Nothing on this path reaches the server in either position of
 * the switch, there is no language in the account's `Appearance`, and the body says so in words as
 * well — see the screen's own note for why the position is not left to argue it alone.
 *
 * **The control is the platform's own setting and not a copy of it.** From API 33 the same value is
 * editable in Settings → Apps → plMail → Language, so this reads it back on every resume rather
 * than remembering what it wrote; a user who set German over there must not come back to a picker
 * still claiming English. Below 33 there is nothing to come back from — no system entry exists —
 * which is also why the supporting line about it is only drawn where it is true.
 *
 * **[Activity.recreate] below API 33, and nothing above it.** From 33 the platform treats the
 * per-app locale as a configuration change and re-creates the activity itself; calling it again
 * would be a second re-creation of a screen that has already gone. Below 33 nothing is watching, so
 * a language chosen and not applied would sit there looking selected while the app went on in the
 * old one — which reads as a control that does not work.
 */
@Composable
private fun Language(viewModel: LanguageViewModel = hiltViewModel()) {
    val activity = LocalActivity.current

    // On resume rather than once, for the reason HomeScreen's note gives: the
    // answer is the system's, and the system can have been asked by Android's
    // own settings screen while this one was in the background.
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose {}
    }

    LanguageSection(
        chosen = viewModel.chosen,
        hasSystemEntry = viewModel.isAppliedBySystem,
        onChoose = { language ->
            viewModel.choose(language)

            if (!viewModel.isAppliedBySystem) activity?.recreate()
        },
    )
}

/**
 * The picker itself, with no view model and no activity behind it.
 *
 * Split out for `LanguageScreenshotTest`, which is the only reason this seam exists and is a good
 * enough one: this section has three states worth *seeing* rather than asserting — the ordinary
 * one, the extra line that only appears where Android has a language screen of its own, and the row
 * with nothing lit that a language this build no longer ships produces. The last of those is a
 * state nobody will ever reach by hand, and a picture of it is the only way to know it reads as
 * "none of these" rather than as a control that failed to draw.
 *
 * @param chosen null where the app is set to a language this build does not offer, which draws the
 *   row with nothing selected — see [AppLanguage.of].
 * @param hasSystemEntry whether Android has its own per-app language screen to point at, which is
 *   API 33 and up. False below it, where naming a screen the user cannot find is worse than
 *   silence.
 */
@Composable
internal fun LanguageSection(
    chosen: AppLanguage?,
    hasSystemEntry: Boolean,
    onChoose: (AppLanguage) -> Unit,
) {
    Section(stringResource(R.string.appearance_language)) {
        Choices(
            options = AppLanguage.entries,
            chosen = chosen,
            label = { stringResource(it.label()) },
            onChoose = onChoose,
            perRow = 3,
        )

        Text(
            text = stringResource(R.string.appearance_language_body),
            style = MaterialTheme.typography.bodySmall,
            color = PlMailTheme.colors.inkMuted,
        )

        if (hasSystemEntry) {
            Text(
                text = stringResource(R.string.appearance_language_system),
                style = MaterialTheme.typography.bodySmall,
                color = PlMailTheme.colors.inkMuted,
            )
        }
    }
}

/**
 * Whether this phone wears the account's appearance or one of its own.
 *
 * **Before everything it governs, because it decides what every control below it means.** Off, the
 * pickers stop being a shared preference and become this device's own; nothing about them changes
 * visibly, which is exactly why the switch has to be read before them rather than found afterwards.
 * Only [Language] is ahead of it, and only because the switch has no say over that one.
 *
 * The supporting text says the two things a user cannot work out by trying it, and both are things
 * they would otherwise only discover by being surprised. That turning it off leaves the browser
 * alone is a *promise*, not a description — it is the reason `Appearance/set` is never called while
 * the switch is off, rather than being called with the values the phone happened to have. And that
 * turning it back on discards this device's choices is the half nobody expects: a merge would be
 * the intuitive behaviour and there is no correct one, because the phone's month of divergence and
 * the browser's are both deliberate. Saying so beforehand is cheaper than any merge rule.
 */
@Composable
private fun MatchTheWeb(appearance: PlMailAppearance, onChange: (Boolean) -> Unit) {
    Toggle(
        title = stringResource(R.string.appearance_sync),
        body = stringResource(R.string.appearance_sync_body),
        isOn = appearance.syncWithServer,
        onChange = onChange,
    )
}

@Composable
private fun DynamicColour(appearance: PlMailAppearance, onChange: (Boolean) -> Unit) {
    Toggle(
        title = stringResource(R.string.appearance_dynamic),
        body = stringResource(R.string.appearance_dynamic_body),
        isOn = appearance.dynamicColor,
        onChange = onChange,
    )
}

@Composable
private fun Layouts(appearance: PlMailAppearance, onChoose: (PlMailLayout) -> Unit) {
    Section(stringResource(R.string.appearance_layout)) {
        Choices(
            options = PlMailLayout.entries,
            chosen = appearance.layout,
            label = { stringResource(it.label()) },
            onChoose = onChoose,
        )

        Text(
            text = stringResource(R.string.appearance_layout_body),
            style = MaterialTheme.typography.bodySmall,
            color = PlMailTheme.colors.inkMuted,
        )

        // Said out loud now that appearance actually syncs. Someone who frosted
        // their panes in the browser will find this phone drawing them solid,
        // and the difference is worth a sentence rather than a bug report:
        // Compose blurs a composable's own content and has no backdrop filter,
        // so a "frosted" pane here would blur the text on it rather than the
        // list behind it. The value is kept and sent back untouched, so nothing
        // this app does undoes the choice.
        if (appearance.layout == PlMailLayout.BOXED) {
            Text(
                text = stringResource(R.string.appearance_blur_unsupported),
                style = MaterialTheme.typography.bodySmall,
                color = PlMailTheme.colors.inkMuted,
            )
        }
    }
}

@Composable
private fun Accessibility(
    appearance: PlMailAppearance,
    onReduceTransparency: (Boolean) -> Unit,
) {
    Section(stringResource(R.string.appearance_accessibility)) {
        Toggle(
            title = stringResource(R.string.appearance_solid_panes),
            // Says what Android cannot: there is no system reduce-transparency
            // setting to inherit, unlike reduced motion, which the app already
            // honours without asking. So this switch exists and the motion one
            // does not, and the body explains that rather than leaving it as an
            // apparent inconsistency.
            body = stringResource(R.string.appearance_solid_panes_body),
            isOn = appearance.reduceTransparency,
            onChange = onReduceTransparency,
        )
    }
}

/**
 * A row of mutually exclusive options.
 *
 * Not Material's `SegmentedButton`: it takes its shape from the shape scale, which in this design
 * system is the *pane* radius, so a boxed layout would round a control the tokens say must never be
 * rounded. Written out instead, against `radii.control`, which is the rule rather than an exception
 * to it.
 *
 * **[chosen] is nullable and none of [options] need match it.** Every caller but one passes a value
 * from the list, so nothing draws unselected in practice — but [Language] can be set to a language
 * this build does not ship, and the only honest picture of that is a row with nothing lit. A
 * control that picked the nearest option instead would be reporting a state the app is not in, and
 * the state it reported would be the one the user could not then leave.
 */
@Composable
internal fun <T> Choices(
    options: List<T>,
    chosen: T?,
    label: @Composable (T) -> String,
    onChoose: (T) -> Unit,
    /** Where the options are too many for one line, how many stand on each. */
    perRow: Int = options.size,
) {
    val theme = PlMailTheme.values

    Column(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(theme.spacing.tiny),
    ) {
        options.chunked(perRow).forEach { row ->
            Row(
                // As tall as the one that wraps, all of them.
                modifier = Modifier.height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(theme.spacing.tiny),
            ) {
                row.forEach { option ->
                    val isChosen = option == chosen
                    val text = label(option)

                    Box(
                        modifier =
                            Modifier.weight(1f)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(theme.radii.control))
                                .clickable(role = Role.RadioButton, onClick = { onChoose(option) })
                                .background(
                                    if (isChosen) theme.colors.accentSoft else theme.colors.surface
                                )
                                .border(
                                    width = theme.spacing.hair,
                                    color =
                                        if (isChosen) theme.colors.accent else theme.colors.line,
                                    shape = RoundedCornerShape(theme.radii.control),
                                )
                                // A control the user taps, so it clears the touch
                                // target whatever the density scale did to the padding
                                // around it.
                                .heightIn(min = theme.spacing.touchTarget)
                                .padding(theme.spacing.small),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = text,
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (isChosen) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isChosen) theme.colors.accent else theme.colors.inkSoft,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun Toggle(
    title: String,
    /** Null for a switch whose title says it all, where a note for the group follows instead. */
    body: String?,
    isOn: Boolean,
    onChange: (Boolean) -> Unit,
    /** False where the switch has nothing to decide just now. Its body should say why. */
    isEnabled: Boolean = true,
) {
    val theme = PlMailTheme.values

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(theme.spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = theme.colors.ink,
            )
            if (body != null) {
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    color = theme.colors.inkMuted,
                )
            }
        }

        Switch(
            checked = isOn,
            onCheckedChange = onChange,
            enabled = isEnabled,
            // The title again, on the switch itself. Without it TalkBack
            // announces the row as "Keep panes solid" and then, as a separate
            // stop, "off, switch" -- and somebody who reached the control by
            // swiping to it, or who is scrubbing the screen with a finger, gets
            // only the second half. Naming the switch costs a repetition for
            // anybody reading the screen top to bottom and is the difference
            // between a usable control and a guess for anybody who is not.
            modifier = Modifier.semantics { contentDescription = title },
            colors =
                SwitchDefaults.colors(
                    checkedThumbColor = theme.colors.onAccent,
                    checkedTrackColor = theme.colors.accent,
                    uncheckedThumbColor = theme.colors.inkFaint,
                    uncheckedTrackColor = theme.colors.sunken,
                    uncheckedBorderColor = theme.colors.line,
                ),
        )
    }
}

/**
 * The language names, and why they are the same word in every translation.
 *
 * "English" and "Deutsch" are endonyms — each language's name for itself — so they are identical in
 * every `values` directory on purpose rather than by omission. Somebody hunting for their own
 * language in a list they cannot currently read is looking for the word *they* use for it, which is
 * exactly the case a language picker has to serve; translating them would put "Německy" in front of
 * the one person who most needs to recognise "Deutsch".
 */
private fun AppLanguage.label(): Int =
    when (this) {
        AppLanguage.SYSTEM -> R.string.language_system
        AppLanguage.ENGLISH -> R.string.language_english
        AppLanguage.GERMAN -> R.string.language_german
        AppLanguage.FRENCH -> R.string.language_french
        AppLanguage.DUTCH -> R.string.language_dutch
        AppLanguage.KOREAN -> R.string.language_korean
        AppLanguage.RUSSIAN -> R.string.language_russian
    }

private fun PlMailLayout.label(): Int =
    when (this) {
        PlMailLayout.FLAT -> R.string.layout_flat
        PlMailLayout.BOXED -> R.string.layout_boxed
    }
