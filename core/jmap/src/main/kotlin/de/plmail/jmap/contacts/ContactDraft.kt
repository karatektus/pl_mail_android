package de.plmail.jmap.contacts

import java.util.Base64
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * A contact as the editor holds it: every field the web's editor has.
 *
 * [toUpdate] sends only the properties whose value changed, so a property the card carries in a
 * shape this does not read — another client's own — goes back as it was unless the user changed
 * what it holds. `ContactCard/set` replaces a property whole and leaves every property it is not
 * sent alone.
 */
data class ContactDraft(
    val displayName: String = "",
    /** "Dr." */
    val namePrefix: String = "",
    val givenName: String = "",
    val middleName: String = "",
    val surname: String = "",
    /** "Jr." */
    val nameSuffix: String = "",
    val phoneticGivenName: String = "",
    val phoneticMiddleName: String = "",
    val phoneticSurname: String = "",
    val nickname: String = "",
    val company: String = "",
    val phoneticCompany: String = "",
    val department: String = "",
    val jobTitle: String = "",
    val officeLocation: String = "",
    /** `YYYY-MM-DD`, `--MM-DD` without a year, or blank for none. See [isBirthdayValid]. */
    val birthday: String = "",
    val dates: List<CardDate> = emptyList(),
    val notes: String = "",
    val tags: List<String> = emptyList(),
    val emails: List<CardEmail> = emptyList(),
    val phones: List<CardPhone> = emptyList(),
    val addresses: List<CardAddress> = emptyList(),
    val links: List<CardLink> = emptyList(),
    val ims: List<CardIm> = emptyList(),
    val related: List<CardRelation> = emptyList(),
    val customFields: List<CustomField> = emptyList(),
    val photo: PhotoChange = PhotoChange.Unchanged,
) {
    /** Whether the draft names somebody: the server would otherwise call them "Unnamed contact". */
    val hasName: Boolean
        get() =
            listOf(displayName, givenName, surname, company).any { it.isNotBlank() } ||
                emails.any { it.address.isNotBlank() }

    /** The birthday and every other date are a full date or a day without a year. */
    val isBirthdayValid: Boolean
        get() =
            (birthday.isBlank() || dateOf(birthday.trim()) != null) &&
                dates.all { it.date.isBlank() || dateOf(it.date.trim()) != null }

    /** The properties of a new card in [addressBookId]. */
    fun toCreate(addressBookId: String): JsonObject = buildJsonObject {
        put("@type", "Card")
        put("version", "1.0")
        putJsonObject("addressBookIds") { put(addressBookId, true) }
        properties().forEach { (key, value) -> if (value != JsonNull) put(key, value) }
    }

    /**
     * The patch that turns [original] into this draft: the changed properties only, null for one
     * emptied. Empty when nothing changed.
     */
    fun toUpdate(original: ContactCard): JsonObject {
        val now = properties()
        val was = of(original).properties()

        return JsonObject(now.filter { (key, value) -> value != was[key] })
    }

    /** Every property the editor owns. A value of [JsonNull] means "none". */
    private fun properties(): Map<String, JsonElement> {
        val map = linkedMapOf<String, JsonElement>()

        map["name"] = name()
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
        map["onlineServices"] =
            entries(ims.filter { it.user.isNotBlank() }, "s") { im ->
                put("service", im.service)
                put("user", im.user.trim())
                contexts(im.label)
            }
        map["links"] =
            entries(links.filter { it.url.isNotBlank() }, "l") { link ->
                put("uri", link.url.trim())
                contexts(link.label)
            }
        map["anniversaries"] = anniversaries()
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
        map["relatedTo"] =
            related
                .filter { it.name.isNotBlank() }
                .takeIf { it.isNotEmpty() }
                ?.let { list ->
                    buildJsonObject {
                        list.forEach {
                            putJsonObject(it.name.trim()) {
                                putJsonObject("relation") { put(it.relation, true) }
                            }
                        }
                    }
                } ?: JsonNull
        map[ContactCard.OFFICE_LOCATION] = text(officeLocation)
        map[ContactCard.PHONETIC_COMPANY] = text(phoneticCompany)
        map[ContactCard.CUSTOM_FIELDS] =
            customFields
                .filter { it.value.isNotBlank() }
                .takeIf { it.isNotEmpty() }
                ?.let { list ->
                    buildJsonArray {
                        list.forEach {
                            add(
                                buildJsonObject {
                                    put("label", it.label.trim())
                                    put("value", it.value.trim())
                                }
                            )
                        }
                    }
                } ?: JsonNull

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
     * The name as plMail writes it: title, given, given2, surname, credential, and the full name.
     */
    private fun name(): JsonElement {
        val components =
            listOf(
                    Triple("title", namePrefix, ""),
                    Triple("given", givenName, phoneticGivenName),
                    Triple("given2", middleName, phoneticMiddleName),
                    Triple("surname", surname, phoneticSurname),
                    Triple("credential", nameSuffix, ""),
                )
                .mapNotNull { (kind, value, phonetic) ->
                    val text = value.trimmedOrNull() ?: return@mapNotNull null
                    buildJsonObject {
                        put("kind", kind)
                        put("value", text)
                        phonetic.trimmedOrNull()?.let { put("phonetic", it) }
                    }
                }
        val full = displayName.trimmedOrNull()

        if (components.isEmpty() && full == null) return JsonNull

        return buildJsonObject {
            if (components.isNotEmpty()) put("components", JsonArray(components))
            full?.let { put("full", it) }
        }
    }

    /** The birthday under `birth`, the other dates after it. */
    private fun anniversaries(): JsonElement {
        val all = linkedMapOf<String, JsonElement>()

        dateOf(birthday.trim())?.let {
            all["birth"] = buildJsonObject {
                put("kind", "birth")
                put("date", it)
            }
        }
        dates.forEachIndexed { index, date ->
            dateOf(date.date.trim())?.let {
                all["d$index"] = buildJsonObject {
                    put("kind", if (date.label == DateLabel.ANNIVERSARY) "wedding" else "other")
                    put("date", it)
                }
            }
        }

        return if (all.isEmpty()) JsonNull else JsonObject(all)
    }

    companion object {
        /** The draft that edits [card] — which, sent back unchanged, is an empty patch. */
        fun of(card: ContactCard): ContactDraft =
            ContactDraft(
                displayName = card.fullName.orEmpty(),
                namePrefix = card.namePrefix.orEmpty(),
                givenName = card.givenName.orEmpty(),
                middleName = card.middleName.orEmpty(),
                surname = card.surname.orEmpty(),
                nameSuffix = card.nameSuffix.orEmpty(),
                phoneticGivenName = card.phoneticGivenName.orEmpty(),
                phoneticMiddleName = card.phoneticMiddleName.orEmpty(),
                phoneticSurname = card.phoneticSurname.orEmpty(),
                nickname = card.nickname.orEmpty(),
                company = card.company.orEmpty(),
                phoneticCompany = card.phoneticCompany.orEmpty(),
                department = card.department.orEmpty(),
                jobTitle = card.jobTitle.orEmpty(),
                officeLocation = card.officeLocation.orEmpty(),
                birthday = card.birthday.orEmpty(),
                dates = card.otherDates,
                notes = card.notes.orEmpty(),
                tags = card.keywords,
                emails = card.emails,
                phones = card.phones,
                addresses = card.addresses,
                links = card.links,
                ims = card.onlineServices,
                related = card.related,
                customFields = card.customFields,
            )

        /** A JSContact PartialDate for `YYYY-MM-DD` or `--MM-DD`, or null for anything else. */
        internal fun dateOf(text: String): JsonObject? {
            val match = DATE.matchEntire(text) ?: return null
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

        private val DATE = Regex("^(?:(\\d{4})|-)-(\\d{2})-(\\d{2})$")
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

private fun text(value: String): JsonElement =
    value.trimmedOrNull()?.let(::JsonPrimitive) ?: JsonNull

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
