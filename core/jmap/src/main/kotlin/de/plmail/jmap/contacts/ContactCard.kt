package de.plmail.jmap.contacts

import de.plmail.jmap.protocol.ContactId
import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/**
 * An address book (RFC 9610 §2). On plMail the user's own contacts are one book, `plmail`, and
 * every book mirrored from CardDAV, Google, Microsoft or another JMAP server is another; a card is
 * in exactly one.
 */
@Serializable
data class AddressBook(
    val id: String,
    val name: String = "",
    val sortOrder: Int = 0,
    val isDefault: Boolean = false,
    val myRights: AddressBookRights = AddressBookRights(),
) {
    /** A read-only book's cards are shown and never changed; the server refuses a write. */
    val mayWrite: Boolean
        get() = myRights.mayWrite
}

@Serializable
data class AddressBookRights(val mayRead: Boolean = true, val mayWrite: Boolean = false)

/**
 * One contact as a JSContact card (RFC 9553), read through the handful of properties the app draws.
 *
 * Kept as the [raw] object rather than decoded into fields, because a card carries more than the
 * app shows — phonetic names, a middle name, relations — and an edit has to send those back as they
 * were. [ContactDraft.toUpdate] builds its patch from [raw] for exactly that reason.
 *
 * The readings follow plMail's own `JsContactMapper` on the server, so the phone shows a card the
 * way the web shows the contact it came from: an entry's label is `work` for the work context,
 * `home` for the private one, `mobile` for a phone with the mobile feature, and `other` for the
 * rest; entries come in `pref` order.
 */
data class ContactCard(val raw: JsonObject) {

    val id: ContactId
        get() = ContactId(raw.text("id").orEmpty())

    /** The one book the card is in; plMail puts every card in exactly one. */
    val addressBookId: String?
        get() = raw.obj("addressBookIds")?.entries?.firstOrNull { it.value.isTrue() }?.key

    /** UTC, `2026-12-02T10:00:00Z`; moves with every change, so it versions the photo too. */
    val updated: String?
        get() = raw.text("updated")

    private val nameComponents: List<JsonObject>
        get() = raw.obj("name")?.array("components").objects()

    private fun component(vararg kinds: String): String? =
        nameComponents.firstOrNull { it.text("kind") in kinds }?.text("value")?.trimmedOrNull()

    private fun phonetic(kind: String): String? =
        nameComponents.firstOrNull { it.text("kind") == kind }?.text("phonetic")?.trimmedOrNull()

    val fullName: String?
        get() = raw.obj("name")?.text("full")?.trimmedOrNull()

    val givenName: String?
        get() = component("given")

    val middleName: String?
        get() = component("given2")

    val surname: String?
        get() = component("surname")

    /** "Dr.", "Prof." — the name's `title` component. */
    val namePrefix: String?
        get() = component("title")

    /** "Jr.", "PhD" — `credential` or `generation`, as the server reads either. */
    val nameSuffix: String?
        get() = component("credential", "generation")

    val phoneticGivenName: String?
        get() = phonetic("given")

    val phoneticMiddleName: String?
        get() = phonetic("given2")

    val phoneticSurname: String?
        get() = phonetic("surname")

    val nickname: String?
        get() = raw.obj("nicknames").values().firstNotNullOfOrNull { it.text("name") }

    val company: String?
        get() = raw.obj("organizations").values().firstNotNullOfOrNull { it.text("name") }

    val department: String?
        get() =
            raw.obj("organizations").values().firstNotNullOfOrNull {
                it.array("units").objects().firstNotNullOfOrNull { unit -> unit.text("name") }
            }

    val jobTitle: String?
        get() =
            raw.obj("titles")
                .values()
                .filter { it.text("kind") == null || it.text("kind") == "title" }
                .firstNotNullOfOrNull { it.text("name") }

    /** plMail's own; a vendor property, see [OFFICE_LOCATION]. */
    val officeLocation: String?
        get() = raw.text(OFFICE_LOCATION)?.trimmedOrNull()

    val phoneticCompany: String?
        get() = raw.text(PHONETIC_COMPANY)?.trimmedOrNull()

