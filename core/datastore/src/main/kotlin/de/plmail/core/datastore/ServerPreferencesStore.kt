package de.plmail.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The person's settings on the server that the app acts on, as last read. Kept so they hold
 * offline; none is the phone's own.
 *
 * [newestFirst] is null from a server that does not publish it. [undoSendSeconds] is null from a
 * server that has no such setting, and 0 where undo is Off.
 */
data class ServerPreferences(
    val undoSendSeconds: Int? = null,
    val replyAllByDefault: Boolean = false,
    val newestFirst: Boolean? = null,
)

@Singleton
class ServerPreferencesStore @Inject constructor(private val preferences: DataStore<Preferences>) {

    val prefs: Flow<ServerPreferences> =
        preferences.data
            .map { stored ->
                ServerPreferences(
                    undoSendSeconds = stored[UNDO_SEND],
                    replyAllByDefault = stored[REPLY_ALL] == true,
                    newestFirst = stored[NEWEST_FIRST],
                )
            }
            .distinctUntilChanged()

    suspend fun set(prefs: ServerPreferences) {
        preferences.edit { store ->
            val seconds = prefs.undoSendSeconds
            if (seconds == null) store.remove(UNDO_SEND) else store[UNDO_SEND] = seconds
            store[REPLY_ALL] = prefs.replyAllByDefault
            val newest = prefs.newestFirst
            if (newest == null) store.remove(NEWEST_FIRST) else store[NEWEST_FIRST] = newest
        }
    }

    private companion object {
        val UNDO_SEND = intPreferencesKey("server_prefs.undo_send_seconds")
        val NEWEST_FIRST = booleanPreferencesKey("server_prefs.newest_first")
        val REPLY_ALL = booleanPreferencesKey("server_prefs.reply_all_by_default")
    }
}
