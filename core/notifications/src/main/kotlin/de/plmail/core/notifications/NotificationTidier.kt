package de.plmail.core.notifications

import android.app.Notification
import android.content.Context
import android.os.Bundle
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import de.plmail.core.data.ActionTarget
import de.plmail.core.data.ApplicationScope
import de.plmail.core.data.DealtWith
import de.plmail.core.data.NewMessage
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch

/**
 * Takes a mail's notification down once the mail is read or gone (#245), whichever way that
 * happened: in the app, from another notification, or in the browser and synced here.
 */
@Singleton
class NotificationTidier
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val dealtWith: DealtWith,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    private var following: Job? = null

    /** Called once, from the application object. */
    fun start() {
        if (following?.isActive == true) return

        following = scope.launch {
            dealtWith.changes.conflate().collect {
                runCatching { tidy() }
                // A sync writes many rows one after another; once for the lot is enough.
                delay(SETTLE_MILLIS)
            }
        }
    }

    internal suspend fun tidy() {
        val manager = NotificationManagerCompat.from(context)
        val posted = runCatching {
            manager.activeNotifications
        }
            .getOrDefault(emptyList())
            .mapNotNull { shown -> shown.conversation()?.let { it to shown.id } }

        if (posted.isEmpty()) return

        val done = dealtWith.among(posted.map { it.first })

        posted.filter { it.first in done }.forEach { manager.cancel(it.second) }
        done.map { it.accountKey }.distinct().forEach { tidySummary(context, manager, it) }
    }

    private companion object {
        const val SETTLE_MILLIS = 500L
    }
}

/** Marks a notification with the conversation it is about, for [NotificationTidier]. */
internal fun conversationExtras(message: NewMessage): Bundle =
    Bundle().apply {
        putString(EXTRA_ACCOUNT_KEY, message.accountKey)
        putString(EXTRA_THREAD_ID, message.threadId)
    }

private fun StatusBarNotification.conversation(): ActionTarget? {
    val extras: Bundle = notification.extras ?: return null
    val account = extras.getString(EXTRA_ACCOUNT_KEY) ?: return null
    val thread = extras.getString(EXTRA_THREAD_ID) ?: return null
    // An answer on its way out is not finished with by its mail being read.
    val isBusy = notification.flags and Notification.FLAG_ONGOING_EVENT != 0

    return if (isBusy) null else ActionTarget(account, thread)
}

private const val EXTRA_ACCOUNT_KEY = "de.plmail.account"
private const val EXTRA_THREAD_ID = "de.plmail.thread"
