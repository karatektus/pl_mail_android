package de.plmail.core.data

import de.plmail.core.database.PlMailDatabase
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whether pinning is offered here, and whether to ask "Pin anyway?" first (#105).
 *
 * The server never refuses a pin: the user's `reminderAt` is a count past which they wanted to be
 * asked, and asking is the app's job. `pinnedCount` is as of the Session, so the phone's own count
 * of pinned conversations is taken as well and the larger believed — a pin made a minute ago on
 * this phone is not in a Session read an hour ago.
 */
@Singleton
class Pins
@Inject
constructor(private val clients: AccountClients, private val database: PlMailDatabase) {

    /** Whether the server offers pins at all. Without them, pinning is hidden. */
    suspend fun offered(): Boolean = runCatching {
        clients.current()?.session()?.pins != null
    }
        .getOrDefault(false)

    /** Whether to ask "Pin anyway?" before pinning one more. */
    suspend fun asksFirst(): Boolean {
        val pins = runCatching { clients.current()?.session()?.pins }.getOrNull() ?: return false
        if (pins.reminderAt <= 0) return false

        return maxOf(pins.pinnedCount, database.threads().pinnedCount()) >= pins.reminderAt
    }

    /** How many the user has, for the question's wording. */
    suspend fun count(): Int {
        val pins = runCatching { clients.current()?.session()?.pins }.getOrNull()

        return maxOf(pins?.pinnedCount ?: 0, database.threads().pinnedCount())
    }
}
