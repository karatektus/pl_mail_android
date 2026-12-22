package de.plmail.feature.compose.templates

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import de.plmail.core.data.TemplateAccount
import de.plmail.core.data.TemplateLibrary
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.core.designsystem.PlMailThemeChoice
import de.plmail.jmap.methods.Template
import de.plmail.jmap.methods.TemplateFolder
import de.plmail.jmap.protocol.TemplatesCapability
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The template list with nothing in it, and with a folder and an account that hold some (#209). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h700dp-normal-long-notround-any-420dpi")
class TemplatesScreenshotTest {

    @get:Rule val compose = createComposeRule()

    private val accounts =
        listOf(
            TemplateAccount("k1", "1", "anna@example.org"),
            TemplateAccount("k2", "2", "work@example.org"),
        )

    @Test fun empty() = capture("empty", TemplateLibrary(emptyList(), emptyList(), accounts, CAP))

    @Test
    fun filled() =
        capture(
            "filled",
            TemplateLibrary(
                templates =
                    listOf(
                        Template(
                            id = "1",
                            name = "Thanks",
                            htmlBody = "<p>Thank you for your order.</p>",
                        ),
                        Template(
                            id = "2",
                            name = "Quote",
                            htmlBody = "<p>Here is our offer.</p>",
                            folderId = "f",
                        ),
                        Template(id = "3", name = "Out of office", accountId = "1"),
                    ),
                folders = listOf(TemplateFolder(id = "f", name = "Offers")),
                accounts = accounts,
                capability = CAP,
            ),
        )

    private fun capture(name: String, library: TemplateLibrary) {
        val scheme = mutableStateOf(PlMailThemeChoice.LIGHT)

        compose.setContent {
            PlMailTheme(theme = scheme.value) {
                TemplateTree(
                    state = TemplatesUiState(library = library, isLoading = false),
                    snackbars = SnackbarHostState(),
                    onBack = {},
                    onRetry = {},
                    onOpen = {},
                    onCreate = {},
                    onDuplicate = { _, _ -> },
                    onDelete = {},
                    onCreateFolder = { _, _ -> },
                    onRenameFolder = { _, _ -> },
                    onDeleteFolder = {},
                )
            }
        }

        listOf(PlMailThemeChoice.LIGHT, PlMailThemeChoice.DARK).forEach { choice ->
            scheme.value = choice
            compose.waitForIdle()
            compose
                .onRoot()
                .captureRoboImage(
                    "src/test/screenshots/templates-$name-${choice.name.lowercase()}.png"
                )
        }
    }

    private companion object {
        val CAP = TemplatesCapability()
    }
}
