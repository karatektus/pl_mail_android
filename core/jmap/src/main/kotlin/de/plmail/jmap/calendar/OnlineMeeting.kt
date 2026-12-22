package de.plmail.jmap.calendar

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The call an event is held in, as the server read it out of the invitation (#214).
 *
 * `plmail.org:onlineMeeting`. Nothing on the device parses an invitation: the server's reader is
 * the only one, so the web and the phone always offer the same call.
 */
@Serializable
data class OnlineMeeting(
    /** `teams`, `zoom`, `meet`, `webex`, `goto`, `jitsi`, `nextcloud` or `other`. */
    val provider: String? = null,
    val joinUrl: String? = null,
    val meetingId: String? = null,
    val passcode: String? = null,
    val conferenceId: String? = null,
    val dialIns: List<DialIn> = emptyList(),
    val links: List<MeetingLink> = emptyList(),
    /**
     * What the organiser wrote, without the service's own block. Shown in place of the event's
     * description, which stays the full text.
     */
    val description: String? = null,
) {
    fun encode(): String = JSON.encodeToString(serializer(), this)

    companion object {
        const val PROPERTY = "plmail.org:onlineMeeting"

        private val JSON = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }

        fun decode(stored: String?): OnlineMeeting? = stored?.let {
            runCatching { JSON.decodeFromString(serializer(), it) }.getOrNull()
        }
    }
}

@Serializable
data class DialIn(
    val number: String = "",
    /** Dials straight into the call, conference ID included. */
    val telUri: String? = null,
    val place: String? = null,
)

@Serializable data class MeetingLink(val label: String = "", val url: String = "")
