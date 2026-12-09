package de.plmail.feature.onboarding

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.net.toUri

/**
 * Opens the server's sign-in page for #187 in a Custom Tab, without androidx.browser.
 *
 * A Custom Tab is an ordinary `ACTION_VIEW` that carries the `EXTRA_SESSION` key: browsers that
 * support them show the page over the app, and any other browser just opens it. The library would
 * add a toolbar colour and warm-up, nothing this one-off page needs — so one extra key rather than
 * a dependency.
 *
 * The page has to be a real browser, not a WebView inside the app: the person signs in there with
 * their password manager, their passkey or their identity provider's session, and a WebView would
 * have none of them — and would put their password inside this app, which is what the whole flow
 * avoids.
 */
internal object BrowserTab {

    /** androidx.browser's `CustomTabsIntent.EXTRA_SESSION`. */
    private const val EXTRA_SESSION = "android.support.customtabs.extra.SESSION"

    /** Returns false when nothing on the phone can open [url]. */
    fun open(context: Context, url: String): Boolean {
        val intent =
            Intent(Intent.ACTION_VIEW, url.toUri()).apply {
                // A null binder: a Custom Tab without a session of the app's own.
                putExtras(Bundle().apply { putBinder(EXTRA_SESSION, null) })
            }

        return try {
            context.startActivity(intent)
            true
        } catch (none: ActivityNotFoundException) {
            false
        }
    }
}
