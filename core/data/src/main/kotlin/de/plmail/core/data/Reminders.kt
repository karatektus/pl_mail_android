package de.plmail.core.data

import java.time.LocalDate
import java.time.format.DateTimeParseException

/**
 * A calendar or task reminder the server pushed: the one kind of push that is the news itself.
 *
 * Everything else that arrives says only that a state token moved and leaves the app to ask what
 * changed. A reminder cannot work that way — one that makes you open the app to find out what it is
 * about is not a reminder — so it carries its own words, which is also why it only ever reaches
 * this app sealed, or through a UnifiedPush distributor that was handed ciphertext.
 *
 * - [title] and [body] are the server's wording, already in the user's language.
 * - [tag] names one alert for one occurrence of one event. A redelivery carries the same tag and
 *   must replace the notification rather than add a second.
 * - [url] is the web app's path for the occurrence's day, `/calendar/day/2026-10-16`. The app reads
 *   the date out of it, [day], and opens its own calendar there.
 * - [taskId] is set on a task's reminder (#130): the task's JMAP id, which the server sends beside
 *   the calendar's fields so a tap can open the task itself. [url] is then the web's `/tasks`.
 */
data class Reminder(
    val title: String,
    val body: String,
    val tag: String,
    val url: String? = null,
    val taskId: String? = null,
) {

    /**
     * The day the reminder is about, or null when the server sent no date the app can read — in
     * which case a tap opens the calendar wherever it is.
     *
     * The occurrence's day and not the series' (the server picks it), which is the point: a
     * reminder about Thursday's meeting opens on Thursday.
     */
    val day: LocalDate?
        get() {
            val date = url?.let { DAY_PATH.find(it) }?.groupValues?.get(1) ?: return null

            return try {
                LocalDate.parse(date)
            } catch (_: DateTimeParseException) {
                null
            }
        }

    private companion object {
        val DAY_PATH = Regex("/calendar/day/(\\d{4}-\\d{2}-\\d{2})(?:[/?#]|$)")
    }
}

/**
 * Told when a reminder arrives.
 *
 * Declared here and implemented in `:core:notifications`, the way [NewMailListener] is and for the
 * same reason: this module knows a reminder arrived and nothing about drawing one, and a build
 * without the notifications module still receives pushes — it simply says nothing.
 */
interface ReminderListener {
    suspend fun onReminder(reminder: Reminder)
}

/**
 * A newer plMail build than the one the server runs, pushed to administrators (pl_mail's
 * `UpdateNotifier`).
 *
 * The same shape as a reminder and sealed the same way, but about the server rather than the diary:
 * [url] is a path on the web app, the Admin → Updates page, which says what changed. [tag] names
 * the build, so a redelivery replaces the notification.
 */
data class ServerUpdate(val title: String, val body: String, val tag: String, val url: String?)

/** Told when the server says a newer build is out. Implemented where [ReminderListener] is. */
interface ServerUpdateListener {
    suspend fun onServerUpdate(update: ServerUpdate)
}
