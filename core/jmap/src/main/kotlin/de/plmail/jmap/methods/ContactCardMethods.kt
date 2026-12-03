package de.plmail.jmap.methods

import de.plmail.jmap.contacts.AddressBook
import de.plmail.jmap.contacts.ContactCard
import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.ContactId
import de.plmail.jmap.protocol.JmapMethod
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/*
 * The contacts screen's methods (#117).
 *
 * The address book itself is RFC 9610 — `AddressBook/get` and `ContactCard/query|get|set`, under
 * `urn:ietf:params:jmap:contacts` — because plMail's vendor `Contact/get`, `/query` and `/set`
 * overlap them and are to be retired once the apps are off them (pl_mail#409). What the RFC has no
 * method for stays plMail's own, under `urn:plmail:params:jmap:contacts`: `Contact/duplicates`,
 * `/merge`, `/mergeUndo` and `/referenceEmails`. Both families name a contact by the same id.
 *
 * On plMail the RFC methods answer for the books of the account that owns them, one account per
 * owner since pl_mail#923 (Session.contactCardsAccounts), and `ContactCard/query` takes no condition but `inAddressBook` and no sort: searching is done over the
 * cards on the phone.
 */

class AddressBookGet(private val accountId: AccountId) : JmapMethod<AddressBookGetResult> {

    override val name = "AddressBook/get"

    override fun arguments(): JsonObject = buildJsonObject {
        put("accountId", accountId.value)
        put("ids", JsonNull)
    }

    override fun decode(json: Json, arguments: JsonObject): AddressBookGetResult =
        json.decodeFromJsonElement(AddressBookGetResult.serializer(), arguments)
}

@Serializable
data class AddressBookGetResult(val state: String = "", val list: List<AddressBook> = emptyList())

/** Every card's id, in the server's order (by id). [position] and [limit] page it. */
class ContactCardQuery(
    private val accountId: AccountId,
    private val position: Int = 0,
    private val limit: Int? = null,
) : JmapMethod<ContactCardQueryResult> {

    override val name = "ContactCard/query"

    override fun arguments(): JsonObject = buildJsonObject {
        put("accountId", accountId.value)
        if (position > 0) put("position", position)
        limit?.let { put("limit", it) }
    }

    override fun decode(json: Json, arguments: JsonObject): ContactCardQueryResult =
        json.decodeFromJsonElement(ContactCardQueryResult.serializer(), arguments)
}

@Serializable
data class ContactCardQueryResult(
    val queryState: String = "",
    val ids: List<ContactId> = emptyList(),
    val total: Int? = null,
)

/**
 * Cards by id. [properties] null asks for everything, the photo included; the list asks for
 * [ContactCard.LIST_PROPERTIES] and fetches photos one card at a time.
 *
 * At most the session's `maxObjectsInGet` ids per call: the server refuses more with
 * `requestTooLarge` rather than answering a part.
 */
class ContactCardGet(
    private val accountId: AccountId,
    private val ids: List<ContactId>,
    private val properties: List<String>? = null,
) : JmapMethod<ContactCardGetResult> {

    override val name = "ContactCard/get"

    override fun arguments(): JsonObject = buildJsonObject {
        put("accountId", accountId.value)
        put("ids", buildJsonArray { ids.forEach { add(it.value) } })
        properties?.let { list -> put("properties", buildJsonArray { list.forEach { add(it) } }) }
    }

    override fun decode(json: Json, arguments: JsonObject): ContactCardGetResult {
        val raw = json.decodeFromJsonElement(RawContactCardGetResult.serializer(), arguments)

        return ContactCardGetResult(raw.state, raw.list.map(::ContactCard), raw.notFound)
    }
}

data class ContactCardGetResult(
    val state: String,
    val list: List<ContactCard>,
    val notFound: List<ContactId>,
)

@Serializable
private data class RawContactCardGetResult(
    val state: String = "",
    val list: List<JsonObject> = emptyList(),
    val notFound: List<ContactId> = emptyList(),
)

/**
 * Creates, changes and deletes cards. A create is [de.plmail.jmap.contacts.ContactDraft.toCreate],
 * an update its `toUpdate` patch. A delete moves the contact to the bin, as on the web.
 */
class ContactCardSet(
    private val accountId: AccountId,
    private val create: Map<String, JsonObject> = emptyMap(),
    private val update: Map<ContactId, JsonObject> = emptyMap(),
    private val destroy: List<ContactId> = emptyList(),
) : JmapMethod<ContactCardSetResult> {

    override val name = "ContactCard/set"

    override fun arguments(): JsonObject = buildJsonObject {
        put("accountId", accountId.value)
        if (create.isNotEmpty()) put("create", JsonObject(create))
        if (update.isNotEmpty()) put("update", JsonObject(update.mapKeys { it.key.value }))
        if (destroy.isNotEmpty())
            put("destroy", buildJsonArray { destroy.forEach { add(it.value) } })
    }

    override fun decode(json: Json, arguments: JsonObject): ContactCardSetResult =
        json.decodeFromJsonElement(ContactCardSetResult.serializer(), arguments)
}

