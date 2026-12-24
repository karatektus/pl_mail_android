package de.plmail.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import de.plmail.core.data.AppearanceRepository
import de.plmail.core.data.ServerPreferencesRepository
import de.plmail.core.datastore.ServerListLook
import de.plmail.core.designsystem.PlMailAppearance
import de.plmail.core.designsystem.PlMailLayout
import de.plmail.core.designsystem.PlMailListAttachments
import de.plmail.core.designsystem.PlMailListLabels
import de.plmail.core.designsystem.PlMailListStyle
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The appearance settings, read and written.
 *
 * Every setter writes and returns; nothing is held locally and applied on leaving. That is what
 * makes the screen its own preview — the whole app is already re-themed under the sheet by the time
 * the finger lifts — and it is also why there is no "apply" button to get wrong.
 *
 * The repository is the single source, and its source in turn is the server's `Appearance` with
 * anything this device has changed since laid on top. `PlMailAppearance.of(...)` below is unchanged
 * from when the values came out of DataStore alone: the plan promised that swap would touch the
 * resolver's *source* and nothing else, and this is the line where that turned out to be true.
 */
@HiltViewModel
class AppearanceViewModel
@Inject
constructor(
    private val appearances: AppearanceRepository,
    preferences: ServerPreferencesRepository,
) : ViewModel() {

    val appearance: StateFlow<PlMailAppearance> =
        combine(appearances.settings, preferences.prefs.map { it.list }.distinctUntilChanged()) {
                settings,
                look ->
                PlMailAppearance.of(
                        theme = settings.theme,
                        layout = settings.layout,
                        density = settings.density,
                        dynamicColor = settings.dynamicColor,
                        reduceTransparency = settings.reduceTransparency,
                        paneAlpha = settings.paneAlpha,
                        syncWithServer = settings.syncWithServer,
                        accountCorner = settings.accountCorner,
                        listAvatars = settings.listAvatars,
                        previewLines = settings.previewLines,
                        unreadEmphasis = settings.unreadEmphasis,
                        fontFamily = settings.fontFamily,
                        fontScale = settings.fontScale,
                        sidebarDensity = settings.sidebarDensity,
                        listDensity = settings.listDensity,
                        readingDensity = settings.readingDensity,
                    )
                    .let { it.copy(list = it.list.with(look)) }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                // The defaults rather than a nullable state: this screen is
                // drawn inside the theme it is editing, so there is no frame in
                // which "not read yet" could be shown as anything else.
                initialValue = PlMailAppearance(),
            )

    fun choose(layout: PlMailLayout) {
        viewModelScope.launch { appearances.setLayout(layout.wire) }
    }

    fun setDynamicColor(enabled: Boolean) {
        viewModelScope.launch { appearances.setDynamicColor(enabled) }
    }

    fun setReduceTransparency(enabled: Boolean) {
        viewModelScope.launch { appearances.setReduceTransparency(enabled) }
    }

    /** For a phone with a look of its own; the account's text size is a setting of the server's. */
    fun setFontScale(scale: Float) {
        viewModelScope.launch { appearances.setFontScale(scale) }
    }

    /**
     * Whether this phone keeps inheriting the account's appearance.
     *
     * The one control on this screen whose effect is not visible in the preview it sits inside:
     * turning it off changes nothing on screen, because the appearance the phone is already wearing
     * is exactly the one it keeps. What changes is everything after — see
     * [AppearanceRepository.setSyncWithServer]. Note it governs one direction only: nothing on this
     * screen is ever sent to the server in either position.
     */
    fun setSyncWithServer(enabled: Boolean) {
        viewModelScope.launch { appearances.setSyncWithServer(enabled) }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

/** The rest of how a row is drawn (#257), which comes with the settings and not the look. */
internal fun PlMailListStyle.with(look: ServerListLook): PlMailListStyle =
    copy(
        attachments = PlMailListAttachments.fromWire(look.attachments),
        labels = PlMailListLabels.fromWire(look.labels),
        latestSenderOnly = look.sender == "latest",
        fullDate = look.date == "full",
        messageCount = look.messageCount,
        replied = look.replied,
        starAlways = look.star == "always",
    )
