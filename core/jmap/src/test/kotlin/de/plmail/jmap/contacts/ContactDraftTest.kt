package de.plmail.jmap.contacts

import de.plmail.jmap.Fixture
import de.plmail.jmap.methods.ContactCardGet
import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.ContactId
import de.plmail.jmap.protocol.MethodHandle
import de.plmail.jmap.protocol.MethodResults
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** What the editor sends (#117): only what changed, and every field the web has, both ways. */
class ContactDraftTest {

    private fun card(id: String): ContactCard =
        MethodResults.decode(Fixture.read("contactcard-list.json").encodeToByteArray(), 200)
            .result(MethodHandle(ContactCardGet(AccountId("1"), emptyList()), "c2"))
            .list
            .single { it.id == ContactId(id) }

    private fun created(draft: ContactDraft) =
        ContactCard(JsonObject(draft.toCreate("plmail") + ("id" to JsonPrimitive("x"))))

    @Test
    fun `a card opened and saved unchanged sends nothing`() {
        for (id in (1..9).map(Int::toString)) {
            val card = card(id)
            assertEquals(JsonObject(emptyMap()), ContactDraft.of(card).toUpdate(card), "card $id")
        }
    }

    @Test
    fun `a changed note sends the notes and nothing else`() {
        val priya = card("1")
        val patch = ContactDraft.of(priya).copy(notes = "Call first").toUpdate(priya)

        assertEquals(setOf("notes"), patch.keys)
        assertEquals(
            "Call first",
            patch["notes"]!!.jsonObject["n"]!!.jsonObject.text("note"),
        )
    }

    @Test
    fun `an emptied field is sent as null`() {
        val priya = card("1")
        val patch = ContactDraft.of(priya).copy(company = "", jobTitle = "").toUpdate(priya)

        assertEquals<Map<String, Any>>(
            mapOf("organizations" to JsonNull, "titles" to JsonNull),
            patch,
        )
    }

    @Test
    fun `every part of a name and its spellings make the round trip`() {
        val raw = buildJsonObject {
            put("id", "5")
            putJsonObject("name") {
                put(
                    "components",
                    buildJsonArray {
                        add(component("title", "Dr."))
                        add(component("given", "Ada", phonetic = "A-da"))
                        add(component("given2", "King"))
                        add(component("surname", "Lovelace", phonetic = "Lav-lace"))
                        add(component("credential", "FRS"))
                    },
                )
                put("full", "Dr. Ada King Lovelace")
            }
        }
        val card = ContactCard(raw)
        val draft = ContactDraft.of(card)

        assertEquals("Dr.", draft.namePrefix)
        assertEquals("King", draft.middleName)
        assertEquals("FRS", draft.nameSuffix)
        assertEquals("Lav-lace", draft.phoneticSurname)
        assertEquals(JsonObject(emptyMap()), draft.toUpdate(card))

        val patch = draft.copy(surname = "Byron", phoneticSurname = "").toUpdate(card)
        val components = patch["name"]!!.jsonObject["components"]!!.jsonArray.map { it.jsonObject }

        assertEquals(setOf("name"), patch.keys)
        assertEquals(
            listOf(
                "title" to "Dr.",
                "given" to "Ada",
                "given2" to "King",
                "surname" to "Byron",
                "credential" to "FRS",
            ),
            components.map { it.text("kind") to it.text("value") },
        )
        assertEquals("A-da", components[1].text("phonetic"))
        assertNull(components[3].text("phonetic"))
    }

    @Test
    fun `dates, links, messengers, relations and plMail's own fields make the round trip`() {
        val draft =
            ContactDraft(
                displayName = "Dora Bee",
                birthday = "1990-01-02",
                dates = listOf(CardDate("2020-06-01", DateLabel.ANNIVERSARY), CardDate("--03-04")),
                links = listOf(CardLink("https://bee.example", ContactLabel.WORK)),
                ims = listOf(CardIm("matrix", "@dora:bee.example", ContactLabel.HOME)),
                related = listOf(CardRelation("Max Bee", "spouse")),
                officeLocation = "Room 4",
                phoneticCompany = "Bii",
                customFields = listOf(CustomField("Shoe size", "44")),
            )
        val card = created(draft)

        assertEquals(draft, ContactDraft.of(card))
        assertEquals("Room 4", card.officeLocation)
        assertEquals(listOf(CustomField("Shoe size", "44")), card.customFields)
        assertEquals(JsonObject(emptyMap()), ContactDraft.of(card).toUpdate(card))

        val cleared = ContactDraft.of(card).copy(officeLocation = "", customFields = emptyList())
        assertEquals<Map<String, Any>>(
            mapOf(ContactCard.OFFICE_LOCATION to JsonNull, ContactCard.CUSTOM_FIELDS to JsonNull),
            cleared.toUpdate(card),
        )
    }

    @Test
    fun `a new card names its book and labels its entries as plMail reads them`() {
        val draft =
            ContactDraft(
                displayName = "Dora Bee",
                emails = listOf(CardEmail("dora@example.test", ContactLabel.WORK)),
                phones =
                    listOf(
                        CardPhone("+49 89 1", ContactLabel.MOBILE),
                        CardPhone("", ContactLabel.HOME),
                    ),
                addresses = listOf(CardAddress(ContactLabel.HOME, locality = "Bern")),
                tags = listOf("Family", " Family ", ""),
            )
        val read = created(draft)

        assertEquals("plmail", read.addressBookId)
        assertEquals(listOf(CardEmail("dora@example.test", ContactLabel.WORK)), read.emails)
        assertEquals(
            listOf(CardPhone("+49 89 1", ContactLabel.MOBILE)),
            read.phones,
            "blank dropped",
        )
        assertEquals("Bern", read.addresses.single().locality)
        assertEquals(ContactLabel.HOME, read.addresses.single().label)
        assertEquals(listOf("Family"), read.keywords)
        assertFalse(
            "notes" in draft.toCreate("plmail"),
            "an empty property is left out of a create",
        )
    }

    @Test
    fun `a new photo goes in as a data URI, a removed one as null`() {
        val priya = card("1")
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)

        val added =
            ContactDraft.of(priya).copy(photo = PhotoChange.New(png, "image/png")).toUpdate(priya)
        val uri = added["media"]!!.jsonObject["photo"]!!.jsonObject.text("uri")!!
        assertTrue(uri.startsWith("data:image/png;base64,"))
        assertEquals(png.toList(), ContactCard(JsonObject(added)).photo!!.bytes.toList())

        val removed = ContactDraft.of(priya).copy(photo = PhotoChange.Removed).toUpdate(priya)
        assertEquals<Map<String, Any>>(mapOf("media" to JsonNull), removed)
    }

    @Test
    fun `a date is a full date or a day without a year`() {
        assertTrue(ContactDraft(birthday = "1986-03-14").isBirthdayValid)
        assertTrue(ContactDraft(birthday = "--03-14").isBirthdayValid)
        assertTrue(ContactDraft(birthday = "").isBirthdayValid)
        assertFalse(ContactDraft(birthday = "14.03.1986").isBirthdayValid)
        assertFalse(ContactDraft(birthday = "1986-13-01").isBirthdayValid)
        assertFalse(ContactDraft(dates = listOf(CardDate("June"))).isBirthdayValid)
    }

    private fun component(kind: String, value: String, phonetic: String? = null) = buildJsonObject {
        put("kind", kind)
        put("value", value)
        phonetic?.let { put("phonetic", it) }
    }
}
