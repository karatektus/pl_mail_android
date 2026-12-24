package de.plmail.feature.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import de.plmail.core.data.SendingAddress
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.core.designsystem.PlMailThemeChoice
import de.plmail.core.ui.testing.assertEveryControlIsReachable
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The sending addresses, one address being edited, and a new one (#219), in both schemes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-normal-long-notround-any-420dpi")
class AddressesScreenshotTest {

    @get:Rule val compose = createComposeRule()

    private val color = Color(0xFF7AA7F0)

    private val own =
        SendingAddress(
            identityId = "1",
            name = "Anna Example",
            email = "anna@outlook.example",
            htmlSignature = "<p>Kind regards</p><p><b>Anna Example</b> · Example Club</p>",
            mayDelete = false,
            bcc = listOf("archive@example.org"),
            bccInherited = true,
            replyTo = listOf("team@example.org"),
            replyToInherited = true,
        )

    private val alias =
        SendingAddress(
            identityId = "2",
            name = "Anna Example",
            email = "anna@example.org",
            htmlSignature = "",
            mayDelete = true,
            bcc = listOf("archive@example.org"),
            bccInherited = false,
            replyTo = listOf("office@example.org"),
            replyToInherited = false,
        )

    @Test fun list() = capture("addresses-list") { listPage() }

    @Test
    fun edit() =
        capture("addresses-edit") {
            AddressEditPage(
                address = own,
                accountColor = color,
                isSaving = false,
                snackbars = SnackbarHostState(),
                onSave = { _, _, _, _ -> },
                onRemove = {},
                onBack = {},
            )
        }

    @Test
    fun add() =
        capture("addresses-add") {
            AddressAddPage(
                accountName = "anna@outlook.example",
                suggestedName = "Anna Example",
                isSaving = false,
                snackbars = SnackbarHostState(),
                onSave = { _, _, _ -> },
                onClose = {},
            )
        }

    @Test
    fun everyControlIsReachable() {
        var density: Density? = null
        compose.setContent {
            density = LocalDensity.current
            PlMailTheme { Surface { listPage() } }
        }
        compose.onRoot().assertEveryControlIsReachable(density!!, rowsMayBe = null)
    }

    @Test
    fun `the editor's controls are reachable`() {
        var density: Density? = null
        compose.setContent {
            density = LocalDensity.current
            PlMailTheme {
                Surface {
                    AddressEditPage(
                        address = alias,
                        accountColor = color,
                        isSaving = false,
                        snackbars = SnackbarHostState(),
                        onSave = { _, _, _, _ -> },
                        onRemove = {},
                        onBack = {},
                    )
                }
            }
        }
        compose.onRoot().assertEveryControlIsReachable(density!!, rowsMayBe = null)
    }

    @Test
    fun `an address's Bcc is the account's, its own, or none`() {
        assertEquals(ListChoice.ACCOUNT, ListChoice.of(true, own.bcc))
        assertEquals(ListChoice.OWN, ListChoice.of(false, alias.bcc))
        assertEquals(ListChoice.NONE, ListChoice.of(false, emptyList()))
        assertEquals(ListChoice.ACCOUNT, ListChoice.of(null, alias.bcc))
    }

    @Composable
    private fun listPage() =
        AddressListPage(
            accountName = "anna@outlook.example",
            accountColor = color,
            addresses = listOf(own, alias),
            snackbars = SnackbarHostState(),
            onOpen = {},
            onAdd = {},
            onBack = {},
        )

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
