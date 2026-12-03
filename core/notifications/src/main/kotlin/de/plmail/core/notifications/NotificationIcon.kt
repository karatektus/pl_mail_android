package de.plmail.core.notifications

import androidx.annotation.DrawableRes

/**
 * The status-bar icon this app's notifications wear (#114).
 *
 * The silhouette of the launcher icon the reader chose on the web, so the notification and the home
 * screen show one app rather than two. Asked each time a notification is built, because the choice
 * can change while the process lives and a notification is rare enough that the question costs
 * nothing.
 *
 * Bound in `:app`, for the reason [MailDestinations] is: only `:app` knows which launcher icon is
 * being worn. [Envelope] is what a notifier gets where nothing is bound, which is the suites here
 * and the icon this app wore before.
 */
fun interface NotificationIcon {

    @DrawableRes fun small(): Int

    companion object {
        /**
         * The plain envelope: the icon from before #114, and the answer where nothing better is.
         */
        val Envelope = NotificationIcon { R.drawable.ic_notification_mail }
    }
}