    /** The web's custom fields, a label and a value each. */
    val customFields: List<CustomField>
        get() =
            raw.array(CUSTOM_FIELDS).objects().mapNotNull {
                val value = it.text("value")?.trimmedOrNull() ?: return@mapNotNull null
                CustomField(it.text("label").orEmpty(), value)
            }

    val notes: String?
        get() =
            raw.obj("notes")
                .values()
                .mapNotNull { it.text("note") }
                .joinToString("\n\n")
                .trimmedOrNull()

    /** The web's tags. */
    val keywords: List<String>
        get() = raw.obj("keywords")?.entries?.filter { it.value.isTrue() }?.map { it.key }.orEmpty()

    val emails: List<CardEmail>
        get() =
            raw.obj("emails").preferred().mapNotNull {
                it.text("address")?.trimmedOrNull()?.let { address ->
                    CardEmail(address, labelOf(it))
                }
            }

    val phones: List<CardPhone>
        get() =
            raw.obj("phones").preferred().mapNotNull {
                it.text("number")?.trimmedOrNull()?.let { number ->
                    val mobile = it.obj("features")?.get("mobile").isTrue()
                    CardPhone(number, if (mobile) ContactLabel.MOBILE else labelOf(it))
                }
            }

    val addresses: List<CardAddress>
        get() =
            raw.obj("addresses").preferred().mapNotNull { address ->
                val parts = address.array("components").objects()

                fun part(vararg kinds: String) =
                    parts
                        .filter { it.text("kind") in kinds }
                        .mapNotNull { it.text("value")?.trimmedOrNull() }
                        .joinToString(" ")
                        .trimmedOrNull()

                CardAddress(
                        label = labelOf(address),
                        street = part("name", "number", "building", "apartment"),
                        locality = part("locality"),
                        region = part("region"),
                        postcode = part("postcode"),
                        country = part("country"),
                    )
                    .takeUnless { it.isEmpty }
            }

    /** `YYYY-MM-DD`, or `--MM-DD` when the year is not known. */
    val birthday: String?
        get() =
            raw.obj("anniversaries")
                .values()
                .firstOrNull { it.text("kind") == "birth" }
                ?.get("date")
                ?.let(::dateOf)

    /** Anniversaries other than the birthday: a wedding reads as an anniversary, as on the web. */
    val otherDates: List<CardDate>
        get() =
            raw.obj("anniversaries").values().mapNotNull { entry ->
                val kind = entry.text("kind") ?: "other"
                if (kind == "birth") return@mapNotNull null
                entry["date"]?.let(::dateOf)?.let {
                    CardDate(it, if (kind == "wedding") DateLabel.ANNIVERSARY else DateLabel.OTHER)
                }
            }

    val links: List<CardLink>
        get() =
            raw.obj("links").preferred().mapNotNull { entry ->
                entry.text("uri")?.trimmedOrNull()?.let { CardLink(it, labelOf(entry)) }
            }

    /** Messengers and calling services. */
    val onlineServices: List<CardIm>
        get() =
            raw.obj("onlineServices").preferred().mapNotNull { entry ->
                val user = entry.text("user") ?: entry.text("uri") ?: return@mapNotNull null
                CardIm(entry.text("service")?.lowercase() ?: "other", user, labelOf(entry))
            }

    /** People this one is related to, by name, with the kind of relation. */
    val related: List<CardRelation>
        get() =
            raw.obj("relatedTo")
                ?.entries
                ?.map { (who, relation) ->
                    val kind =
                        (relation as? JsonObject)
                            ?.obj("relation")
                            ?.entries
                            ?.firstOrNull { it.value.isTrue() }
                            ?.key
                    CardRelation(who, kind ?: "other")
                }
                .orEmpty()

    /**
     * What the list and the detail are headed with: the card's full name, else its given and
     * surnames, else its first address, else its organisation — the order the server's own
     * `displayNameOf` uses, so a card shows here under the name the web gives it.
     */
    val displayName: String
        get() =
            fullName
                ?: listOfNotNull(givenName, middleName, surname).joinToString(" ").trimmedOrNull()
                ?: emails.firstOrNull()?.address
                ?: company
                ?: ""

