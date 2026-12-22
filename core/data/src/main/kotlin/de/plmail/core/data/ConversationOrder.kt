package de.plmail.core.data

import de.plmail.core.datastore.ReaderPrefsStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Which way round an open conversation is drawn (#192): the person's choice on the server
 * (pl_mail#976), or what this phone was set to where the server does not publish one.
 */
@Singleton
class ConversationOrderRepository
@Inject
constructor(store: ReaderPrefsStore, preferences: ServerPreferencesRepository) {

    val newestFirst: Flow<Boolean> =
        combine(store.newestFirst, preferences.prefs) { local, server ->
                server.newestFirst ?: local
            }
            .distinctUntilChanged()
}
