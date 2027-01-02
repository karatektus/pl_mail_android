package de.plmail.jmap.mail

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A sort key. The server refuses one it does not know rather than ignoring it, so [RELEVANCE] is
 * only sent to an account whose `emailQuerySortOptions` lists it.
 */
enum class SortProperty(val wire: String) {
    RECEIVED_AT("receivedAt"),
    FROM("from"),
    TO("to"),
    SUBJECT("subject"),
    SIZE("size"),

    /** How well the mail matches the filter's text, best first (pl_mail#1402). */
    RELEVANCE("relevance"),
}

data class Comparator(val property: SortProperty, val isAscending: Boolean = false) {
    fun toJson(): JsonObject = buildJsonObject {
        put("property", property.wire)
        put("isAscending", isAscending)
    }

    companion object {
        /** Newest first — the order every mail list wants. */
        val NEWEST_FIRST = Comparator(SortProperty.RECEIVED_AT, isAscending = false)

        /**
         * Oldest first, which no list wants.
         *
         * It exists to ask one question: what is the earliest message this server actually holds?
         * Paired with `limit: 1` that is a single cheap query, and it is the only honest way to
         * tell someone their search found nothing because the mail was never synced.
         */
        val OLDEST_FIRST = Comparator(SortProperty.RECEIVED_AT, isAscending = true)

        /** Best match first; the server puts newest first among equal matches. */
        val MOST_RELEVANT = Comparator(SortProperty.RELEVANCE, isAscending = false)
    }
}
