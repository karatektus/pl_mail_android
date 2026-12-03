package de.plmail.push

import android.app.Application
import de.plmail.BuildConfig
import de.plmail.core.data.FcmAvailability
import de.plmail.core.data.PushUnavailable
import de.plmail.jmap.protocol.FcmConfig
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The checks `prepare` makes before it asks the device or Google for anything.
 *
 * **In `src/testGoogle` rather than `src/test`**, because the class under test only exists in the
 * `google` flavour: `firebase-messaging` is a `googleImplementation` dependency, so this file
 * cannot compile against the `foss` variant and must not be asked to. AGP reads
 * `src/testGoogle/kotlin` for that variant's unit tests without any declaration, the same way it
 * reads `src/google/kotlin`.
 *
 * Only the mismatch path is exercised here, and that is a property of the code rather than a gap:
 * it returns before `playServices()`, so it is the one answer `prepare` can give on a Robolectric
 * JVM with no Play services, no network and no Firebase project. Everything past that point talks
 * to Google and belongs on a device.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class GoogleFcmSupportTest {

    private val support by lazy { GoogleFcmSupport(RuntimeEnvironment.getApplication()) }

    private fun config(packageName: String) =
        FcmConfig(
            projectId = "plmail-abc123",
            applicationId = "1:1234567890:android:0123456789abcdef",
            apiKey = "AIza",
            senderId = "1234567890",
            packageName = packageName,
        )

    @Test
    fun `a project registered for another package is refused before anything is asked of Google`() =
        runBlocking {
            val availability = support.prepare(config("de.pluetzner.plmail"))

            // Not INIT_FAILED: that is Firebase declining, which costs a round
            // trip and comes back phrased as a problem with the project. This
            // is decided locally, from two strings, and names the fix.
            assertEquals(
                FcmAvailability.Unavailable(
                    PushUnavailable.PACKAGE_MISMATCH,
                    "de.pluetzner.plmail  →  ${BuildConfig.APPLICATION_ID}",
                ),
                availability,
            )
        }

    @Test
    fun `the detail names the registered package and this app, in that order`() = runBlocking {
        val availability = support.prepare(config("de.pluetzner.plmail"))
        val detail = (availability as FcmAvailability.Unavailable).detail

        // The order is what makes the sentence above it true -- the string
        // resource ends by pointing at "the second package below". Asserted as
        // positions rather than as the whole string so that changing the
        // separator does not silently change which name the admin reads as the
        // one to create.
        val found = detail?.indexOf("de.pluetzner.plmail") ?: -1
        val expected = detail?.indexOf(BuildConfig.APPLICATION_ID) ?: -1

        assertTrue("both packages must appear: $detail", found >= 0 && expected >= 0)
        assertTrue("the registered package comes first: $detail", found < expected)
    }

    /**
     * The compatibility case, and the one that would have broken every working install.
     *
     * A server older than the `packageName` field publishes four values and nothing else, so the
     * config arrives with an empty one. Read as a mismatch, FCM would stop being offered on every
     * instance it works on today — so the check has to skip, and `prepare` has to get far enough to
     * start reporting about the *device* instead.
     */
    @Test
    fun `a server that publishes no package is not treated as a mismatch`() = runBlocking {
        val availability = support.prepare(config(""))

        // JUnit 4's Assert takes the message first, unlike kotlin.test's.
        assertNotEquals(
            "an empty package means unknown, not wrong",
            PushUnavailable.PACKAGE_MISMATCH as PushUnavailable?,
            (availability as? FcmAvailability.Unavailable)?.reason,
        )
    }

    /** The same, for the package this build actually has. */
    @Test
    fun `this app's own package passes the check`() = runBlocking {
        val availability = support.prepare(config(BuildConfig.APPLICATION_ID))

        assertNotEquals(
            "the matching package must not be refused",
            PushUnavailable.PACKAGE_MISMATCH as PushUnavailable?,
            (availability as? FcmAvailability.Unavailable)?.reason,
        )
    }
}
