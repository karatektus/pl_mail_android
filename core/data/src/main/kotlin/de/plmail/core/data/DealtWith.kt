package de.plmail.core.data

import de.plmail.core.database.PlMailDatabase
import de.plmail.core.database.StoreKey
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

/**
 * Which conversations no longer want attention: read, deleted, or thrown away — on this phone or
 * anywhere else, once a sync has brought it here (#245).
 *
 * What the notifications are taken down by. Read off the cache rather than told by each action, so
 * a mail read in the browser and one read in the app are the same case.
 */
@Singleton
class DealtWith @Inject constructor(private val database: PlMailDatabase) {

    /**
     * Conversations that have been in the cache since the app started. A push can announce a mail
     * before the sync has stored it, so only one that was here can be said to have gone.
     */
    private val met = mutableSetOf<ActionTarget>()

    /** Emits at the start and after every change to a conversation. */
    val changes: Flow<Unit> = database.threads().observeChanges()

    /** Of [threads], given as account key and thread id, the ones that are dealt with. */
    suspend fun among(threads: List<ActionTarget>): Set<ActionTarget> =
        threads.filterTo(mutableSetOf()) { target ->
            val row =
                database.threads().byUid(StoreKey.objectKey(target.accountKey, target.threadId))

            if (row != null) met += target

            when {
                // Deleted for good, or of an account that has been signed out.
                row == null -> target in met
                !row.isUnread -> true
                else -> {
                    val gone = GONE.mapNotNull {
                        database.mailboxes().byRole(target.accountKey, it)?.labelKey()
                    }
                    val carried = row.labelKeys.split(",").filter(String::isNotBlank)

                    carried.isNotEmpty() && carried.all { it in gone }
                }
            }
        }

    private companion object {
        val GONE = listOf(TRASH_ROLE, "junk")
    }
}
