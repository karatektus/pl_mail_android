package de.plmail.notifications

import androidx.annotation.DrawableRes
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import de.plmail.AppLauncherIcon
import de.plmail.LauncherIcon
import de.plmail.R
import de.plmail.core.notifications.NotificationIcon
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The status-bar icon as the silhouette of the launcher icon on the home screen (#114).
 *
 * The icon the reader picks on the web is the app's launcher icon (see [AppLauncherIcon]), and the
 * notifications went on wearing an envelope beside it. The *worn* icon rather than the server's
 * latest answer, because that is the one the reader sees: an install that does not follow the
 * server's appearance keeps the icon it has, and its notifications should match that icon, not one
 * it never switched to.
 *
 * Per motif, not per paint: a small icon is only its alpha, so every colourway of a motif is the
 * same status-bar icon. Each one is the motif's themed-icon layer cropped to the visible square —
 * `ic_notification_motif_*`, which `NotificationIconTest` holds to the layers they come from.
 */
@Singleton
class AppNotificationIcon @Inject constructor(private val launcher: AppLauncherIcon) :
    NotificationIcon {

    override fun small(): Int = forMotif((launcher.worn() ?: LauncherIcon.Default).motif)

    companion object {
        /**
         * The status-bar icon of [motif]. A motif without one — added to the table after this — is
         * the envelope, which is never wrong, only plain.
         */
        @DrawableRes
        fun forMotif(motif: String): Int =
            when (motif) {
                LauncherIcon.PL -> R.drawable.ic_notification_motif_pl
                "airmail" -> R.drawable.ic_notification_motif_airmail
                "at-horn" -> R.drawable.ic_notification_motif_at_horn
                "blue-horn" -> R.drawable.ic_notification_motif_blue_horn
                "happy-mail" -> R.drawable.ic_notification_motif_happy_mail
                "love-letter" -> R.drawable.ic_notification_motif_love_letter
                "mailbox" -> R.drawable.ic_notification_motif_mailbox
                "pl-stamp" -> R.drawable.ic_notification_motif_pl_stamp
                "snail-mail" -> R.drawable.ic_notification_motif_snail_mail
                "wax-seal" -> R.drawable.ic_notification_motif_wax_seal
                else -> NotificationIcon.Envelope.small()
            }
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class NotificationIconModule {

    @Binds @Singleton abstract fun icon(real: AppNotificationIcon): NotificationIcon
}
