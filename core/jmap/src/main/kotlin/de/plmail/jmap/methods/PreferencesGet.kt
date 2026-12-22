package de.plmail.jmap.methods

import de.plmail.jmap.protocol.JmapMethod
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * `Preferences/get`: what the app acts on of a person's settings, which are one object of the
 * server's and not an account's. A property an older server does not have is null.
 */
class PreferencesGet : JmapMethod<PreferencesGetResult> {

    override val name = "Preferences/get"

    override fun arguments(): JsonObject = buildJsonObject { put("ids", JsonNull) }

    override fun decode(json: Json, arguments: JsonObject): PreferencesGetResult =
        json.decodeFromJsonElement(PreferencesGetResult.serializer(), arguments)
}

@Serializable data class PreferencesGetResult(val list: List<JmapPreferences> = emptyList())

@Serializable
data class JmapPreferences(
    /** How long a send is held so it can be called off, in seconds; 0 is Off (pl_mail#1228). */
    val undoSendSeconds: Int? = null,
    /** Whether Reply all comes before Reply where both are offered (pl_mail#1139). */
    val replyAllByDefault: Boolean? = null,
    /** Which message of an open conversation comes first (pl_mail#976). */
    val newestFirst: Boolean? = null,
)
