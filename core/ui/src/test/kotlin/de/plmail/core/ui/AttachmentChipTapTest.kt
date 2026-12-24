package de.plmail.core.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import de.plmail.core.database.ThreadEntity
import de.plmail.core.designsystem.PlMailListAttachments
import de.plmail.core.designsystem.PlMailListStyle
import de.plmail.core.designsystem.PlMailTheme
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What a finger on a row's attachment chips does. By position: the row is one semantics node. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-normal-long-notround-any-420dpi")
class AttachmentChipTapTest {

    @get:Rule val compose = createComposeRule()

    private val heard = mutableListOf<String>()

    @Test
    fun `a chip opens its file, and the last one all of them`() {
        show(onFiles = { heard += it ?: "all" })

        tapAlongTheChips()

        assertEquals(listOf("row", "figures.xlsx", "notes.pdf", "all", "row"), heard.changes())
    }

    @Test
    fun `while selecting, a chip is part of the row`() {
        show(onFiles = null)

        tapAlongTheChips()

        assertEquals(listOf("row"), heard.changes())
    }

    @Test
    fun `a long press on a chip still selects the row`() {
        show(onFiles = { heard += it ?: "all" })

        compose.onRoot().performTouchInput { longClick(Offset(120.dp.toPx(), chipLine())) }

        assertEquals(listOf("select"), heard)
    }

    @Test
    fun `a screen reader is offered the list of files`() {
        show(onFiles = { heard += it ?: "all" })

        val actions =
            compose
                .onNodeWithContentDescription("Ada", substring = true)
                .fetchSemanticsNode()
                .config[SemanticsActions.CustomActions]
        compose.runOnIdle { actions.single { it.label == "Show attachments" }.action() }

        assertEquals(listOf("all"), heard)
    }

    private fun show(onFiles: ((String?) -> Unit)?) {
        compose.setContent {
            PlMailTheme(list = PlMailListStyle(attachments = PlMailListAttachments.CHIPS)) {
                ThreadRow(
                    thread =
                        ThreadEntity(
                            uid = "a#t1",
                            accountKey = "a",
                            threadId = "t1",
                            latestReceivedAt = 0,
                            subject = "The quarterly figures",
                            participantsSummary = "Ada",
                            hasAttachment = true,
                            attachmentNames = "figures.xlsx\nnotes.pdf\nscan-1.jpg\nscan-2.jpg",
                        ),
                    onClick = { heard += "row" },
                    onLongClick = { heard += "select" },
                    onFiles = onFiles,
                )
            }
        }
    }

    private fun tapAlongTheChips() {
        for (x in 8..400 step 8) {
            compose.onRoot().performTouchInput { click(Offset(x.dp.toPx(), chipLine())) }
            compose.waitForIdle()
        }
    }

    /** The chips are the row's last line, above its padding. */
    private fun androidx.compose.ui.test.TouchInjectionScope.chipLine() = height - 22.dp.toPx()

    private fun List<String>.changes() = filterIndexed { i, it -> i == 0 || this[i - 1] != it }
}
