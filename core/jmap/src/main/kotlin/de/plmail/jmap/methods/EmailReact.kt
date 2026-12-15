package de.plmail.jmap.methods

import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.EmailId
import de.plmail.jmap.protocol.JmapMethod
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * `Email/react` (#237, pl_mail#1151): the server builds and sends a Gmail reaction to [emailId] — a
 * reply to everybody on it — and names the reaction's own email.
 *
 * Needs [de.plmail.jmap.protocol.Capability.USING_REACTIONS]. The app does not check whether it
 * may: `Email/get`'s `canReact` said so, and a refusal comes back as `forbidden`, with the reason
 * in its description, or `invalidArguments` for anything that is not one emoji.
 */
class EmailReact(
    private val accountId: AccountId,
    private val emailId: EmailId,
    private val emoji: String,
) : JmapMethod<EmailReactResult> {

    override val name = "Email/react"

    override fun arguments(): JsonObject = buildJsonObject {
        put("accountId", accountId.value)
        put("emailId", emailId.value)
        put("emoji", emoji)
    }

    override fun decode(json: Json, arguments: JsonObject): EmailReactResult =
        json.decodeFromJsonElement(EmailReactResult.serializer(), arguments)
}

@Serializable
data class EmailReactResult(
    val accountId: String = "",
    /** The reaction's own email, which arrives in the next `Email/changes` like any other. */
    val emailId: EmailId? = null,
    val newState: String = "",
)
