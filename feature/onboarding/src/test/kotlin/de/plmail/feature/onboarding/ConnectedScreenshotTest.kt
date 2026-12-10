package de.plmail.feature.onboarding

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
import de.plmail.core.data.ReachableAccount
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
 * The end of sign-in (#215), folded and opened, in both schemes.
 *
 * Seven mailboxes, as on a real account with several boxes, so the summary shows four faces and the
 * count; one without a colour, which falls back to the accent.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-normal-long-notround-any-420dpi")
class ConnectedScreenshotTest {

    @get:Rule val compose = createComposeRule()

    private val accounts =
        listOf(
            ReachableAccount("anna@example.org", "#0b6b57", "#63c495"),
            ReachableAccount("anna@outlook.example", "#2f5fb3", "#7aa7f0"),
            ReachableAccount("anna.private@example.net", "#b4611a", "#f0a35e"),
            ReachableAccount("info@club.example", "#9c3f84", "#d98bc4"),
            ReachableAccount("contact@example.org", "#8a7414", "#e6d27a"),
            ReachableAccount("anna@fastmail.example", "#1f7c78", "#8fd3d0"),
            ReachableAccount("Archive", null, null),
        )

    // Opened through its argument rather than a tap: a tap leaves a ripple
    // fading in the picture, and the frame it is caught in varies.
    private fun screen(open: Boolean = false): @Composable () -> Unit = {
        ConnectedScreen(
            username = "anna@example.org",
            host = "mail.example.org",
            accounts = accounts,
            onContinue = {},
            startOpen = open,
        )
    }

    @Test fun folded() = capture("connected-folded", open = false)

    @Test fun opened() = capture("connected-opened", open = true)

    @Test
    fun everyControlIsReachable() {
        var density: Density? = null

        compose.setContent {
            density = LocalDensity.current
            PlMailTheme(theme = PlMailThemeChoice.LIGHT) { screen()() }
        }
        compose.onRoot().assertEveryControlIsReachable(density!!, rowsMayBe = null)
    }

    private fun capture(name: String, open: Boolean) {
        val scheme = mutableStateOf(PlMailThemeChoice.LIGHT)

        compose.setContent {
            PlMailTheme(theme = scheme.value) {
                Surface(modifier = Modifier.width(411.dp).height(891.dp)) { Box { screen(open)() } }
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
