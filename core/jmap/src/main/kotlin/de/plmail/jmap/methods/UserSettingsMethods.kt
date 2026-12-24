package de.plmail.jmap.methods

import de.plmail.jmap.protocol.JmapMethod
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * `UserSettings/get`: every setting of the web, described so it can be drawn without knowing it
 * (#234, pl_mail#1030). One list per person, so there is no `accountId`.
 *
 * [ids] asks for those settings alone; null for all of them.
 */
class UserSettingsGet(private val ids: List<String>? = null) : JmapMethod<UserSettingsGetResult> {

    override val name = "UserSettings/get"

    override fun arguments(): JsonObject = buildJsonObject {
        if (ids == null) put("ids", JsonNull)
        else put("ids", buildJsonArray { ids.forEach { add(it) } })
    }

    override fun decode(json: Json, arguments: JsonObject): UserSettingsGetResult =
        json.decodeFromJsonElement(UserSettingsGetResult.serializer(), arguments)
}

@Serializable
data class UserSettingsGetResult(
    val state: String = "",
    val list: List<UserSetting> = emptyList(),
    val tree: List<SettingsAreaNode> = emptyList(),
)

/** One of the web's areas, its pages in the web's order. */
@Serializable
data class SettingsAreaNode(
    val id: String,
    val label: String = "",
    val pages: List<SettingsPageNode> = emptyList(),
)

@Serializable
data class SettingsPageNode(
    val id: String,
    val label: String = "",
    val visible: Boolean = true,
    val cards: List<SettingsCardNode> = emptyList(),
)

@Serializable data class SettingsCardNode(val id: String, val label: String = "")

/**
 * One setting. [type] stays the server's word: one this app does not know is drawn as a link to
 * [url], so a later server's new kind still has its row.
 */
@Serializable
data class UserSetting(
    val id: String,
    val area: String = "",
    val page: String = "",
    val card: String = "",
    val type: String = LINK,
    val label: String = "",
    val hint: String? = null,
    val keywords: String? = null,
    val visible: Boolean = true,
    val url: String? = null,
    /** [JsonNull] is a value of its own ("Never"), where [nullable] says so. */
    val value: JsonElement = JsonNull,
    val default: JsonElement = JsonNull,
    val enabled: Boolean = true,
    val disabledReason: String? = null,
    val nullable: Boolean = false,
    val nullLabel: String? = null,
    val options: List<SettingOption> = emptyList(),
    val min: Double? = null,
    val max: Double? = null,
    val step: Double? = null,
    val unit: String? = null,
    val maxLength: Int? = null,
    val multiline: Boolean = false,
    /** The editor a link asks for, by the server's name for it; null where only the web has one. */
    val screen: String? = null,
) {
    companion object {
        const val BOOLEAN = "boolean"
        const val CHOICE = "choice"
        const val NUMBER = "number"
        const val TEXT = "text"
        const val COLOR = "color"
        const val LINK = "link"
    }
}

@Serializable
data class SettingOption(
    val value: JsonElement = JsonNull,
    val label: String = "",
    val hint: String? = null,
)

/** `UserSettings/set` for one setting. The server judges the value; the app sends what was put. */
class UserSettingsSet(private val id: String, private val value: JsonElement) :
    JmapMethod<UserSettingsSetResult> {

    override val name = "UserSettings/set"

    override fun arguments(): JsonObject = buildJsonObject {
        putJsonObject("update") { putJsonObject(id) { put("value", value) } }
    }

    override fun decode(json: Json, arguments: JsonObject): UserSettingsSetResult =
        json.decodeFromJsonElement(UserSettingsSetResult.serializer(), arguments)
}

@Serializable
data class UserSettingsSetResult(
    val state: String? = null,
    /** An object with the stored `value` where the server kept something else than was sent. */
    val updated: Map<String, JsonObject?>? = null,
    val notUpdated: Map<String, SetError>? = null,
)
