package de.plmail.jmap.methods

import de.plmail.jmap.protocol.JmapMethod
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/*
 * Templates (pl_mail#26): `Template/get|set|render` and `TemplateFolder/get|set`, declared under
 * `urn:plmail:params:jmap:templates`.
 *
 * Per user, like appearance: none of these takes an `accountId` *argument* — the server refuses one
 * with `invalidArguments` — except `Template/render`, where it is required and names the account the
 * message is written from. On the objects, `accountId` is a *property*: the mail account a template
 * or folder is filed under, or null for the top level.
 *
 * There is no `/query`, no `/changes` and no push. A user has a few dozen templates; `/get` with
 * `ids: null` returns them all, and `state` is a hash of the list rather than a counter.
 */

/** A message the user wrote once to insert while composing. */
@Serializable
data class Template(
    val id: String,
    /** Shown in lists, never sent. */
    val name: String = "",
    /** May contain variables. */
    val subject: String? = null,
    /**
     * Sanitised HTML with the variables in it as `{{tokens}}`. **Never insert this into a
     * message**: that is what [TemplateRender] is for.
     */
    val htmlBody: String = "",
    val accountId: String? = null,
    val folderId: String? = null,
)

/**
 * A folder the user made. The per-account folders the web draws at the top of its tree are not
 * these: they have no id, and a client draws one per Session account itself.
 */
@Serializable
data class TemplateFolder(
    val id: String,
    val name: String = "",
    /** Create-only. */
    val accountId: String? = null,
    /** Create-only: a folder cannot be moved. */
    val parentId: String? = null,
)

class TemplateGet : JmapMethod<TemplateGetResult> {

    override val name = "Template/get"

    override fun arguments(): JsonObject = buildJsonObject { put("ids", JsonNull) }

    override fun decode(json: Json, arguments: JsonObject): TemplateGetResult =
        json.decodeFromJsonElement(TemplateGetResult.serializer(), arguments)
}

@Serializable
data class TemplateGetResult(val state: String = "", val list: List<Template> = emptyList())

class TemplateFolderGet : JmapMethod<TemplateFolderGetResult> {

    override val name = "TemplateFolder/get"

    override fun arguments(): JsonObject = buildJsonObject { put("ids", JsonNull) }

    override fun decode(json: Json, arguments: JsonObject): TemplateFolderGetResult =
        json.decodeFromJsonElement(TemplateFolderGetResult.serializer(), arguments)
}

@Serializable
data class TemplateFolderGetResult(
    val state: String = "",
    val list: List<TemplateFolder> = emptyList(),
)

/**
 * The fields of a template to write.
 *
 * On a create every field is sent. On an update only the ones that are not null, so a rename does
 * not also send a body the user did not touch — with one exception, [placement], which is always
 * sent as a pair because the server decides the account from the folder (see [TemplatePlacement]).
 */
data class TemplateFields(
    val name: String? = null,
    /** An empty string clears the subject; null leaves it alone on an update. */
    val subject: String? = null,
    val htmlBody: String? = null,
    val placement: TemplatePlacement? = null,
) {
    fun toJson(): JsonObject = buildJsonObject {
        name?.let { put("name", it) }
        subject?.let { put("subject", it.ifEmpty { null }?.let(::JsonPrimitive) ?: JsonNull) }
        htmlBody?.let { put("htmlBody", it) }
        placement?.let { place ->
            // A folder decides its contents' account, and the server fills it
            // in from the folder. Sending the account too would be refused the
            // moment the two disagreed, so a folder is sent alone.
            if (place.folderId != null) {
                put("folderId", place.folderId)
            } else {
                put("folderId", JsonNull)
                put("accountId", place.accountId?.let(::JsonPrimitive) ?: JsonNull)
            }
        }
    }
}

/**
 * Where a template is filed: in a folder the user made ([folderId]), at the top of an account
 * ([accountId] alone), or at the top level (both null).
 */
data class TemplatePlacement(val accountId: String? = null, val folderId: String? = null)

class TemplateSet(
    private val create: Map<String, TemplateFields> = emptyMap(),
    private val update: Map<String, TemplateFields> = emptyMap(),
    private val destroy: List<String> = emptyList(),
) : JmapMethod<TemplateSetResult> {

    override val name = "Template/set"

    override fun arguments(): JsonObject = setArguments(create, update, destroy) { it.toJson() }

    override fun decode(json: Json, arguments: JsonObject): TemplateSetResult =
        json.decodeFromJsonElement(TemplateSetResult.serializer(), arguments)
}

