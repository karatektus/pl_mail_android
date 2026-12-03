package de.plmail

import android.app.Application
import de.plmail.core.notifications.NotificationIcon
import de.plmail.notifications.AppNotificationIcon
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * #114: the notifications wear the silhouette of the launcher icon on the home screen, not an
 * envelope beside it.
 *
 * The silhouettes are copies of the themed-icon layers, cropped; the last test is what keeps a copy
 * from drawing a different thing from the layer it was cut from.
 */
@RunWith(RobolectricTestRunner::class)
// sdk = 36 and a plain Application, for the reasons LauncherIconTest gives.
@Config(sdk = [36], application = Application::class)
class NotificationIconTest {

    private val context = RuntimeEnvironment.getApplication()

    private val launcher = AppLauncherIcon(context)

    private val icon = AppNotificationIcon(launcher)

    @Test
    fun `a fresh install's notifications wear the default motif`() {
        assertEquals(R.drawable.ic_notification_motif_wax_seal, icon.small())
    }

    @Test
    fun `switching the launcher icon switches the notifications with it`() {
        launcher.wear(LauncherIcon.all.first { it.motif == "blue-horn" })

        assertEquals(R.drawable.ic_notification_motif_blue_horn, icon.small())
    }

    /** A small icon is only its alpha: every paint of a motif is the same status-bar icon. */
    @Test
    fun `every paint of a motif wears the same icon`() {
        launcher.wear(LauncherIcon.all.first { it.motif == LauncherIcon.PL && it.paint == "ocean" })
        val ocean = icon.small()

        launcher.wear(LauncherIcon.all.first { it.motif == LauncherIcon.PL && it.paint == "ink" })

        assertEquals(ocean, icon.small())
        assertEquals(R.drawable.ic_notification_motif_pl, ocean)
    }

    /**
     * A motif added to the table without a silhouette here is caught, not shipped as a fallback.
     */
    @Test
    fun `every motif in this build has a silhouette of its own`() {
        LauncherIcon.all
            .map { it.motif }
            .distinct()
            .forEach {
                assertNotEquals(
                    "$it has no status-bar icon",
                    NotificationIcon.Envelope.small(),
                    AppNotificationIcon.forMotif(it),
                )
            }
    }

    @Test
    fun `a motif this build has never heard of is the envelope`() {
        assertEquals(NotificationIcon.Envelope.small(), AppNotificationIcon.forMotif("kraken"))
    }

    @Test
    fun `each silhouette draws exactly its themed-icon layer`() {
        LauncherIcon.all
            .map { it.motif }
            .distinct()
            .forEach { motif ->
                val stem = motif.replace('-', '_')
                val layer =
                    if (motif == LauncherIcon.PL) "ic_launcher_monochrome"
                    else "ic_launcher_${stem}_monochrome"

                assertEquals(
                    "ic_notification_motif_$stem.xml has drifted from $layer.xml",
                    paths(File(DRAWABLES, "$layer.xml")),
                    paths(File(DRAWABLES, "ic_notification_motif_$stem.xml")),
                )
            }
    }

    /** Every path and group element, whitespace aside: the drawing, without the frame round it. */
    private fun paths(file: File): List<String> =
        Regex("<(?:path|group)\\b[^>]*>", RegexOption.DOT_MATCHES_ALL)
            .findAll(file.readText().substringAfter("<vector").substringAfter('>'))
            .map { it.value.replace(Regex("\\s+"), " ") }
            .toList()
            // The crop the silhouette adds round the layer's own drawing.
            .filterNot { it.contains("android:translateX=\"-18\"") }

    private companion object {
        val DRAWABLES = File("src/main/res/drawable")
    }
}
