package de.plmail.core.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import dagger.hilt.android.qualifiers.ApplicationContext
import de.plmail.core.data.AccountsRepository
import de.plmail.core.data.ServerUpdate
import de.plmail.core.data.ServerUpdateListener
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/**
 * Tells an administrator that a newer plMail is out for their server.
 *
 * The server sends this only to administrators, so the app never decides who gets it. A tap opens
 * the web app's Admin → Updates page in the browser: what changed and how to update is written
 * there, and the app has no admin screens of its own to show it in.
 *
 * Its own channel at default importance. It is news about the next few days, not the next few
 * minutes, and an administrator who mutes it has not muted their reminders.
 */
@Singleton
class ServerUpdateNotifier
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val accounts: AccountsRepository,
    private val icon: NotificationIcon = NotificationIcon.Envelope,
) : ServerUpdateListener {

    private val manager = NotificationManagerCompat.from(context)

    override suspend fun onServerUpdate(update: ServerUpdate) {
        if (!isPermitted()) return

        manager.createNotificationChannel(
            NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.channel_server_updates),
                    NotificationManager.IMPORTANCE_DEFAULT,
                )
                .apply {
                    description = context.getString(R.string.channel_server_updates_description)
                }
        )

        val page = update.url?.let { resolve(it) }

        val notification =
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(icon.small())
                .setContentTitle(update.title)
                .setContentText(update.body.ifBlank { null })
                .setStyle(NotificationCompat.BigTextStyle().bigText(update.body))
                .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
                .apply { if (page != null) setContentIntent(browse(page)) }
                .setAutoCancel(true)
                .build()

        // One at a time: a newer build replaces the notice about the older one,
        // which is why the tag is not used as the notification's tag here.
        manager.notifySafely(CHANNEL_ID, NOTIFICATION_ID, notification)
    }

    /**
     * The page as an address on this server, or null for anything that is not a path on it — the
     * payload is the server's, but a link that leaves it is not one to open on its say-so.
     */
    private suspend fun resolve(url: String): String? {
        if (!url.startsWith("/") || url.startsWith("//")) return null

        val base = accounts.webAppBase.first() ?: return null

        return base + url
    }

    private fun browse(page: String): PendingIntent =
        PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            Intent(Intent.ACTION_VIEW, page.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /** As [ReminderNotifier.isPermitted]. */
    private fun isPermitted(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            manager.areNotificationsEnabled()
        }

    private companion object {
        const val CHANNEL_ID = "server_updates"
        const val NOTIFICATION_ID = 1
    }
}
