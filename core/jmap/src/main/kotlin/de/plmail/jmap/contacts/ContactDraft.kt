package de.plmail.jmap.contacts

import java.util.Base64
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * A contact as the editor holds it: the fields the phone lets the user change.
 *
 * A card carries more than this — phonetic names, a middle name, links, relations — and none of it
 * is lost by an edit here: [toUpdate] sends only the properties whose value changed, and builds
 * each from the card it came from, so a name's other components and a card's other anniversaries go
 * back as they were. `ContactCard/set` replaces a property whole and leaves every property it is
 * not sent alone.
 */
data class ContactDraft(
    val displayName: String = "",
    val givenName: String = "",
    val surname: String = "",
    val nickname: String = "",
    val company: String = "",
    val department: String = "",
    val jobTitle: String = "",
    /** `YYYY-MM-DD`, `--MM-DD` without a year, or blank for none. See [isBirthdayValid]. */
    val birthday: String = "",
    val notes: String = "",
    val tags: List<String> = emptyList(),
    val emails: List<CardEmail> = emptyList(),
    val phones: List<CardPhone> = emptyList(),
    val addresses: List<CardAddress> = emptyList(),
    val photo: PhotoChange = PhotoChange.Unchanged,
) {
    /** Whether the draft names somebody: the server would otherwise call them "Unnamed contact". */
    val hasName: Boolean
        get() =
            listOf(displayName, givenName, surname, company).any { it.isNotBlank() } ||
                emails.any { it.address.isNotBlank() }

    val isBirthdayValid: Boolean
        get() = birthday.isBlank() || birthdayDate(birthday.trim()) != null

    /** The properties of a new card in [addressBookId]. */
    fun toCreate(addressBookId: String): JsonObject = buildJsonObject {
        put("@type", "Card")
        put("version", "1.0")
        putJsonObject("addressBookIds") { put(addressBookId, true) }
        properties(base = null).forEach { (key, value) -> if (value != JsonNull) put(key, value) }
    }

    /**
     * The patch that turns [original] into this draft: the changed properties only, null for one
     * emptied. Empty when nothing changed.
     */
    fun toUpdate(original: ContactCard): JsonObject {
        val before = of(original)
        val now = properties(base = original)
        val was = before.properties(base = original)

        return JsonObject(now.filter { (key, value) -> value != was[key] })
    }

    /**
     * Every property the editor owns, built over [base]'s own where the card holds more than the
     * editor shows. A value of [JsonNull] means "none".
     */
    private fun properties(base: ContactCard?): Map<String, JsonElement> {
        val raw = base?.raw
        val map = linkedMapOf<String, JsonElement>()

        map["name"] = name(raw?.obj("name"))
        map["nicknames"] =
            nickname.trimmedOrNull()?.let {
                buildJsonObject { putJsonObject("n") { put("name", it) } }
            } ?: JsonNull
        map["organizations"] =
            if (company.isBlank() && department.isBlank()) JsonNull
            else
                buildJsonObject {
                    putJsonObject("o") {
                        company.trimmedOrNull()?.let { put("name", it) }
                        department.trimmedOrNull()?.let {
                            put(
                                "units",
                                buildJsonArray { add(buildJsonObject { put("name", it) }) },
                            )
                        }
                    }
                }
        map["titles"] =
            jobTitle.trimmedOrNull()?.let {
                buildJsonObject {
                    putJsonObject("t") {
                        put("name", it)
                        put("kind", "title")
                    }
                }
            } ?: JsonNull
        map["emails"] =
            entries(emails.filter { it.address.isNotBlank() }, "e") { email ->
                put("address", email.address.trim())
                contexts(email.label)
            }
        map["phones"] =
            entries(phones.filter { it.number.isNotBlank() }, "p") { phone ->
                put("number", phone.number.trim())
                if (phone.label == ContactLabel.MOBILE)
                    putJsonObject("features") { put("mobile", true) }
                else contexts(phone.label)
            }
        map["addresses"] =
            entries(addresses.filterNot { it.isEmpty }, "a") { address ->
                put(
                    "components",
                    buildJsonArray {
                        listOf(
                                "name" to address.street,
                                "locality" to address.locality,
                                "region" to address.region,
                                "postcode" to address.postcode,
                                "country" to address.country,
                            )
                            .forEach { (kind, value) ->
                                value?.trimmedOrNull()?.let {
                                    add(
                                        buildJsonObject {
                                            put("kind", kind)
                                            put("value", it)
                                        }
                                    )
                                }
                            }
                    },
                )
                contexts(address.label)
            }
        map["anniversaries"] = anniversaries(raw?.obj("anniversaries"))
        map["notes"] =
            notes.trimmedOrNull()?.let {
                buildJsonObject { putJsonObject("n") { put("note", it) } }
            } ?: JsonNull
        map["keywords"] =
            tags
                .mapNotNull { it.trimmedOrNull() }
                .distinct()
                .takeIf { it.isNotEmpty() }
                ?.let { list -> buildJsonObject { list.forEach { put(it, true) } } } ?: JsonNull

        when (val change = photo) {
            PhotoChange.Unchanged -> Unit
            PhotoChange.Removed -> map["media"] = JsonNull
            is PhotoChange.New -> map["media"] = buildJsonObject {
                    putJsonObject("photo") {
                        put("@type", "Media")
                        put("kind", "photo")
                        put(
                            "uri",
                            "data:${change.mediaType};base64," +
                                Base64.getEncoder().encodeToString(change.bytes),
                        )
                        put("mediaType", change.mediaType)
                    }
                }
        }

        return map
    }

    /**
     * The name, over [before]'s: its other components (a title, a middle name, a suffix) stay, and
     * so does a given name's or surname's phonetic spelling — unless that name was changed, when
     * the spelling no longer belongs to it.
     */
    private fun name(before: JsonObject?): JsonElement {
        val old = before?.array("components").objects()
        val order = listOf("title", "given", "given2", "surname", "credential", "generation")

        fun edited(kind: String, value: String): JsonObject? {
            val text = value.trimmedOrNull() ?: return null
            val previous = old.firstOrNull { it.text("kind") == kind }
            val phonetic = previous?.text("phonetic")?.takeIf { previous.text("value") == text }

            return buildJsonObject {
                put("kind", kind)
                put("value", text)
                phonetic?.let { put("phonetic", it) }
            }
        }

        val components =
            old.filter { it.text("kind") !in setOf("given", "surname") } +
                listOfNotNull(edited("given", givenName), edited("surname", surname))
        val sorted = components.sortedBy { component ->
            order.indexOf(component.text("kind")).let { if (it < 0) order.size else it }
        }
        val full = displayName.trimmedOrNull()

        if (sorted.isEmpty() && full == null) return JsonNull

        return buildJsonObject {
            if (sorted.isNotEmpty()) put("components", JsonArray(sorted))
            full?.let { put("full", it) }
        }
    }

    /** [before]'s anniversaries with the birthday replaced by this draft's. */
    private fun anniversaries(before: JsonObject?): JsonElement {
        val kept = before?.filterValues { (it as? JsonObject)?.text("kind") != "birth" }.orEmpty()
        val birth =
            birthdayDate(birthday.trim())?.let {
                buildJsonObject {
                    put("kind", "birth")
                    put("date", it)
                }
            }
        val all = if (birth == null) kept else kept + ("birth" to birth)

        return if (all.isEmpty()) JsonNull else JsonObject(all)
    }

    companion object {
        /** The draft that edits [card] — which, sent back unchanged, is an empty patch. */
        fun of(card: ContactCard): ContactDraft =
            ContactDraft(
                displayName = card.fullName.orEmpty(),
                givenName = card.givenName.orEmpty(),
                surname = card.surname.orEmpty(),
                nickname = card.nickname.orEmpty(),
                company = card.company.orEmpty(),
                department = card.department.orEmpty(),
                jobTitle = card.jobTitle.orEmpty(),
                birthday = card.birthday.orEmpty(),
                notes = card.notes.orEmpty(),
                tags = card.keywords,
                emails = card.emails,
                phones = card.phones,
                addresses = card.addresses,
            )

        /** A JSContact PartialDate for `YYYY-MM-DD` or `--MM-DD`, or null for anything else. */
        internal fun birthdayDate(text: String): JsonObject? {
            val match = BIRTHDAY.matchEntire(text) ?: return null
            val (year, month, day) = match.destructured
            val m = month.toInt()
            val d = day.toInt()
            if (m !in 1..12 || d !in 1..31) return null

            return buildJsonObject {
                put("@type", "PartialDate")
                if (year.isNotEmpty()) put("year", year.toInt())
                put("month", m)
                put("day", d)
            }
        }

        private val BIRTHDAY = Regex("^(?:(\\d{4})|-)-(\\d{2})-(\\d{2})$")
    }
}

/**
 * What happened to the photo in this edit. Three states, because the wire has three: no `media`
 * (leave it), a new one, and `media: null` (remove it).
 */
sealed interface PhotoChange {
    data object Unchanged : PhotoChange

    /** A picture the app has already made small; it goes in the card as a `data:` URI. */
    class New(val bytes: ByteArray, val mediaType: String) : PhotoChange

    data object Removed : PhotoChange
}

/** A JSContact map with ids `<prefix>0`, `<prefix>1`, …, the first preferred; null when empty. */
private fun <T> entries(
    items: List<T>,
    prefix: String,
    body: JsonObjectBuilder.(T) -> Unit,
): JsonElement {
    if (items.isEmpty()) return JsonNull

    return buildJsonObject {
        items.forEachIndexed { index, item ->
            putJsonObject("$prefix$index") {
                body(item)
                if (index == 0) put("pref", 1)
            }
        }
    }
}

private fun JsonObjectBuilder.contexts(label: ContactLabel) {
    when (label) {
        ContactLabel.WORK -> putJsonObject("contexts") { put("work", true) }
        ContactLabel.HOME -> putJsonObject("contexts") { put("private", true) }
        ContactLabel.MOBILE,
        ContactLabel.OTHER -> Unit
    }
}
