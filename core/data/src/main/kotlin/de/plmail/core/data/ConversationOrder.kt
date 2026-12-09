package de.plmail.core.data

import de.plmail.core.datastore.ReaderPrefsStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

/**
 * Which way round an open conversation is drawn (#192): oldest first, the default, or newest first,
 * as the web offers under Settings → Reading & writing → Reading (pl_mail#976).
 */
@Singleton
class ConversationOrderRepository @Inject constructor(private val store: ReaderPrefsStore) {

    val newestFirst: Flow<Boolean> = store.newestFirst

    suspend fun setNewestFirst(newestFirst: Boolean) = store.setNewestFirst(newestFirst)
}
