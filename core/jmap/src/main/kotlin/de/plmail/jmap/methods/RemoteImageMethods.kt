package de.plmail.jmap.methods

import de.plmail.jmap.protocol.JmapMethod
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One entry of the web's "Always show images from this sender" list (#57, pl_mail#934): an address,
 * a pattern with `*` in its local part, or `*@domain`, as [kind] says.
 */
@Serializable
data class TrustedImageSender(
    val id: String = "",
    val address: String,
    val kind: String = ADDRESS,
) {

    /** Whether this entry lets [sender]'s images load, by the server's own rules. */
    fun trusts(sender: String): Boolean {
        val address = sender.trim().lowercase()
        if (address.isEmpty()) return false

        return when (kind) {
            DOMAIN -> address.substringAfterLast('@', "") == this.address.removePrefix("*@")
            PATTERN ->
                Regex(this.address.split('*').joinToString(".*") { Regex.escape(it) })
                    .matches(address)
            else -> address == this.address
        }
    }

    companion object {
        const val ADDRESS = "address"
        const val PATTERN = "pattern"
        const val DOMAIN = "domain"
    }
}

/** `TrustedImageSender/get`: the whole list, which is the user's and not an account's. */
class TrustedImageSenderGet : JmapMethod<TrustedImageSenderGetResult> {

    override val name = "TrustedImageSender/get"

    override fun arguments(): JsonObject = buildJsonObject { put("ids", JsonNull) }

    override fun decode(json: Json, arguments: JsonObject): TrustedImageSenderGetResult =
        json.decodeFromJsonElement(TrustedImageSenderGetResult.serializer(), arguments)
}

@Serializable
data class TrustedImageSenderGetResult(
    val state: String = "",
    val list: List<TrustedImageSender> = emptyList(),
)

/**
 * `TrustedImageSender/set`: [trust] an address, and plMail's `distrust`, the reader's "Stop
 * showing", which removes whatever trusts the sender — its domain and patterns included.
 */
class TrustedImageSenderSet(
    private val trust: List<String> = emptyList(),
    private val distrust: List<String> = emptyList(),
) : JmapMethod<TrustedImageSenderSetResult> {

    override val name = "TrustedImageSender/set"

    override fun arguments(): JsonObject = buildJsonObject {
        if (trust.isNotEmpty()) {
            put(
                "create",
                buildJsonObject {
                    trust.forEachIndexed { index, address ->
                        put("t$index", buildJsonObject { put("address", address) })
                    }
                },
            )
        }

        if (distrust.isNotEmpty()) {
            put("distrust", buildJsonArray { distrust.forEach { add(it) } })
        }
    }

    override fun decode(json: Json, arguments: JsonObject): TrustedImageSenderSetResult =
        json.decodeFromJsonElement(TrustedImageSenderSetResult.serializer(), arguments)
}

@Serializable
data class TrustedImageSenderSetResult(
    val newState: String = "",
    val notCreated: Map<String, SetError> = emptyMap(),
    val destroyed: List<String> = emptyList(),
)
