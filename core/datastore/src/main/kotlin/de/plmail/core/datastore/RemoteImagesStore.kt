package de.plmail.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * The server's remote-image choices, as last read (#57): whether it keeps them at all, the user's
 * "always show images" switch, and the trusted senders, each as `kind` and `address`.
 *
 * Kept so a message opened offline loads the images it would online. Nothing here is the phone's
 * own: a server without the list clears it, and the reader asks per message, as before.
 */
data class RemoteImagePrefs(
    val isAvailable: Boolean = false,
    val alwaysShow: Boolean = false,
    /** `kind` to `address`. */
    val trusted: List<Pair<String, String>> = emptyList(),
)

@Singleton
class RemoteImagesStore @Inject constructor(private val preferences: DataStore<Preferences>) {

    val prefs: Flow<RemoteImagePrefs> =
        preferences.data
            .map { stored ->
                RemoteImagePrefs(
                    isAvailable = stored[AVAILABLE] == true,
                    alwaysShow = stored[ALWAYS] == true,
                    trusted =
                        stored[TRUSTED]
                            .orEmpty()
                            .split('\n')
                            .filter { '|' in it }
                            .map { it.substringBefore('|') to it.substringAfter('|') },
                )
            }
            .distinctUntilChanged()

    suspend fun current(): RemoteImagePrefs = prefs.first()

    suspend fun setServer(alwaysShow: Boolean, trusted: List<Pair<String, String>>) {
        preferences.edit { store ->
            store[AVAILABLE] = true
            store[ALWAYS] = alwaysShow
            store[TRUSTED] = trusted.joinToString("\n") { (kind, address) -> "$kind|$address" }
        }
    }

    /** The server keeps no list: every message asks again, as before #57. */
    suspend fun clear() {
        preferences.edit { store ->
            store.remove(AVAILABLE)
            store.remove(ALWAYS)
            store.remove(TRUSTED)
        }
    }

    private companion object {
        val AVAILABLE = booleanPreferencesKey("remote_images.available")
        val ALWAYS = booleanPreferencesKey("remote_images.always")
        val TRUSTED = stringPreferencesKey("remote_images.trusted")
    }
}
