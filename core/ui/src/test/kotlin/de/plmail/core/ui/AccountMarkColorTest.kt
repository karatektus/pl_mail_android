package de.plmail.core.ui

import androidx.compose.ui.graphics.Color
import de.plmail.core.database.AccountEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * #132: the corner mark on a merged list's rows is the colour the user gave the account on the web,
 * in the shade for the theme in use, and the hash only where the server says nothing.
 */
class AccountMarkColorTest {

    private val account =
        AccountEntity(uid = "a", serverId = "s", accountId = "1", name = "someone@example.com")

    @Test
    fun `each theme gets its own shade`() {
        val coloured = account.copy(color = "#c2410c", darkColor = "#fb923c")

        assertEquals(Color(0xFFC2410C), coloured.markColor(isDark = false))
        assertEquals(Color(0xFFFB923C), coloured.markColor(isDark = true))
    }

    @Test
    fun `a dark theme without a dark shade uses the one there is`() {
        assertEquals(
            Color(0xFF123456),
            account.copy(color = "#123456").markColor(isDark = true),
        )
    }

    @Test
    fun `no colour, or a broken one, leaves the row to the seeded colour`() {
        assertNull(account.markColor(isDark = false))
        assertNull(account.copy(color = "orange").markColor(isDark = false))
        assertNull(account.copy(color = "#12345g").markColor(isDark = false))
    }
}
