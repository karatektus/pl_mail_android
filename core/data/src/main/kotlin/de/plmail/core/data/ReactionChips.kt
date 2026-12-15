package de.plmail.core.data

import de.plmail.jmap.mail.ReactionChip
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * The chips under a message (#237), to and from the JSON `EmailEntity.reactionsJson` keeps.
 *
 * A broken value reads as no chips rather than failing the reader: the next sync writes the row
 * again with the server's answer.
 */
object ReactionChips {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(ReactionChip.serializer())

    fun encode(chips: List<ReactionChip>): String = json.encodeToString(serializer, chips)

    fun decode(stored: String?): List<ReactionChip> =
        stored?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()
}
