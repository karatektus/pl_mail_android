package de.plmail.core.data

import de.plmail.jmap.contacts.AddressBook
import de.plmail.jmap.contacts.AddressBookRights
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** #267: where a new contact may go. */
class ContactBookTest {

    private fun book(id: String, isDefault: Boolean = false, mayWrite: Boolean = true) =
        AddressBook(
            id = id,
            name = id,
            isDefault = isDefault,
            myRights = AddressBookRights(mayWrite = mayWrite),
        )

    private fun books(vararg books: AddressBook) = ContactBook(books.toList(), emptyList())

    @Test
    fun `plMail's own book is offered only while it is the default`() {
        val open = books(book("nextcloud"), book(ContactBook.LOCAL_BOOK, isDefault = true))
        val syncedOnly = books(book(ContactBook.LOCAL_BOOK), book("nextcloud", isDefault = true))

        assertEquals(listOf("plmail", "nextcloud"), open.writable.map { it.id })
        assertEquals(listOf("nextcloud"), syncedOnly.writable.map { it.id })
        assertFalse(syncedOnly.needsSyncedBook)
    }

    @Test
    fun `with nowhere to put a contact it says so`() {
        val none = books(book(ContactBook.LOCAL_BOOK), book("shared", mayWrite = false))

        assertTrue(none.writable.isEmpty())
        assertTrue(none.needsSyncedBook)
    }
}