    /** Two letters for an avatar without a photo, never blank. */
    val initials: String
        get() {
            val words =
                displayName
                    .split(Regex("\\s+"))
                    .map { word -> word.filter { it.isLetterOrDigit() } }
                    .filter { it.isNotEmpty() }
            return when {
                words.isEmpty() -> "?"
                words.size == 1 -> words[0].take(2).uppercase()
                else -> "${words.first().first()}${words.last().first()}".uppercase()
            }
        }

    /** The photo, when [raw] was fetched with `media` and has one as a `data:` URI. */
    val photo: CardPhoto?
        get() {
            val media =
                raw.obj("media").values().firstOrNull { it.text("kind") == "photo" } ?: return null
            val uri = media.text("uri") ?: return null
            val match = DATA_URI.matchEntire(uri) ?: return null
            val (type, base64, payload) = match.destructured
            val bytes =
                runCatching {
                    if (base64.isNotEmpty()) Base64.getDecoder().decode(payload)
                    else java.net.URLDecoder.decode(payload, Charsets.UTF_8).encodeToByteArray()
                }
                    .getOrNull()
                    ?.takeIf { it.isNotEmpty() } ?: return null

            return CardPhoto(bytes, media.text("mediaType") ?: type)
        }

    /** Whether [needle] appears in a name, an address, a number, the organisation or a tag. */
    fun matches(needle: String): Boolean {
        val term = needle.trim()
        if (term.isEmpty()) return true

        val digits = term.filter { it.isDigit() }
        val haystack =
            listOfNotNull(displayName, nickname, company, department, jobTitle) +
                emails.map { it.address } +
                keywords

        return haystack.any { it.contains(term, ignoreCase = true) } ||
            (digits.length >= 3 &&
                phones.any { phone -> digits in phone.number.filter { it.isDigit() } })
    }

    /** Whether one of the card's addresses is [address], as mail compares them: case aside. */
    fun hasAddress(address: String): Boolean = emails.any {
        it.address.equals(address.trim(), ignoreCase = true)
    }

    companion object {
        /**
         * Every property the list, the detail and the editor read — which is every one but `media`.
         * The photos travel as `data:` URIs inside the card, and a few hundred of them in one
         * answer is megabytes the list does not draw at once; they are asked for per card instead.
         */
        /**
         * plMail's own fields, which JSContact has no property for, under the vendor prefix the
         * server publishes them with (RFC 9553 §1.3.3).
         */
        const val OFFICE_LOCATION = "plmail.org:officeLocation"
        const val PHONETIC_COMPANY = "plmail.org:phoneticCompany"
        const val CUSTOM_FIELDS = "plmail.org:customFields"

        val LIST_PROPERTIES =
            listOf(
                "id",
                "uid",
                "addressBookIds",
                "updated",
                "name",
                "nicknames",
                "organizations",
                "titles",
                "emails",
                "phones",
                "addresses",
                "notes",
                "keywords",
                "anniversaries",
                "links",
                "onlineServices",
                "relatedTo",
                OFFICE_LOCATION,
                PHONETIC_COMPANY,
                CUSTOM_FIELDS,
            )

        private val DATA_URI = Regex("^data:([^;,]+)(;base64)?,(.*)$", RegexOption.DOT_MATCHES_ALL)
    }
}

/**
 * Where an entry is used. The wire has no labels: [ContactLabel.WORK] and [ContactLabel.HOME] are
 * the `work` and `private` contexts, [ContactLabel.MOBILE] a phone's `mobile` feature, and
 * [ContactLabel.OTHER] an entry with neither.
 */
enum class ContactLabel {
    HOME,
    WORK,
    MOBILE,
    OTHER,
}

data class CardEmail(val address: String, val label: ContactLabel = ContactLabel.OTHER)

data class CardPhone(val number: String, val label: ContactLabel = ContactLabel.OTHER)

