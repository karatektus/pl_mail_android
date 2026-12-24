package de.plmail.feature.mail

import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import de.plmail.core.database.AttachmentEntity
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.core.designsystem.PlMailThemeChoice
import de.plmail.jmap.methods.Integration
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The sheet a tap on a list row's attachment chips opens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-normal-long-notround-any-420dpi")
class AttachmentSheetTest {

    @get:Rule val compose = createComposeRule()

    private val files =
        listOf(
            file("1", "figures.xlsx", "application/vnd.ms-excel", 48_200),
            file(
                "2",
                "Rechnung_2025-11_Stadtwerke_Muenchen_881204.pdf",
                "application/pdf",
                1_400_000,
            ),
            file("3", "scan-1.jpg", "image/jpeg", 2_310_000),
        )
    private val nextcloud = Integration(id = "i1", name = "Nextcloud", providerName = "Nextcloud")

    @Test
    fun severalFiles() {
        capture(
            "attachment-sheet",
            AttachmentSheetState(
                files = files,
                isLoading = false,
                busy = setOf("3"),
                saveTargets = listOf(nextcloud),
            ),
        )
    }

    @Test
    fun oneFileThatCouldNotBeFetched() {
        capture(
            "attachment-sheet-failed",
            AttachmentSheetState(
                files = files.take(1),
                isLoading = false,
                notice = AttachmentNotice.OpenFailed("Connection refused"),
            ),
        )
    }

    @Test
    fun `a file opens, saves and goes to a connection`() {
        val done = mutableListOf<String>()
        compose.setContent {
            PlMailTheme {
                AttachmentSheetContent(
                    state =
                        AttachmentSheetState(
                            files = files.take(1),
                            isLoading = false,
                            saveTargets = listOf(nextcloud),
                        ),
                    onOpen = { done += "open ${it.name}" },
                    onSave = { done += "save ${it.name}" },
                    onSaveTo = { file, to -> done += "${file.name} to ${to.name}" },
                )
            }
        }

        compose.onNodeWithText("figures.xlsx").performClick()
        compose.onNodeWithContentDescription("Save figures.xlsx").performClick()
        compose.onNodeWithContentDescription("Save figures.xlsx to a connection").performClick()
        compose.onNodeWithText("Save to Nextcloud").performClick()

        assertEquals(
            listOf("open figures.xlsx", "save figures.xlsx", "figures.xlsx to Nextcloud"),
            done,
        )
    }

    @Test
    fun `a chip stands for the files of its name`() {
        val twice = files + file("4", "scan-1.jpg", "image/jpeg", 9) + file("5", "a\nb", "x/y", 9)

        assertEquals(listOf("3", "4"), twice.called("scan-1.jpg").map { it.uid })
        assertEquals(listOf("5"), twice.called("a b").map { it.uid })
        assertEquals(twice, twice.called(null))
    }

    @Test
    fun `what is shown survives the app being recreated`() {
        val scope = SaverScope { true }

        for (shown in
            listOf(RowFiles("a", "t", emailId = null, name = null), RowFiles("a", "t", "e", "n"))) {
            val saved = with(RowFiles.Saver) { scope.save(shown) }
            assertEquals(shown, RowFiles.Saver.restore(saved!!))
        }
    }

    private fun file(uid: String, name: String, type: String, size: Long) =
        AttachmentEntity(
            uid = uid,
            emailUid = "e1",
            accountKey = "a",
            partId = uid,
            blobId = "b$uid",
            name = name,
            type = type,
            size = size,
        )

    private fun capture(name: String, state: AttachmentSheetState) {
        val scheme = mutableStateOf(PlMailThemeChoice.LIGHT)
        // The spinner turns: frozen, so the picture is the same every time.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            PlMailTheme(theme = scheme.value) {
                Surface(modifier = Modifier.width(411.dp)) {
                    AttachmentSheetContent(state, onOpen = {}, onSave = {}, onSaveTo = { _, _ -> })
                }
            }
        }

        listOf(PlMailThemeChoice.LIGHT, PlMailThemeChoice.DARK).forEach { choice ->
            scheme.value = choice
            compose.mainClock.advanceTimeByFrame()
            compose.mainClock.advanceTimeByFrame()

            compose
                .onRoot()
                .captureRoboImage("src/test/screenshots/$name-${choice.name.lowercase()}.png")
        }
    }
}