@Serializable
data class ContactCardSetResult(
    val newState: String = "",
    val created: Map<String, ContactCardCreated> = emptyMap(),
    val notCreated: Map<String, SetError> = emptyMap(),
    val notUpdated: Map<String, SetError> = emptyMap(),
    val destroyed: List<String> = emptyList(),
    val notDestroyed: Map<String, SetError> = emptyMap(),
) {
    /** The first refusal in the answer, if there was one. */
    val refusal: SetError?
        get() =
            notCreated.values.firstOrNull()
                ?: notUpdated.values.firstOrNull()
                ?: notDestroyed.values.firstOrNull()
}

@Serializable data class ContactCardCreated(val id: ContactId)

/**
 * `Contact/referenceEmails` — the mail exchanged with a contact, newest first, from every folder
 * but the bin. A list row each; the detail screen shows them under the contact.
 */
class ContactReferenceEmails(
    private val accountId: AccountId,
    private val contactId: ContactId,
    private val limit: Int = DEFAULT_LIMIT,
) : JmapMethod<ContactReferenceEmailsResult> {

    override val name = "Contact/referenceEmails"

    override fun arguments(): JsonObject = buildJsonObject {
        put("accountId", accountId.value)
        put("contactId", contactId.value)
        put("limit", limit)
    }

    override fun decode(json: Json, arguments: JsonObject): ContactReferenceEmailsResult =
        json.decodeFromJsonElement(ContactReferenceEmailsResult.serializer(), arguments)

    companion object {
        const val DEFAULT_LIMIT = 20
    }
}

@Serializable data class ContactReferenceEmailsResult(val list: List<ReferenceEmail> = emptyList())

/** One message with a contact. [id] is the `Email` id the mail screens use. */
@Serializable
data class ReferenceEmail(
    val id: String = "",
    val subject: String? = null,
    val from: ReferenceEmailFrom? = null,
    /** UTC, `2026-10-16T12:00:00Z`. */
    val date: String? = null,
    /** The folder or label it was found in. */
    val mailbox: String? = null,
    val isStarred: Boolean = false,
    val hasAttachment: Boolean = false,
)

@Serializable data class ReferenceEmailFrom(val name: String? = null, val email: String = "")

/**
 * `Contact/duplicates` — the pairs the server thinks are one person, with its reasons. The
 * normalisation behind them is the server's, so the app draws the pairs and never makes its own.
 */
class ContactDuplicates(private val accountId: AccountId) : JmapMethod<ContactDuplicatesResult> {

    override val name = "Contact/duplicates"

    override fun arguments(): JsonObject = buildJsonObject { put("accountId", accountId.value) }

    override fun decode(json: Json, arguments: JsonObject): ContactDuplicatesResult =
        json.decodeFromJsonElement(ContactDuplicatesResult.serializer(), arguments)
}

@Serializable data class ContactDuplicatesResult(val pairs: List<DuplicatePair> = emptyList())

@Serializable
data class DuplicatePair(
    /** Exactly two. */
    val ids: List<ContactId> = emptyList(),
    /** 0–100. */
    val confidence: Int = 0,
    /** In the server's words, e.g. "Same email address". */
    val reasons: List<String> = emptyList(),
    /** Safe to merge without a look, in the server's judgement. Shared inboxes never are. */
    val autoMergeable: Boolean = false,
)

/**
 * `Contact/merge` — folds [mergeIds] into [keepId]. The answer names a merge record that
 * [ContactMergeUndo] takes, so the undo needs no second lookup.
 */
class ContactMerge(
    private val accountId: AccountId,
    private val keepId: ContactId,
    private val mergeIds: List<ContactId>,
) : JmapMethod<ContactMergeResult> {

    init {
        require(mergeIds.isNotEmpty() && keepId !in mergeIds) {
            "A merge needs other contacts to fold into the one kept."
        }
    }

    override val name = "Contact/merge"

    override fun arguments(): JsonObject = buildJsonObject {
        put("accountId", accountId.value)
        put("keepId", keepId.value)
        put("mergeIds", buildJsonArray { mergeIds.forEach { add(it.value) } })
    }

    override fun decode(json: Json, arguments: JsonObject): ContactMergeResult =
        json.decodeFromJsonElement(ContactMergeResult.serializer(), arguments)
}

@Serializable data class ContactMergeResult(val mergeRecordId: String = "")

/** `Contact/mergeUndo` — puts back what a merge folded away. */
class ContactMergeUndo(private val accountId: AccountId, private val mergeRecordId: String) :
    JmapMethod<Unit> {

    override val name = "Contact/mergeUndo"

    override fun arguments(): JsonObject = buildJsonObject {
        put("accountId", accountId.value)
        put("mergeRecordId", mergeRecordId)
    }

    override fun decode(json: Json, arguments: JsonObject) = Unit
}
