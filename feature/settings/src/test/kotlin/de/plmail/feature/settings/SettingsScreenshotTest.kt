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
import de.plmail.core.data.SwipeAction
import de.plmail.core.data.SwipeActions
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.core.designsystem.PlMailThemeChoice
import de.plmail.core.ui.testing.assertEveryControlIsReachable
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
            appVersion = "0.5.1",
            theme = PlMailThemeChoice.DARK,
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

    @Test
    fun home() {
        capture("settings-home") {
            SettingsHomePage(
                home = home,
                links = links,
                onTheme = {},
                onFontScale = {},
                onDevice = {},
                onAll = {},
                openWeb = web,
                onBack = {},
            )
        }
    }

    @Test
    fun allAreas() {
        capture("settings-all") {
            AllSettingsPage(links = links, openWeb = web, onArea = {}, onBack = {})
        }
    }

    @Test
    fun inbox() {
        capture("settings-inbox") {
            SettingsAreaPage(
                area = SettingsArea.INBOX,
                links = links,
                home = home,
                openWeb = web,
                onBack = {},
            )
        }
    }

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
                        onTheme = {},
                        onFontScale = {},
                        onDevice = {},
                        onAll = {},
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
}
