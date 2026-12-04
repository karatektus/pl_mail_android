package de.plmail.jmap.methods

import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.JmapMethod
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One request to a model on the server (#184, pl_mail#946): writing help, a summary, a translation
 * — every AI feature is one of these, told apart by [feature]. The server makes the call and keeps
 * the host and model; the phone polls.
 */
@Serializable
data class AiJob(
    val id: String = "",
    val feature: String = "",
    /** `waiting` (the model is loading or reading), `generating`, `done` or `failed`. */
    val status: String = WAITING,
    /** What the model has written so far; the result's own text once done. */
    val text: String = "",
    /** The feature's answer once done: its shape is the feature's own. */
    val result: JsonObject? = null,
    /** A kind such as `timeout`, `unreachable`, `no_answer` or `notStored`, when failed. */
    val error: String? = null,
) {
    val isFinished: Boolean
        get() = status == DONE || status == FAILED

    /**
     * The result's plain values as text — `"true"`, a language name, the text itself — for screens
     * that read a feature's answer without depending on a JSON library.
     */
    val resultFields: Map<String, String>
        get() =
            result
                ?.mapNotNull { (name, value) ->
                    (value as? JsonPrimitive)
                        ?.takeUnless { it is JsonNull }
                        ?.let { name to it.content }
                }
                ?.toMap()
                .orEmpty()

    companion object {
        const val WAITING = "waiting"
        const val GENERATING = "generating"
        const val DONE = "done"
        const val FAILED = "failed"
    }
}

/**
 * `AiJob/set` creating one job: [feature] with its [input], under [accountId], whose ids the input
 * names. [onlyStored] never asks the model, only answers what the server already has.
 */
class AiJobCreate(
    private val accountId: AccountId,
    private val feature: String,
    private val input: JsonObject,
    private val onlyStored: Boolean = false,
) : JmapMethod<AiJobSetResult> {

    override val name = "AiJob/set"

    override fun arguments(): JsonObject = buildJsonObject {
        put("accountId", accountId.value)
        put(
            "create",
            buildJsonObject {
                put(
                    CREATION_ID,
                    buildJsonObject {
                        put("feature", feature)
                        put("input", input)
                        if (onlyStored) put("onlyStored", true)
                    },
                )
            },
        )
    }

    override fun decode(json: Json, arguments: JsonObject): AiJobSetResult =
        json.decodeFromJsonElement(AiJobSetResult.serializer(), arguments)

    companion object {
        const val CREATION_ID = "job"
    }
}

/** `AiJob/set` destroying: stops [ids], so the model call is dropped and nothing is stored. */
class AiJobStop(private val accountId: AccountId, private val ids: List<String>) :
    JmapMethod<AiJobSetResult> {

    override val name = "AiJob/set"

    override fun arguments(): JsonObject = buildJsonObject {
        put("accountId", accountId.value)
        put("destroy", buildJsonArray { ids.forEach { add(it) } })
    }

    override fun decode(json: Json, arguments: JsonObject): AiJobSetResult =
        json.decodeFromJsonElement(AiJobSetResult.serializer(), arguments)
}

@Serializable
data class AiJobSetResult(
    val created: Map<String, AiJob>? = null,
    val notCreated: Map<String, SetError>? = null,
    val destroyed: List<String>? = null,
)

/** `AiJob/get`: how far [ids] have got. */
class AiJobGet(private val accountId: AccountId, private val ids: List<String>) :
    JmapMethod<AiJobGetResult> {

    override val name = "AiJob/get"

    override fun arguments(): JsonObject = buildJsonObject {
        put("accountId", accountId.value)
        put("ids", buildJsonArray { ids.forEach { add(it) } })
    }

    override fun decode(json: Json, arguments: JsonObject): AiJobGetResult =
        json.decodeFromJsonElement(AiJobGetResult.serializer(), arguments)
}

@Serializable
data class AiJobGetResult(
    val list: List<AiJob> = emptyList(),
    val notFound: List<String> = emptyList(),
)
