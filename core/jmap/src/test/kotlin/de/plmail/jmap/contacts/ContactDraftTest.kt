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
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** What the editor sends (#117): only what changed, and nothing of the card lost on the way. */
class ContactDraftTest {

    private fun card(id: String): ContactCard =
        MethodResults.decode(Fixture.read("contactcard-list.json").encodeToByteArray(), 200)
            .result(MethodHandle(ContactCardGet(AccountId("1"), emptyList()), "c2"))
            .list
            .single { it.id == ContactId(id) }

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
            patch["notes"]!!.jsonObject["n"]!!.jsonObject["note"]!!.jsonPrimitive.content,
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
    fun `a renamed card keeps the name parts the editor does not show`() {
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
                    },
                )
                put("full", "Dr. Ada King Lovelace")
            }
        }
        val card = ContactCard(raw)
        val patch = ContactDraft.of(card).copy(surname = "Byron").toUpdate(card)
        val components = patch["name"]!!.jsonObject["components"]!!.jsonArray.map { it.jsonObject }

        assertEquals(
            listOf("title" to "Dr.", "given" to "Ada", "given2" to "King", "surname" to "Byron"),
            components.map { it.text("kind") to it.text("value") },
        )
        assertEquals("A-da", components[1].text("phonetic"), "the given name did not change")
        assertNull(components[3].text("phonetic"), "a new surname drops the old spelling")
    }

    @Test
    fun `a birthday change keeps the other anniversaries`() {
        val raw = buildJsonObject {
            put("id", "5")
            putJsonObject("anniversaries") {
                putJsonObject("birth") {
                    put("kind", "birth")
                    put("date", "1990-01-02")
                }
                putJsonObject("w") {
                    put("kind", "wedding")
                    put("date", "2020-06-01")
                }
            }
        }
        val card = ContactCard(raw)
        val patch = ContactDraft.of(card).copy(birthday = "--05-17").toUpdate(card)
        val anniversaries = patch["anniversaries"]!!.jsonObject

        assertEquals(setOf("w", "birth"), anniversaries.keys)
        val date = anniversaries["birth"]!!.jsonObject["date"]!!.jsonObject
        assertNull(date["year"], "no year")
        assertEquals(5, date["month"]!!.jsonPrimitive.content.toInt())
        assertEquals(listOf("wedding" to "2020-06-01"), card.otherDates)
    }

    @Test
    fun `a new card names its book and labels its entries as plMail reads them`() {
        val card =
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
                .toCreate("plmail")
        val read =
            ContactCard(JsonObject(card + ("id" to kotlinx.serialization.json.JsonPrimitive("x"))))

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
        assertFalse("notes" in card, "an empty property is left out of a create")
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
    fun `a birthday is a full date or a day without a year`() {
        assertTrue(ContactDraft(birthday = "1986-03-14").isBirthdayValid)
        assertTrue(ContactDraft(birthday = "--03-14").isBirthdayValid)
        assertTrue(ContactDraft(birthday = "").isBirthdayValid)
        assertFalse(ContactDraft(birthday = "14.03.1986").isBirthdayValid)
        assertFalse(ContactDraft(birthday = "1986-13-01").isBirthdayValid)
    }

    private fun component(kind: String, value: String, phonetic: String? = null) = buildJsonObject {
        put("kind", kind)
        put("value", value)
        phonetic?.let { put("phonetic", it) }
    }
}
