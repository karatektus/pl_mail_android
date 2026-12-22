package de.plmail.feature.widget

import android.content.Context
import android.content.Intent
import androidx.compose.ui.unit.DpSize
import androidx.glance.appwidget.testing.unit.hasStartActivityClickAction
import androidx.glance.appwidget.testing.unit.runGlanceAppWidgetUnitTest
import androidx.glance.testing.unit.hasContentDescription
import androidx.glance.testing.unit.hasText
import androidx.test.core.app.ApplicationProvider
import de.plmail.core.data.MailCategory
import de.plmail.core.data.MailTab
import de.plmail.core.data.MailView
import de.plmail.core.data.WidgetMail
import de.plmail.core.data.WidgetPlace
import de.plmail.core.database.ThreadEntity
import kotlin.test.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the widget says at each size (#244). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WidgetContentTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private val destinations =
        object : WidgetDestinations {
            override fun mail() = Intent("mail")

            override fun compose() = Intent("compose")

            override fun list(key: String) = Intent("list/$key")

            override fun choose(appWidgetId: Int) = Intent("choose/$appWidgetId")

            override fun conversation(accountKey: String, threadId: String) =
                Intent("$accountKey/$threadId")
        }

    private val inbox = WidgetPlace(MailView.START, name = null, role = "inbox", unread = 14)

    private val row =
        ThreadEntity(
            uid = "a/1",
            accountKey = "a",
            threadId = "1",
            subject = "Dinner",
            participantsSummary = "Lea Kim",
            snippet = "Shall we say eight?",
            isUnread = true,
        )

    private fun draw(mail: WidgetMail?, size: DpSize, check: (has: (String) -> Boolean) -> Unit) =
        runGlanceAppWidgetUnitTest {
            setContext(context)
            setAppWidgetSize(size)
            provideComposable { WidgetContent(mail, destinations, 7) }
            check { text -> runCatching { onNode(hasText(text)).assertExists() }.isSuccess }
        }

    @Test
    fun `a tall widget shows the whole row under its list and count`() =
        draw(WidgetMail(inbox, listOf(row)), MailWidget.TALL) { has ->
            assertEquals(
                listOf(true, true, true, true, true, true),
                listOf("Inbox", "14", "LK", "Lea Kim", "Dinner", "Shall we say eight?").map(has),
            )
        }

    @Test
    fun `a short one leaves the snippet out, a narrow one the letters too`() {
        draw(WidgetMail(inbox, listOf(row)), MailWidget.SHORT) { has ->
            assertEquals(listOf(true, false), listOf("LK", "Shall we").map(has))
        }
        draw(WidgetMail(inbox, listOf(row)), MailWidget.NARROW) { has ->
            assertEquals(listOf(true, false), listOf("Dinner", "LK").map(has))
        }
    }

    @Test
    fun `unread is said as well as drawn`() = runGlanceAppWidgetUnitTest {
        setContext(context)
        setAppWidgetSize(MailWidget.TALL)
        provideComposable { WidgetContent(WidgetMail(inbox, listOf(row)), destinations, 7) }

        onNode(hasContentDescription("Unread, Lea Kim, Dinner")).assertExists()
    }

    @Test
    fun `an empty list and a phone without a server say so`() {
        draw(WidgetMail(inbox.copy(unread = 0), emptyList()), MailWidget.TALL) { has ->
            assertEquals(listOf(true, true), listOf("Inbox", "Nothing here").map(has))
        }
        draw(null, MailWidget.TALL) { has ->
            assertEquals(true, has("Tap to connect plMail to your server"))
        }
    }

    @Test
    fun `a list is called what the drawer calls it`() {
        val named = inbox.copy(name = "Work")

        val social = MailTab("social", builtIn = MailCategory.SOCIAL)
        val scoped = MailView.Category(MailCategory.SOCIAL, "12")

        assertEquals("Work", named.title(context))
        assertEquals("Social", inbox.copy(tab = social).title(context))
        assertEquals("Work · Social", named.copy(tab = social, view = scoped).title(context))
        assertEquals("Other", inbox.copy(isOther = true).title(context))
        assertEquals("Sent", named.copy(name = "Sent Items", role = "sent").title(context))
        assertEquals("Family/Kita", named.copy(name = "Family/Kita", role = null).title(context))
    }

    @Test
    fun `the list's name opens it, and what follows the name opens the choice`() =
        runGlanceAppWidgetUnitTest {
            setContext(context)
            setAppWidgetSize(MailWidget.TALL)
            provideComposable { WidgetContent(WidgetMail(inbox, listOf(row)), destinations, 7) }

            onNode(hasStartActivityClickAction(Intent("list/${inbox.key}"))).assertExists()
            onNode(hasStartActivityClickAction(Intent("choose/7"))).assertExists()
        }

    @Test
    fun `initials are of the first two words that have a letter`() {
        assertEquals("LK", initials("Lea Kim"))
        assertEquals("KL", initials("\"Kim, Lea\""))
        assertEquals("S", initials("support@example.org"))
        assertEquals("?", initials("--"))
    }
}
