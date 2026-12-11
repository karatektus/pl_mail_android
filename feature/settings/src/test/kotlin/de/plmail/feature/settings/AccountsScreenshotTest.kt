package de.plmail.feature.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import de.plmail.core.data.AccountSummary
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.core.designsystem.PlMailThemeChoice
import de.plmail.core.ui.testing.assertEveryControlIsReachable
import de.plmail.jmap.protocol.SharedMailboxCapability
import de.plmail.jmap.protocol.SyncWindow
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The accounts list, its sort mode and one account's page (#218), in both schemes.
 *
 * The accounts cover every line a row can show: still fetching, complete, needing attention, muted,
 * and nothing on the phone yet. "Now" is fixed, because the bars are drawn against it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-normal-long-notround-any-420dpi")
class AccountsScreenshotTest {

    @get:Rule val compose = createComposeRule()

    private val now = at("2026-12-10")

    private fun account(
        name: String,
        color: String?,
        dark: String?,
        messages: Int,
        phoneFrom: String?,
        serverFrom: String?,
        pending: Boolean = false,
        attention: String? = null,
        notifying: Boolean = true,
        shared: SharedMailboxCapability? = null,
    ) =
        AccountSummary(
            accountKey = name,
            accountId = name,
            name = name,
            server = "https://mail.example.org",
            lastSyncedAt = null,
            lastError = null,
            isNotifying = notifying,
            cachedMessages = messages,
            oldestCachedAt = phoneFrom?.let(::at),
            serverWindow =
                SyncWindow(
                    backfillPending = pending,
                    needsAttention = attention != null,
                    attentionKind = attention,
                ),
            color = color,
            darkColor = dark,
            serverOldestAt = serverFrom?.let(::at),
            shared = shared,
        )

    private val accounts =
        listOf(
            account(
                "anna@outlook.example",
                "#2f5fb3",
                "#7aa7f0",
                34,
                "2026-07-25",
                "2019-02-01",
                pending = true,
            ),
            account(
                "anna@example.org",
                "#0b6b57",
                "#63c495",
                506,
                "2016-04-18",
                "2009-05-01",
                pending = true,
            ),
            account(
                "anna.private@example.net",
                "#b4611a",
                "#f0a35e",
                545,
                "2013-04-19",
                "2013-04-19",
            ),
            account(
                "anna@fastmail.example",
                "#1f7c78",
                "#8fd3d0",
                120,
                "2024-01-10",
                "2015-06-01",
                attention = "account_reconnect",
            ),
            account(
                "contact@example.org",
                "#8a7414",
                "#e6d27a",
                88,
                "2022-03-01",
                "2018-01-01",
                notifying = false,
            ),
            account("new@example.org", null, null, 0, null, null),
        )

    /**
     * Mailboxes shared with the person (#225): an organisation mailbox they manage, one they do
     * not, and a colleague's, the last two broken. Only the one they manage offers a repair; the
     * others say who has to.
     */
    private val shared =
        listOf(
            accounts[1],
            account(
                "info@example.org",
                "#6d28d9",
                "#c4b5fd",
                1200,
                "2025-01-10",
                "2020-03-01",
                attention = "account_reconnect",
                shared = SharedMailboxCapability(isOrganisation = true, manage = true),
            ),
            account(
                "support@example.org",
                "#be123c",
                "#fda4af",
                900,
                "2025-06-01",
                "2021-01-01",
                attention = "account_reconnect",
                shared = SharedMailboxCapability(isOrganisation = true, mail = "read"),
            ),
            account(
                "ada@example.org",
                "#0e7490",
                "#67e8f9",
                300,
                "2024-02-01",
                "2017-01-01",
                attention = "account_reconnect",
                shared =
                    SharedMailboxCapability(
                        owner =
                            SharedMailboxCapability.Owner("7", "Ada Lovelace", "ada@example.org"),
                        mail = "organize",
                    ),
            ),
            account(
                "sales@example.org",
                "#4d7c0f",
                "#bef264",
                40,
                "2026-01-01",
                "2026-01-01",
                shared = SharedMailboxCapability(isOrganisation = true, mail = "organize"),
            ),
        )

    @Test fun list() = capture("accounts-list") { page(sorting = false) }

    @Test
    fun sharedList() =
        capture("accounts-shared") {
            AccountsListPage(
                accounts = shared,
                sorting = false,
                now = now,
                onSorting = {},
                onOpen = {},
                onMove = { _, _ -> },
                openWeb = {},
                onBack = {},
            )
        }

    /** #226: an own mailbox the person may share gets a second row under On the web. */
    @Test
    fun shareablePage() =
        capture("accounts-page-shareable") {
            AccountPage(
                account = accounts[2].copy(shareable = true),
                isDefault = false,
                now = now,
                onNotifying = {},
                onAddresses = {},
                openWeb = {},
                onBack = {},
            )
        }

    @Test
    fun organisationPage() =
        capture("accounts-page-organisation") {
            AccountPage(
                account = shared[2],
                isDefault = false,
                now = now,
                onNotifying = {},
                onAddresses = {},
                openWeb = {},
                onBack = {},
            )
        }

    @Test fun sorting() = capture("accounts-sorting") { page(sorting = true) }

    @Test
    fun account() =
        capture("accounts-page") {
            AccountPage(
                account = accounts[1],
                isDefault = false,
                now = now,
                onNotifying = {},
                onAddresses = {},
                openWeb = {},
                onBack = {},
            )
        }

    @Test
    fun everyControlIsReachable() {
        var density: Density? = null
        compose.setContent {
            density = LocalDensity.current
            PlMailTheme { Surface { page(sorting = false) } }
        }
        compose.onRoot().assertEveryControlIsReachable(density!!, rowsMayBe = null)
    }

    @Test
    fun `the bar fills from today back to the phone's oldest message`() {
        assertEquals(0.5f, reachFraction(at("2016-12-10"), at("2006-12-10"), now), 0.01f)
        assertEquals(1f, reachFraction(at("2001-01-01"), at("2006-12-10"), now))
        assertEquals(0f, reachFraction(null, at("2006-12-10"), now))
    }

    @Composable
    private fun page(sorting: Boolean) =
        AccountsListPage(
            accounts = accounts,
            sorting = sorting,
            now = now,
            onSorting = {},
            onOpen = {},
            onMove = { _, _ -> },
            openWeb = {},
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

    private fun at(day: String): Long = Instant.parse("${day}T12:00:00Z").toEpochMilli()
}
