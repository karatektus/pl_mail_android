package de.plmail.jmap.methods

import de.plmail.jmap.Fixture
import de.plmail.jmap.contacts.CardAddress
import de.plmail.jmap.contacts.ContactCard
import de.plmail.jmap.contacts.ContactLabel
import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.Capability
import de.plmail.jmap.protocol.ContactId
import de.plmail.jmap.protocol.MethodHandle
import de.plmail.jmap.protocol.MethodResults
import de.plmail.jmap.protocol.Session
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/**
 * Contacts on the wire (#117), against bodies captured from a v0.5.0 test stack on 2026-12-02 with
 * the demo seed (`app:test:seed-demo`): nine contacts in plMail's own book.
 */
class ContactCardMethodsTest {

    private val account = AccountId("1")

    private fun results(fixture: String) =
        MethodResults.decode(Fixture.read(fixture).encodeToByteArray(), status = 200)

    private fun cards(): List<ContactCard> =
        results("contactcard-list.json")
            .result(MethodHandle(ContactCardGet(account, emptyList()), "c2"))
            .list

    @Test
    fun `the session names the one account the cards are served from`() {
        val session = Fixture.decode<Session>("session-contacts.json")

        assertEquals(AccountId("1"), session.primaryContactCardsAccount)
        assertNull(Fixture.decode<Session>("session.json").primaryContactCardsAccount)
        assertEquals(
            listOf(Capability.CORE, Capability.IETF_CONTACTS, Capability.CONTACTS),
            Capability.USING_CONTACT_CARDS,
        )
    }

    @Test
    fun `plMail's own book is the default and takes writes`() {
        val books =
            results("contactcard-list.json")
                .result(MethodHandle(AddressBookGet(account), "c0"))
                .list

        val own = books.single()
        assertEquals("plmail", own.id)
        assertEquals("plMail (e2e@plmail.test)", own.name)
        assertTrue(own.isDefault)
        assertTrue(own.mayWrite)
    }

    @Test
    fun `the query names every card by id`() {
        val query =
            results("contactcard-list.json").result(MethodHandle(ContactCardQuery(account), "c1"))

        assertEquals((1..9).map { ContactId("$it") }, query.ids)
        assertEquals(9, query.total)
    }

    @Test
    fun `a card reads as the web shows the contact`() {
        val priya = cards().single { it.id == ContactId("1") }

        assertEquals("Priya Raman", priya.displayName)
        assertEquals("Priya", priya.givenName)
        assertEquals("Raman", priya.surname)
        assertEquals("plmail", priya.addressBookId)
        assertEquals("Raman Innenausbau", priya.company)
        assertEquals("Project manager", priya.jobTitle)
        assertEquals("1986-03-14", priya.birthday)
        assertEquals(listOf("Work"), priya.keywords)
        assertEquals("Prefers a call before anything is ordered.", priya.notes)
        assertEquals("PR", priya.initials)

        assertEquals(ContactLabel.WORK, priya.emails.single().label)
        // pref 1 first: the mobile number, then the work line.
        assertEquals(
            listOf("+4915228895456" to ContactLabel.MOBILE, "+493023125010" to ContactLabel.WORK),
            priya.phones.map { it.number to it.label },
        )
        assertNull(priya.photo, "the list asks for no media")
    }

    @Test
    fun `an address reads its components into the web's fields`() {
        val mum = cards().single { it.id == ContactId("2") }
        val address = mum.addresses.single()

        assertEquals("Mum", mum.displayName)
        assertFalse(address.isEmpty)
        assertTrue(address.oneLine().isNotBlank())
        assertEquals(
            address,
            CardAddress(
                address.label,
                address.street,
                address.locality,
                address.region,
                address.postcode,
                address.country,
            ),
        )
        assertNotNull(address.locality)
    }

