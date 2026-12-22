package de.plmail.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * How an open conversation is drawn (#192), as chosen on this phone before the server published the
 * person's choice. Read for a server that still does not; nothing writes it any more.
 */
@Singleton
class ReaderPrefsStore @Inject constructor(private val preferences: DataStore<Preferences>) {

    val newestFirst: Flow<Boolean> =
        preferences.data
            .map { it[NEWEST_FIRST] ?: false }
            // The file behind this also holds the credential and the push state.
            .distinctUntilChanged()

    suspend fun setNewestFirst(newestFirst: Boolean) {
        preferences.edit { it[NEWEST_FIRST] = newestFirst }
    }

    private companion object {
        val NEWEST_FIRST = booleanPreferencesKey("reader_newest_first")
    }
}