/**
 * What a `/set` answered.
 *
 * [created] and [updated] carry what the server stored where it differs from what was sent — the
 * new id, the account it filled in from a folder, and an `htmlBody` the sanitiser changed. Kept as
 * raw objects, because which keys appear depends on what was different.
 */
@Serializable
data class TemplateSetResult(
    val newState: String = "",
    val created: Map<String, JsonObject> = emptyMap(),
    val notCreated: Map<String, SetError> = emptyMap(),
    val updated: Map<String, JsonObject?> = emptyMap(),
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

/** A folder to create. [accountId] and [parentId] cannot be changed afterwards. */
data class NewTemplateFolder(
    val name: String,
    val accountId: String? = null,
    val parentId: String? = null,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("name", name)
        // As with a template: a parent folder decides the account.
        if (parentId != null) {
            put("parentId", parentId)
        } else {
            put("parentId", JsonNull)
            put("accountId", accountId?.let(::JsonPrimitive) ?: JsonNull)
        }
    }
}

/**
 * `TemplateFolder/set`. A folder can only be renamed once it exists, so [rename] is the whole of an
 * update.
 *
 * Destroying a folder destroys no template: folders inside it go with it, and the templates in any
 * of them move up to where the folder was.
 */
class TemplateFolderSet(
    private val create: Map<String, NewTemplateFolder> = emptyMap(),
    private val rename: Map<String, String> = emptyMap(),
    private val destroy: List<String> = emptyList(),
) : JmapMethod<TemplateSetResult> {

    override val name = "TemplateFolder/set"

    override fun arguments(): JsonObject = buildJsonObject {
        setArguments(create, emptyMap<String, Nothing>(), destroy) { it.toJson() }
            .forEach { (key, value) -> put(key, value) }

        if (rename.isNotEmpty()) {
            put(
                "update",
                buildJsonObject {
                    rename.forEach { (id, name) -> put(id, buildJsonObject { put("name", name) }) }
                },
            )
        }
    }

    override fun decode(json: Json, arguments: JsonObject): TemplateSetResult =
        json.decodeFromJsonElement(TemplateSetResult.serializer(), arguments)
}

/** Who the message is to, for the recipient variables: the first **To** address. */
data class TemplateRecipient(val name: String?, val email: String)

/**
 * `Template/render` — a template filled in for one message, ready to insert.
 *
 * [accountId] is required here: the account the message is written from. [identityId] is the From
 * identity when that is not the account's own address, and decides which signature `{{signature}}`
 * means.
 */
class TemplateRender(
    private val id: String,
    private val accountId: String,
    private val identityId: String? = null,
    private val recipient: TemplateRecipient? = null,
) : JmapMethod<TemplateRendered> {

    override val name = "Template/render"

    override fun arguments(): JsonObject = buildJsonObject {
        put("id", id)
        put("accountId", accountId)
        identityId?.let { put("identityId", it) }
        recipient?.let {
            put(
                "recipient",
                buildJsonObject {
                    it.name?.takeIf(String::isNotBlank)?.let { name -> put("name", name) }
                    put("email", it.email)
                },
            )
        }
    }

    override fun decode(json: Json, arguments: JsonObject): TemplateRendered =
        json.decodeFromJsonElement(TemplateRendered.serializer(), arguments)
}

/**
 * A rendered template.
 *
 * [subject] fills an **empty** subject line only. [openVariables] names the recipient variables
 * that could not be answered; they are still in the bodies, in [htmlBody] as `<span
 * data-pl-var="…">Label</span>` and in [subject] and [textBody] as `{{…}}`, and the message must
 * not be sent while any remain without asking.
 */
@Serializable
data class TemplateRendered(
    val id: String = "",
    val accountId: String = "",
    val subject: String? = null,
    val htmlBody: String = "",
    val textBody: String = "",
    val openVariables: List<String> = emptyList(),
)

private fun <T> setArguments(
    create: Map<String, T>,
    update: Map<String, T>,
    destroy: List<String>,
    encode: (T) -> JsonElement,
): JsonObject = buildJsonObject {
    if (create.isNotEmpty()) {
        put("create", buildJsonObject { create.forEach { (id, value) -> put(id, encode(value)) } })
    }

    if (update.isNotEmpty()) {
        put("update", buildJsonObject { update.forEach { (id, value) -> put(id, encode(value)) } })
    }

    if (destroy.isNotEmpty()) {
        put("destroy", buildJsonArray { destroy.forEach { add(it) } })
    }
}
