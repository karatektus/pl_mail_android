package de.plmail.feature.search

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import de.plmail.core.designsystem.PlMailDivider
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.core.designsystem.PlMailThemeChoice
import de.plmail.jmap.mail.EmailAddress
import de.plmail.jmap.search.SearchQuery
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The search screen's three non-result states (#205): nothing typed, a query being typed, and the
 * chip row reading back a typed query. The results are the list's own row, which `:core:ui`'s
 * screenshots already cover.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-normal-long-notround-any-420dpi")
class SearchScreenshotTest {

    @get:Rule val compose = createComposeRule()

    private val recent = listOf("invoice", "from:hosting has:attachment", "Webhosting offer")

    @Test
    fun nothingTyped() {
        capture("search-recent") {
            Chips(SearchQuery())
            RecentSearches(recent = recent, onChoose = {}, onForget = {}, onClearAll = {})
        }
    }

    @Test
    fun typing() {
        capture("search-typing") {
            Chips(SearchQuery.parse("hosting"))
            Suggestions(
                query = "hosting",
                people =
                    listOf(
                        EmailAddress("Hosting Billing", "billing@hosting.example"),
                        EmailAddress(null, "support@hosting.example"),
                    ),
                recent = listOf("from:hosting has:attachment"),
                onSearch = {},
                onPerson = {},
                onRecent = {},
                onEditRecent = {},
            )
        }
    }

    @Test
    fun chipsReadBackATypedQuery() {
        capture("search-chips-active", height = 72) {
            Chips(SearchQuery.parse("invoice is:unread from:anna in:sent to:ben"))
        }
    }

    @Composable
    private fun Chips(query: SearchQuery) {
        FilterChipRow(
            query = query,
            onTap = {},
            onRemove = {},
            onRemoveOperator = {},
            onDate = {},
            onFolder = {},
        )
        PlMailDivider()
    }

    private fun capture(name: String, height: Int = 480, content: @Composable () -> Unit) {
        val scheme = mutableStateOf(PlMailThemeChoice.LIGHT)

        compose.setContent {
            PlMailTheme(theme = scheme.value) {
                Surface(modifier = Modifier.width(411.dp).height(height.dp)) {
                    Column { content() }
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