data class CardAddress(
    val label: ContactLabel = ContactLabel.OTHER,
    val street: String? = null,
    val locality: String? = null,
    val region: String? = null,
    val postcode: String? = null,
    val country: String? = null,
) {
    val isEmpty: Boolean
        get() = listOf(street, locality, region, postcode, country).all { it.isNullOrBlank() }

    /** One line for the detail screen, the parts present in the usual order. */
    fun oneLine(): String =
        listOfNotNull(
                street,
                listOfNotNull(postcode, locality).joinToString(" ").trimmedOrNull(),
                region,
                country,
            )
            .mapNotNull { it.trimmedOrNull() }
            .joinToString(", ")
}

class CardPhoto(val bytes: ByteArray, val mediaType: String)

/** A website. The wire has no labels beyond the contexts, so home, work or other. */
data class CardLink(val url: String, val label: ContactLabel = ContactLabel.OTHER)

/** A handle on a messenger or calling service: `sip`, `xmpp`, `matrix`, … */
data class CardIm(
    val service: String = "other",
    val user: String,
    val label: ContactLabel = ContactLabel.OTHER,
) {
    companion object {
        /** The web's services; `sip` is an address, the rest are handles on that service. */
        val SERVICES =
            listOf(
                "sip",
                "xmpp",
                "skype",
                "teams",
                "matrix",
                "aim",
                "msn",
                "yahoo",
                "icq",
                "qq",
                "googleTalk",
                "other",
            )
    }
}

/** Somebody this contact is related to; [relation] is one of [RELATIONS]. */
data class CardRelation(val name: String, val relation: String = "other") {
    companion object {
        /** The web's relation kinds, in its order. */
        val RELATIONS =
            listOf(
                "spouse",
                "partner",
                "child",
                "parent",
                "mother",
                "father",
                "sibling",
                "brother",
                "sister",
                "friend",
                "relative",
                "manager",
                "assistant",
                "other",
            )
    }
}

/** A date other than the birthday: `YYYY-MM-DD` or `--MM-DD`. */
data class CardDate(val date: String, val label: DateLabel = DateLabel.OTHER)

enum class DateLabel {
    ANNIVERSARY,
    OTHER,
}

data class CustomField(val label: String, val value: String)

private fun labelOf(entry: JsonObject): ContactLabel {
    val contexts = entry.obj("contexts")
    return when {
        contexts?.get("work").isTrue() -> ContactLabel.WORK
        contexts?.get("private").isTrue() -> ContactLabel.HOME
        else -> ContactLabel.OTHER
    }
}

/** A JSContact date — a PartialDate, a Timestamp, or a bare string — as the server writes one. */
private fun dateOf(date: JsonElement): String? {
    (date as? JsonPrimitive)
        ?.takeIf { it.isString }
        ?.let {
            return it.content.take(10).trimmedOrNull()
        }
    val obj = date as? JsonObject ?: return null

    if (obj.text("@type") == "Timestamp") return obj.text("utc")?.take(10)

    val month = (obj["month"] as? JsonPrimitive)?.intOrNull ?: return null
    val day = (obj["day"] as? JsonPrimitive)?.intOrNull ?: return null
    val year = (obj["year"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }

    return if (year == null) "--%02d-%02d".format(month, day)
    else "%04d-%02d-%02d".format(year, month, day)
}

internal fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.array(key: String): JsonArray? = this[key] as? JsonArray

internal fun JsonArray?.objects(): List<JsonObject> = this?.filterIsInstance<JsonObject>().orEmpty()

internal fun JsonObject?.values(): List<JsonObject> =
    this?.values?.filterIsInstance<JsonObject>().orEmpty()

/** A JSContact map's entries in `pref` order (1 first, none last), then in key order. */
internal fun JsonObject?.preferred(): List<JsonObject> =
    this?.entries
        ?.mapNotNull { (key, value) -> (value as? JsonObject)?.let { key to it } }
        ?.sortedWith(
            compareBy<Pair<String, JsonObject>> {
                    (it.second["pref"] as? JsonPrimitive)?.intOrNull ?: 101
                }
                .thenBy { it.first }
        )
        ?.map { it.second }
        .orEmpty()

private fun JsonElement?.isTrue(): Boolean = (this as? JsonPrimitive)?.booleanOrNull == true

internal fun String.trimmedOrNull(): String? = trim().takeIf { it.isNotEmpty() }
