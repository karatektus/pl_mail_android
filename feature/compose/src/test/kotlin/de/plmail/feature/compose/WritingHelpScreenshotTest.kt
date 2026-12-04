package de.plmail.feature.compose

import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.core.designsystem.PlMailThemeChoice
import de.plmail.jmap.methods.AiJob
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * "Help me write" (#184): the tasks, a model still writing, and a finished rewrite waiting for
 * Replace. The answers are written into the state; there is no model here.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-normal-long-notround-any-420dpi")
class WritingHelpScreenshotTest {

    @get:Rule val compose = createComposeRule()

    private val tasks = listOf("reply", "shorten", "formal", "proofread")

    @Test
    fun choosing() {
        capture("compose-ai-tasks", WritingHelp(note = "Keep it short."))
    }

    @Test
    fun writing() {
        capture(
            "compose-ai-writing",
            WritingHelp(
                task = "reply",
                status = AiJob.GENERATING,
                text = "Hi Anna,\n\nthanks, the invoice",
            ),
        )
    }

    @Test
    fun rewritten() {
        capture(
            "compose-ai-done",
            WritingHelp(
                task = "shorten",
                status = AiJob.DONE,
                text = "Hi Anna,\n\nthe signed invoice is attached.\n\nBen",
            ),
        )
    }

    @Test
    fun nothingToWorkFrom() {
        capture(
            "compose-ai-failed",
            WritingHelp(task = "proofread", status = AiJob.FAILED, error = "empty"),
        )
    }

    private fun capture(name: String, help: WritingHelp) {
        val scheme = mutableStateOf(PlMailThemeChoice.LIGHT)

        compose.setContent {
            PlMailTheme(theme = scheme.value) {
                Surface(modifier = Modifier.width(411.dp)) {
                    WritingHelpContent(
                        help = help,
                        tasks = tasks,
                        onTask = {},
                        onNote = {},
                        onStop = {},
                        onAccept = {},
                        onDiscard = {},
                    )
                }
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
