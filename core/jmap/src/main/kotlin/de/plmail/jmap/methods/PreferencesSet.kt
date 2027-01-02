package de.plmail.jmap.methods

import de.plmail.jmap.protocol.JmapMethod
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * `Preferences/set`: changes some of a person's settings, which are one object of the server's
 * (`singleton`) and not an account's. The server checks the patch whole: a value it does not take
 * comes back in [PreferencesSetResult.notUpdated] and nothing of the patch is written.
 */
class PreferencesSet(private val patch: Map<String, JsonElement>) :
    JmapMethod<PreferencesSetResult> {

    override val name = "Preferences/set"

    override fun arguments(): JsonObject = buildJsonObject {
        putJsonObject("update") {
            putJsonObject(SINGLETON) { patch.forEach { (key, value) -> put(key, value) } }
        }
    }

    override fun decode(json: Json, arguments: JsonObject): PreferencesSetResult =
        json.decodeFromJsonElement(PreferencesSetResult.serializer(), arguments)

    private companion object {
        const val SINGLETON = "singleton"
    }
}

@Serializable
data class PreferencesSetResult(
    val newState: String? = null,
    val notUpdated: Map<String, SetError> = emptyMap(),
)
