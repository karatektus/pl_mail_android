package de.plmail.feature.settings

import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.jmap.methods.SettingOption
import de.plmail.jmap.methods.UserSetting
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What each kind of row sends (#234). The value goes as it was put: the server is the judge. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CatalogueRowTest {

    @get:Rule val compose = createComposeRule()

    private val sent = mutableListOf<JsonElement>()

    private fun draw(setting: UserSetting) = compose.setContent {
        PlMailTheme {
            Surface {
                CatalogueRow(
                    setting,
                    CatalogueActions(emptyMap(), { _, value -> sent += value }, { null }, {}),
                )
            }
        }
    }

    @Test
    fun `none of the choices is a choice where the server allows it`() {
        draw(
            UserSetting(
                id = "clock",
                type = UserSetting.CHOICE,
                label = "Clock",
                value = JsonPrimitive("24"),
                nullable = true,
                nullLabel = "Follow your language",
                options = listOf(SettingOption(JsonPrimitive("24"), "24-hour")),
            )
        )

        compose.onNodeWithText("24-hour").performClick()
        compose.onNodeWithText("Follow your language").performClick()

        assertEquals(listOf<JsonElement>(JsonNull), sent)
    }

    @Test
    fun `a long list is searched`() {
        val zones = listOf("Europe/Berlin", "America/New_York") + List(20) { "Etc/GMT+$it" }
        draw(
            UserSetting(
                id = "timeZone",
                type = UserSetting.CHOICE,
                label = "Time zone",
                value = JsonPrimitive("Europe/Berlin"),
                options = zones.map { SettingOption(JsonPrimitive(it), it) },
            )
        )

        compose.onNodeWithText("Europe/Berlin").performClick()
        compose.onNodeWithText("Search").performTextInput("new york")
        compose.onNodeWithText("America/New_York").performClick()

        assertEquals(listOf<JsonElement>(JsonPrimitive("America/New_York")), sent)
    }

    @Test
    fun `never is a switch, and off it a number is sent again`() {
        val pins =
            UserSetting(
                id = "pinDurationDays",
                type = UserSetting.NUMBER,
                label = "Pins last",
                value = JsonNull,
                default = JsonPrimitive(30),
                nullable = true,
                nullLabel = "Forever",
                min = 1.0,
                max = 3650.0,
                step = 1.0,
            )
        draw(pins)

        compose.onNodeWithText("Pins last").assertIsDisplayed()
        compose.onNodeWithContentDescription("Pins last: more").assertDoesNotExist()
        compose.onNodeWithContentDescription("Forever").performClick()

        assertEquals(listOf<JsonElement>(JsonPrimitive(30L)), sent)
    }

    @Test
    fun `a number is stepped and typed, and what is out of range is the server's to refuse`() {
        draw(
            UserSetting(
                id = "n",
                type = UserSetting.NUMBER,
                label = "Seconds",
                value = JsonPrimitive(5),
                min = 0.0,
                max = 300.0,
                step = 1.0,
            )
        )

        compose.onNodeWithContentDescription("Seconds: more").performClick()
        compose.onNodeWithText("5").performTextReplacement("900")
        compose.onNodeWithText("Save").performClick()

        assertEquals(listOf<JsonElement>(JsonPrimitive(6L), JsonPrimitive(900L)), sent)
    }

    @Test
    fun `a kind this app does not know is a link`() {
        draw(UserSetting(id = "x", type = "hologram", label = "Hologram", url = "https://x"))

        compose.onNodeWithText("Web").assertIsDisplayed()
    }

    @Test
    fun `fractions stay on their step`() {
        val alpha =
            UserSetting(id = "a", min = 0.15, max = 1.0, step = 0.01, type = UserSetting.NUMBER)

        assertEquals("0.57", alpha.number(0.5700000002).content)
        assertEquals("1", alpha.number(1.0).content)
    }

    @Test
    fun `the app's own editors open for the links they cover`() {
        var opened = ""
        val links =
            SettingsLinks(
                appearance = {},
                gestures = { opened = "gestures" },
                notifications = {},
                accounts = {},
                push = {},
                encryption = {},
                diagnostics = {},
                templates = null,
            )

        links.editorFor(
            UserSetting(id = "swipeLeft", card = "card-swipe-actions", type = UserSetting.CHOICE)
        )!!()
        assertEquals("gestures", opened)
        assertNotNull(links.editorFor(UserSetting(id = "accounts", screen = "accounts")))
        assertNull(links.editorFor(UserSetting(id = "templates", screen = "templates")))
        assertNull(links.editorFor(UserSetting(id = "labels", screen = "labels")))
    }
}
