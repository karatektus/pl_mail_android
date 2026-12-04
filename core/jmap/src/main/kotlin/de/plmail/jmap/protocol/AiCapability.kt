package de.plmail.jmap.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * What `urn:plmail:params:jmap:ai` says (#184, pl_mail#946): one entry per feature this person may
 * use, each with what the app needs to offer it. Kept as the server's objects, so a feature added
 * on the server later reaches [features] without this class learning about it; the three the app
 * knows have typed readers.
 */
data class AiCapability(val features: Map<String, JsonObject> = emptyMap()) {

    /** Writing help in the composer, or null when it is off. */
    val writing: Writing?
        get() =
            features[WRITING]?.let { json ->
                Writing(
                    tasks =
                        (json["tasks"] as? JsonArray)
                            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                            .orEmpty(),
                    systemPrompt =
                        (json["systemPrompt"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                )
            }

    /** Summaries of a conversation. */
    val summary: Summary?
        get() =
            features[SUMMARY]?.let { json ->
                Summary(
                    minMessages =
                        (json["minMessages"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 2
                )
            }

    /** Translating a message. */
    val translation: Translation?
        get() =
            features[TRANSLATION]?.let { json ->
                Translation(language = (json["language"] as? JsonPrimitive)?.contentOrNull)
            }

    data class Writing(val tasks: List<String>, val systemPrompt: String)

    data class Summary(val minMessages: Int)

    /** [language] is the person's choice on the web, or null for the app's own. */
    data class Translation(val language: String?)

    companion object {
        const val WRITING = "writing"
        const val SUMMARY = "summary"
        const val TRANSLATION = "translation"

        fun from(json: JsonObject): AiCapability =
            AiCapability(
                features =
                    (json["features"] as? JsonObject)
                        ?.mapNotNull { (name, value) -> (value as? JsonObject)?.let { name to it } }
                        ?.toMap()
                        .orEmpty()
            )
    }
}
