package de.plmail

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import de.plmail.feature.contacts.ContactsScreen

/**
 * Contacts when they are their own app, behind the `ContactsLauncher` alias. See
 * [SeparateAppActivity] for what the separate apps share and why each is an activity.
 */
@AndroidEntryPoint
class ContactsActivity : SeparateAppActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        setContent {
            PlMailAppTheme {
                WhenPaired(onNotPaired = ::openOnboarding) {
                    ContactsScreen(onBack = ::finish, onWrite = ::write)
                }
            }
        }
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
