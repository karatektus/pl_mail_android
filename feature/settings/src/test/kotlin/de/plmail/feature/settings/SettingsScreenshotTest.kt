package de.plmail.feature.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import de.plmail.core.data.SettingOutcome
import de.plmail.core.data.SettingsCatalogue
import de.plmail.core.data.SettingsState
import de.plmail.core.data.SwipeAction
import de.plmail.core.data.SwipeActions
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.core.designsystem.PlMailThemeChoice
import de.plmail.core.ui.testing.assertEveryControlIsReachable
import de.plmail.jmap.methods.SettingsAreaNode
import de.plmail.jmap.methods.SettingsCardNode
import de.plmail.jmap.methods.SettingsPageNode
import de.plmail.jmap.methods.UserSetting
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The settings screen's three pages (#206), in both schemes, and its rows reachable.
 *
 * Drawn through the page composables rather than `SettingsScreen`, which needs Hilt and three view
 * models; what is guarded is the drawing, and the drawing is a function of [SettingsHome] and the
 * links. One account needing attention, so the warning line is in the picture.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-normal-long-notround-any-420dpi")
class SettingsScreenshotTest {

    @get:Rule val compose = createComposeRule()

    private val home =
        SettingsHome(
            signedInAs = "anna@example.org",
            server = "mail.example.org",
            appVersion = "0.6.0",
            serverVersion = "0.6.0",
            theme = "Dark",
            fontScale = 1f,
            swipes = SwipeActions(toEnd = SwipeAction.ARCHIVE, toStart = SwipeAction.SNOOZE),
            accountCount = 3,
            needingAttention = 1,
        )

    private val links =
        SettingsLinks(
            appearance = {},
            gestures = {},
            notifications = {},
            accounts = {},
            push = {},
            encryption = {},
            diagnostics = {},
            templates = {},
        )

    private val web: (String) -> Unit = {}

    private fun drawHome(name: String, home: SettingsHome, state: SettingsState) =
        capture(name) {
            SettingsHomePage(
                home = home,
                links = links,
                onFontScale = {},
                onLook = {},
                onProfile = {},
                onDevice = {},
                state = state,
                onAll = {},
                onRetry = {},
                openWeb = web,
                onBack = {},
            )
        }

    @Test fun home() = drawHome("settings-home", home, READY)

    /** A server before v0.6.0: its settings are one link to the web. */
    @Test
    fun olderServer() =
        drawHome(
            "settings-home-older-server",
            home.copy(serverVersion = null, theme = null, hasLook = false),
            SettingsState.Unavailable,
        )

    @Test fun device() = capture("settings-device") { DevicePage(links = links, onBack = {}) }

    @Test
    fun allAreas() =
        capture("settings-all") {
            CatalogueAreasPage(
                catalogue = CATALOGUE,
                query = "",
                onQuery = {},
                actions = actions,
                onArea = {},
                onBack = {},
            )
        }

    @Test
    fun search() =
        capture("settings-search") {
            CatalogueAreasPage(
                catalogue = CATALOGUE,
                query = "pin",
                onQuery = {},
                actions = actions,
                onArea = {},
                onBack = {},
            )
        }

    /** One row of every type, a refusal, and a switch the administrator holds. */
    @Test
    fun page() =
        capture("settings-page") {
            CataloguePage(
                catalogue = CATALOGUE,
                page = CATALOGUE.areas.first().pages.first(),
                actions = actions,
                onBack = {},
            )
        }

    private val actions =
        CatalogueActions(
            problems = mapOf("firstName" to SettingOutcome.Refused("That name is already in use.")),
            onSet = { _, _ -> },
            editor = links::editorFor,
            openUrl = {},
        )

    @Test
    fun `every control on the home page is reachable and named`() {
        var density: Density? = null

        compose.setContent {
            density = LocalDensity.current
            PlMailTheme {
                Surface {
                    SettingsHomePage(
                        home = home,
                        links = links,
                        onFontScale = {},
                        onLook = {},
                        onProfile = {},
                        onDevice = {},
                        state = READY,
                        onAll = {},
                        onRetry = {},
                        openWeb = web,
                        onBack = {},
                    )
                }
            }
        }

        compose.onRoot().assertEveryControlIsReachable(density!!, rowsMayBe = null)
    }

    private fun capture(name: String, content: @Composable () -> Unit) {
        val scheme = mutableStateOf(PlMailThemeChoice.LIGHT)

        compose.setContent {
            PlMailTheme(theme = scheme.value) {
                Surface(modifier = Modifier.width(411.dp).height(891.dp)) { Box { content() } }
            }
        }

        listOf(PlMailThemeChoice.LIGHT, PlMailThemeChoice.DARK).forEach { choice ->
            scheme.value = choice
            compose.waitForIdle()
            compose
                .onRoot()
                .captureRoboImage("src/test/screenshots/$name-${choice.name.lowercase()}.png")
        }
    }

    private companion object {
        fun setting(id: String, type: String, label: String, value: JsonElement = JsonNull) =
            UserSetting(
                id = id,
                area = "inbox",
                page = "list",
                card = id,
                type = type,
                label = label,
                value = value,
            )

        val SETTINGS =
            listOf(
                setting("firstName", UserSetting.TEXT, "First name", JsonPrimitive("Anna")),
                setting("pinKeep", UserSetting.BOOLEAN, "Keep pins when moved", JsonPrimitive(true))
                    .copy(hint = "A pinned conversation stays pinned in its new folder."),
                setting("search", UserSetting.BOOLEAN, "Search by meaning", JsonPrimitive(false))
                    .copy(
                        enabled = false,
                        disabledReason = "Not switched on for this installation",
                    ),
                setting("clock", UserSetting.CHOICE, "Clock")
                    .copy(nullable = true, nullLabel = "Follow your language"),
                setting("pinDays", UserSetting.NUMBER, "Pins last", JsonPrimitive(30))
                    .copy(
                        nullable = true,
                        nullLabel = "Forever",
                        unit = "days",
                        min = 1.0,
                        max = 3650.0,
                        step = 1.0,
                    ),
                setting("alpha", UserSetting.NUMBER, "Panel opacity", JsonPrimitive(0.8))
                    .copy(min = 0.15, max = 1.0, step = 0.01),
                setting("accent", UserSetting.COLOR, "Accent colour", JsonPrimitive("#7d6b4f")),
                setting("labels", UserSetting.LINK, "Labels").copy(url = "https://example.org"),
                setting("templates", UserSetting.LINK, "Templates").copy(screen = "templates"),
            )

        val CATALOGUE =
            SettingsCatalogue(
                areas =
                    listOf(
                        SettingsAreaNode(
                            "inbox",
                            "Inbox",
                            listOf(
                                SettingsPageNode(
                                    "list",
                                    "Message list",
                                    cards = SETTINGS.map { SettingsCardNode(it.id, it.label) },
                                )
                            ),
                        ),
                        SettingsAreaNode("empty", "Nothing on it"),
                    ),
                settings = SETTINGS,
                serverVersion = "0.6.0",
            )

        val READY = SettingsState.Ready(CATALOGUE)
    }
}
