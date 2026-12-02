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
}
