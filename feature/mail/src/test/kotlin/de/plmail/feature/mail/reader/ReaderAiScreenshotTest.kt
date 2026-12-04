package de.plmail.feature.mail.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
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
 * The reader's AI (#184) in the web's look: the summary above the conversation and a message's
 * translation behind its switch. The model is not here; the answers are written into the state.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-normal-long-notround-any-420dpi")
class ReaderAiScreenshotTest {

    @get:Rule val compose = createComposeRule()

    private val summary =
        AiAnswer(
            status = AiJob.DONE,
            text = "Anna needs the signed invoice by Friday. Ben offered to send it today.",
            result = mapOf("partial" to "false"),
        )

    @Test
    fun summaryOffered() {
        capture("reader-ai-summary-offered") {
            ConversationSummary(summary = null, isFullRun = false, onSummarise = {}, onStop = {})
        }
    }

    @Test
    fun summaryRunning() {
        capture("reader-ai-summary-running") {
            ConversationSummary(
                summary = AiAnswer(status = AiJob.GENERATING, text = "Anna needs the signed"),
                isFullRun = false,
                onSummarise = {},
                onStop = {},
            )
        }
    }

    @Test
    fun summaryDone() {
        capture("reader-ai-summary") {
            ConversationSummary(summary = summary, isFullRun = false, onSummarise = {}, onStop = {})
        }
    }

    @Test
    fun translation() {
        capture("reader-ai-translation") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TranslationSwitch(
                    showingTranslation = true,
                    sourceLabel = "English",
                    targetLabel = "Deutsch",
                    onOriginal = {},
                    onTranslation = {},
                )
                TranslationSheet(
                    answer =
                        AiAnswer(
                            status = AiJob.DONE,
                            text =
                                "Hallo Anna,\n\nanbei die unterschriebene Rechnung.\n\nViele Grüße\nBen",
                            result = mapOf("fromLabel" to "English"),
                        ),
                    targetLabel = "Deutsch",
                    onRetry = {},
                )
            }
        }
    }

    @Test
    fun translationFailed() {
        capture("reader-ai-translation-failed") {
            TranslationSheet(
                answer = AiAnswer.failed("timeout"),
                targetLabel = "Deutsch",
                onRetry = {},
            )
        }
    }

    /**
     * Both schemes in one composition; the test rule holds infinite animations, so the dots too.
     */
    private fun capture(name: String, content: @Composable () -> Unit) {
        val scheme = mutableStateOf(PlMailThemeChoice.LIGHT)

        compose.setContent {
            PlMailTheme(theme = scheme.value) {
                Surface(modifier = Modifier.width(411.dp)) {
                    Column(modifier = Modifier.padding(16.dp)) { content() }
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
