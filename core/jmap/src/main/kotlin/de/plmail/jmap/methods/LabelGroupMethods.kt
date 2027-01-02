package de.plmail.jmap.methods

import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.JmapMethod
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * `LabelGroup/get` (pl_mail#1347, #293): the rows of the merged label list.
 *
 * Every mailbox owns its labels, so two accounts with an "Invoices" label are two Mailboxes. A row
 * is the web's one line for all of them, with the Mailboxes it is made of. Every account answers
 * with the same rows, depth first in the web's order. A request carrying it declares
 * [de.plmail.jmap.protocol.Capability.USING_LABEL_GROUPS].
 */
class LabelGroupGet(private val accountId: AccountId) : JmapMethod<LabelGroupGetResult> {

    override val name = "LabelGroup/get"

    override fun arguments(): JsonObject = buildJsonObject {
        put("accountId", accountId.value)
        put("ids", JsonNull)
    }

    override fun decode(json: Json, arguments: JsonObject): LabelGroupGetResult =
        json.decodeFromJsonElement(LabelGroupGetResult.serializer(), arguments)
}

@Serializable
data class LabelGroupGetResult(val state: String = "", val list: List<LabelGroup> = emptyList())

/** One row of the merged label list. */
@Serializable
data class LabelGroup(
    /** The path with case and Unicode form folded. */
    val id: String,
    val name: String,
    val path: String,
    val parentId: String? = null,
    val sortOrder: Int = 0,
    /** The first label's colour. */
    val color: String? = null,
    /** The person's own colour for the row, which wins over [color]. */
    val myColor: String? = null,
    val isHidden: Boolean = false,
    val mailboxes: List<LabelGroupMailbox> = emptyList(),
) {
    /** What the row is drawn in. */
    val shownColor: String?
        get() = myColor ?: color
}

@Serializable data class LabelGroupMailbox(val accountId: String, val mailboxId: String)

/**
 * `LabelGroup/set`: the person's own colour for a row and whether it is hidden, as the row's pencil
 * on the web sets them. Rows are never made or destroyed here; that is done to the Mailboxes.
 */
class LabelGroupSet(
    private val accountId: AccountId,
    private val groupId: String,
    /** A label colour, or null for the labels' own. Left out when [setsColor] is false. */
    private val myColor: String? = null,
    private val setsColor: Boolean = false,
    private val isHidden: Boolean? = null,
) : JmapMethod<LabelGroupSetResult> {

    override val name = "LabelGroup/set"

    override fun arguments(): JsonObject = buildJsonObject {
        put("accountId", accountId.value)
        putJsonObject("update") {
            putJsonObject(groupId) {
                if (setsColor) put("myColor", myColor)
                isHidden?.let { put("isHidden", it) }
            }
        }
    }

    override fun decode(json: Json, arguments: JsonObject): LabelGroupSetResult =
        json.decodeFromJsonElement(LabelGroupSetResult.serializer(), arguments)
}

@Serializable
data class LabelGroupSetResult(
    val updated: Map<String, JsonObject?> = emptyMap(),
    val notUpdated: Map<String, SetError> = emptyMap(),
)

/**
 * `LabelGroup/apply`: Label as, the label taken off, and Move to a row, one call per account.
 *
 * Each email is filed under its own account's label with the row's path, which the server makes
 * where the account owns its labels, so the app never picks the Mailbox. A move on a plain IMAP or
 * Outlook account with no such label needs a folder there that other mail apps see too: without
 * [makeFolder] the server does nothing and answers [LabelGroupApplyResult.folderNeeded].
 */
class LabelGroupApply(
    private val accountId: AccountId,
    private val groupId: String,
    private val emailIds: List<String>,
    private val action: Action,
    /** For a move: the Mailbox of the list the mail is moved from; the inbox when null. */
    private val fromMailboxId: String? = null,
    /** For a move: null to ask first, true to make the folder, false to leave that mail be. */
    private val makeFolder: Boolean? = null,
) : JmapMethod<LabelGroupApplyResult> {

    enum class Action(val wire: String) {
        ADD("add"),
        REMOVE("remove"),
        MOVE("move"),
    }

    override val name = "LabelGroup/apply"

    override fun arguments(): JsonObject = buildJsonObject {
        put("accountId", accountId.value)
        put("groupId", groupId)
        put("emailIds", buildJsonArray { emailIds.forEach { add(it) } })
        put("action", action.wire)
        fromMailboxId?.let { put("fromMailboxId", it) }
        makeFolder?.let { put("makeFolder", it) }
    }

    override fun decode(json: Json, arguments: JsonObject): LabelGroupApplyResult =
        json.decodeFromJsonElement(LabelGroupApplyResult.serializer(), arguments)
}

@Serializable
data class LabelGroupApplyResult(
    val accountId: String = "",
    val groupId: String = "",
    val applied: List<String> = emptyList(),
    val notApplied: Map<String, SetError> = emptyMap(),
    val folderNeeded: Boolean = false,
)
