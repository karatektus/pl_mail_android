package de.plmail.feature.contacts

import de.plmail.jmap.contacts.CardEmail
import de.plmail.jmap.contacts.ContactDraft
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

/** The editor's names (#117): a display name that follows the two parts until it is typed over. */
class ContactNamesTest {

    @Test
    fun `the display name follows the first and last name`() {
        val draft = ContactDraft().withName("Ada", "").withName("Ada", "Lovelace")

        assertEquals("Ada Lovelace", draft.displayName)
    }

    @Test
    fun `a display name of their own stays`() {
        val draft =
            ContactDraft(displayName = "Countess Lovelace", givenName = "Ada", surname = "King")
                .withName("Ada", "Lovelace")

        assertEquals("Countess Lovelace", draft.displayName)
    }

    @Test
    fun `a sender becomes a new contact with their name split and their address`() {
        val draft = prefilled("Ada Augusta Lovelace", "ada@example.org")

        assertEquals("Ada Augusta", draft.givenName)
        assertEquals("Lovelace", draft.surname)
        assertEquals("Ada Augusta Lovelace", draft.displayName)
        assertEquals(listOf(CardEmail("ada@example.org")), draft.emails)
    }

    @Test
    fun `a name that is really an address is no name`() {
        val draft = prefilled("ada@example.org", "ada@example.org")

        assertEquals("", draft.displayName)
        assertEquals(listOf(CardEmail("ada@example.org")), draft.emails)
    }

    @Test
    fun `the parts follow the name while nobody has typed one`() {
        val draft = ContactDraft().withDisplayName("Ada").withDisplayName("Ada Lovelace")

        assertEquals("Ada", draft.givenName)
        assertEquals("Lovelace", draft.surname)
    }

    @Test
    fun `parts that are not the name's split stop following it`() {
        // "King Lovelace" is one surname; the name split would make "King" a first name.
        val draft =
            ContactDraft().withName("Ada", "King Lovelace").withDisplayName("Countess Lovelace")

        assertEquals("Ada", draft.givenName, "kept")
        assertEquals("King Lovelace", draft.surname, "kept")
        assertEquals("Countess Lovelace", draft.displayName)
    }

    @Test
    fun `a date is typed as day, month and year`() {
        assertEquals("1986-03-04", joinDate("1986", "3", "4"))
        assertEquals("--12-24", joinDate("", "12", "24"))
        assertEquals("", joinDate("", "", ""))
        assertEquals(Triple("1986", "3", "4"), dateParts("1986-03-04"))
        assertEquals(Triple("", "12", "24"), dateParts("--12-24"))
    }
}
