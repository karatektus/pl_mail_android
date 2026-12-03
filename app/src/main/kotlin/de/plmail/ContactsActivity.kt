package de.plmail

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import de.plmail.core.data.MailLocation
import de.plmail.feature.contacts.ContactsScreen
import de.plmail.notifications.AppMailDestinations
import javax.inject.Inject

/**
 * Contacts when they are their own app, behind the `ContactsLauncher` alias. See
 * [SeparateAppActivity] for what the separate apps share and why each is an activity.
 */
@AndroidEntryPoint
class ContactsActivity : SeparateAppActivity() {

    @Inject lateinit var destinations: AppMailDestinations

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        setContent {
            PlMailAppTheme {
                WhenPaired(onNotPaired = ::openOnboarding) {
                    ContactsScreen(onBack = null, onWrite = ::write, onOpenMail = ::read)
                }
            }
        }
    }

    /**
     * Opens one of a contact's emails in the mail app, as a notification would: the reader lives in
     * [MainActivity]'s task, for the reason [write] gives for the composer.
     */
    private fun read(mail: MailLocation) {
        startActivity(destinations.conversationIntent(mail.accountKey, mail.threadId))
    }

    /**
     * Writes to a contact in the mail app, through its own `mailto:` door.
     *
     * The composer lives in [MainActivity]'s task, with the undo window and the send queue around
     * it; a second composer in this task would be a second undo window the first knows nothing
     * about — the reason the manifest gives for sharing landing there too. `SENDTO` is the filter
     * [MainActivity] already answers for other apps, so this is the same request any app makes,
     * pinned to this package so the chooser does not offer somebody else's mail app.
     */
    private fun write(address: String) {
        startActivity(
            Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", address, null))
                .setPackage(packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
