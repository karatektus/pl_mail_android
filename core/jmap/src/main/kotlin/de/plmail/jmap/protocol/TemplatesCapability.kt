package de.plmail.jmap.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The session's `urn:plmail:params:jmap:templates` object (pl_mail#26): the variables a template
 * may contain and the settings a date variable takes.
 *
 * Read rather than hardcoded, because the server owns the vocabulary. A variable the editor offered
 * that the server does not know is stored as ordinary text and inserted as written — "{{whatever}}"
 * in somebody's mail — so the picker offers exactly what is listed here. The defaults are what the
 * server sends today, for a capability object that leaves a field out.
 */
data class TemplatesCapability(
    val variables: List<TemplateVariable> = DEFAULT_VARIABLES,
    /** The named formats a date variable's `format` may take; `pattern:<ICU>` is always allowed. */
    val dateFormats: List<String> = listOf("short", "medium", "long", "full", "weekday", "iso"),
    /** The units of a date's `offset`: days, weeks, months. */
    val dateOffsetUnits: List<String> = listOf("d", "w", "m"),
    val maxNameLength: Int = 255,
) {
    companion object {
        val DEFAULT_VARIABLES =
            listOf(
                TemplateVariable("recipient.first_name", "recipient", "recipient"),
                TemplateVariable("recipient.name", "recipient", "recipient"),
                TemplateVariable("recipient.email", "recipient", "recipient"),
                TemplateVariable("sender.name", "sender", "server"),
                TemplateVariable("sender.email", "sender", "server"),
                TemplateVariable("signature", "sender", "server"),
                TemplateVariable("date", "date", "server"),
            )

        fun from(json: JsonObject): TemplatesCapability {
            val defaults = TemplatesCapability()

            fun strings(key: String): List<String>? =
                (json[key] as? JsonArray)
                    ?.mapNotNull { it.textOrNull() }
                    ?.takeIf { it.isNotEmpty() }

            val variables =
                (json["variables"] as? JsonArray)
                    ?.mapNotNull { element ->
                        val item = element as? JsonObject ?: return@mapNotNull null
                        val name = item["name"]?.textOrNull() ?: return@mapNotNull null

                        TemplateVariable(
                            name = name,
                            group = item["group"]?.textOrNull().orEmpty(),
                            filledBy = item["filledBy"]?.textOrNull().orEmpty(),
                        )
                    }
                    ?.takeIf { it.isNotEmpty() }

            return TemplatesCapability(
                variables = variables ?: defaults.variables,
                dateFormats = strings("dateFormats") ?: defaults.dateFormats,
                dateOffsetUnits = strings("dateOffsetUnits") ?: defaults.dateOffsetUnits,
                maxNameLength =
                    json["maxNameLength"]?.textOrNull()?.toIntOrNull() ?: defaults.maxNameLength,
            )
        }
    }
}

/**
 * One variable a template may hold, as `{{name}}`.
 *
 * [filledBy] says who answers it. `server` variables are filled in by `Template/render`;
 * `recipient` ones only when the render was given a recipient who can answer them, and otherwise
 * come back open — see `TemplateRendered.openVariables`.
 */
data class TemplateVariable(val name: String, val group: String, val filledBy: String) {
    val isRecipient: Boolean
        get() = filledBy == "recipient"
}

private fun kotlinx.serialization.json.JsonElement.textOrNull(): String? =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.takeIf { it.isNotBlank() }