    @Test
    fun `search matches names, addresses, organisations, tags and digits of a number`() {
        val all = cards()

        assertEquals(
            listOf("Priya Raman"),
            all.filter { it.matches("raman") }.map { it.displayName },
        )
        assertTrue(all.single { it.id == ContactId("1") }.matches("priya.raman@"))
        assertTrue(all.single { it.id == ContactId("1") }.matches("innenausbau"))
        assertTrue(all.single { it.id == ContactId("1") }.matches("8895 456"))
        assertFalse(
            all.single { it.id == ContactId("1") }.matches("12"),
            "too few digits to mean a number",
        )
        assertTrue(all.single { it.id == ContactId("1") }.hasAddress(" Priya.Raman@Example.com "))
    }

    @Test
    fun `a create answers with the new id, and a card in no book is refused`() {
        val set =
            results("contactcard-set-create.json")
                .result(MethodHandle(ContactCardSet(account), "c0"))

        assertEquals(ContactId("10"), set.created["new"]?.id)
        val refusal = assertNotNull(set.refusal)
        assertEquals("invalidProperties", refusal.type)
        assertEquals(listOf("addressBookIds"), refusal.properties)
    }

    @Test
    fun `the photo comes as a data URI, and an unknown id is notFound`() {
        val got =
            results("contactcard-get-photo.json")
                .result(MethodHandle(ContactCardGet(account, emptyList()), "c0"))

        val photo = assertNotNull(got.list.single().photo)
        assertEquals("image/png", photo.mediaType)
        assertEquals(0x89.toByte(), photo.bytes.first())
        assertEquals(listOf(ContactId("404")), got.notFound)
    }

    @Test
    fun `an update and a destroy say which ids they touched`() {
        val updated =
            results("contactcard-set-update.json")
                .result(MethodHandle(ContactCardSet(account), "c0"))
        assertNull(updated.refusal)

        val destroyed =
            results("contactcard-set-destroy.json")
                .result(MethodHandle(ContactCardSet(account), "c0"))
        assertEquals(listOf("13"), destroyed.destroyed)
        assertEquals("notFound", destroyed.refusal?.type)
    }

    @Test
    fun `set sends ids as strings and leaves out what it does not do`() {
        val arguments = ContactCardSet(account, destroy = listOf(ContactId("7"))).arguments()

        assertEquals(setOf("accountId", "destroy"), arguments.keys)
        assertEquals("7", arguments["destroy"]!!.jsonArray.single().jsonPrimitive.content)
    }

    @Test
    fun `duplicates, merge and undo decode`() {
        val pair =
            results("contact-duplicates.json")
                .result(MethodHandle(ContactDuplicates(account), "c0"))
                .pairs
                .single()
        assertEquals(listOf(ContactId("1"), ContactId("10")), pair.ids)
        assertEquals(100, pair.confidence)
        assertEquals(listOf("same email address"), pair.reasons)
        assertTrue(pair.autoMergeable)

        val merge = ContactMerge(account, ContactId("1"), listOf(ContactId("10")))
        val merged = results("contact-merge.json")
        assertEquals("1", merged.result(MethodHandle(merge, "c0")).mergeRecordId)
        assertEquals(
            listOf(ContactId("10")),
            merged.result(MethodHandle(ContactCardGet(account, emptyList()), "c1")).notFound,
            "the merged contact is gone",
        )

        // An undo brings the merged contact back under a new id (12), not 10.
        val undone = results("contact-merge-undo.json")
        undone.result(MethodHandle(ContactMergeUndo(account, "1"), "c0"))
        val ids = undone.result(MethodHandle(ContactCardQuery(account), "c1")).ids
        assertTrue(ContactId("12") in ids)
        assertFalse(ContactId("10") in ids)
    }

    @Test
    fun `reference mail lists the messages with a contact, newest first`() {
        val list =
            results("contact-reference-emails.json")
                .result(MethodHandle(ContactReferenceEmails(account, ContactId("1")), "c0"))
                .list

        assertEquals(5, list.size)
        assertEquals("Bookshelf dimensions", list.first().subject)
        assertEquals("priya.raman@example.com", list.first().from?.email)
        assertEquals(list.mapNotNull { it.date }.sortedDescending(), list.mapNotNull { it.date })
    }
}
