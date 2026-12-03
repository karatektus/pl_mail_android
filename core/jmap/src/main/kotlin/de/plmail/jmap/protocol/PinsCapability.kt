package de.plmail.jmap.protocol

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Pinned conversations and emails (#105, pl_mail#654): the user's own choices, at the top of the
 * Session only, as of the Session.
 *
 * - [reminderAt] is how many pins the user wants before being asked "pin anyway?"; 0 never asks.
 *   The server never refuses a pin over it, so asking is the app's to do.
 * - [durationDays] is how long a pin lasts, null for forever; the server applies it.
 * - [keepOnMove] says whether a moved email keeps its pin; the server applies that too.
 * - [pinnedCount] is how many the user has, conversations and emails together.
 */
data class PinsCapability(
    val reminderAt: Int = 0,
    val durationDays: Int? = null,
    val keepOnMove: Boolean = false,
    val pinnedCount: Int = 0,
) {
    companion object {
        fun from(json: JsonObject): PinsCapability =
            PinsCapability(
                reminderAt = (json["reminderAt"] as? JsonPrimitive)?.intOrNull ?: 0,
                durationDays =
                    (json["durationDays"] as? JsonPrimitive)
                        ?.takeUnless { it is JsonNull }
                        ?.intOrNull,
                keepOnMove = (json["keepOnMove"] as? JsonPrimitive)?.booleanOrNull ?: false,
                pinnedCount = (json["pinnedCount"] as? JsonPrimitive)?.intOrNull ?: 0,
            )
    }
}
