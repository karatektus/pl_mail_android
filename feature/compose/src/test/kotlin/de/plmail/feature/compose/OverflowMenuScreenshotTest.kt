package de.plmail.feature.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import de.plmail.core.data.EncryptionPlan
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.core.designsystem.PlMailThemeChoice
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The composer's overflow menu with every row it can have, in German, where the labels are longest.
 * Guards that the rows share one shape: icon, then label, with discarding below a divider.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "de-rDE-w411dp-h891dp-normal-long-notround-any-420dpi")
class OverflowMenuScreenshotTest {

    @get:Rule val compose = createComposeRule()

    @Test
    fun everyRow() {
        val scheme = mutableStateOf(PlMailThemeChoice.LIGHT)

        compose.setContent {
            PlMailTheme(theme = scheme.value) {
                // The menu's own container, without the popup Robolectric cannot capture.
                Surface(
                    modifier = Modifier.width(260.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Column(modifier = Modifier.padding(vertical = 8.dp)) {
                        OverflowMenuItems(
                            canSchedule = true,
                            hasTemplates = true,
                            signing = EncryptionPlan(available = true, sign = true),
                            onToggleSigning = {},
                            onTemplates = {},
                            onSendLater = {},
                            onDiscard = {},
                            onClose = {},
                        )
                    }
                }
            }
        }

        listOf(PlMailThemeChoice.LIGHT, PlMailThemeChoice.DARK).forEach { choice ->
            scheme.value = choice
            compose.waitForIdle()

            compose
                .onRoot()
                .captureRoboImage(
                    "src/test/screenshots/compose-overflow-menu-${choice.name.lowercase()}.png"
                )
        }
    }
}
