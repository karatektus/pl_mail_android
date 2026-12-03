package de.plmail

import android.app.Application
import android.content.ComponentName
import android.content.pm.PackageManager
import de.plmail.AppSeparateAppIcons.Companion.activity
import de.plmail.core.data.SeparateApp
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The switch, against the thing that actually holds the answer.
 *
 * `PackageManager` owning this state is the whole design, so a test with a fake in front of it
 * would be a test of the fake. Robolectric's package manager keeps a real component-enabled table
 * on top of the merged manifest, which makes the one statement worth pinning testable: **`DEFAULT`
 * means the manifest's `enabled="false"`**, so an install nobody has touched reads as off. That
 * mapping is the reason there is no stored copy of the flag anywhere in the app, and it is one line
 * of `when` away from a settings screen that shows a switch on for an icon nobody has.
 *
 * JUnit 4, because Robolectric is. The vintage engine in `app/build.gradle.kts` is what gets it run
 * beside this module's Jupiter suites.
 */
@RunWith(RobolectricTestRunner::class)
// sdk = 36 explicitly, matching the app's targetSdk and the screenshot suites:
// compileSdk is 37 and Robolectric has no Android to emulate for it.
//
// A plain Application, and that part is load-bearing rather than tidiness.
// Robolectric otherwise instantiates the real PlMailApplication, which is
// @HiltAndroidApp, which builds the whole singleton graph before the first
// assertion -- and the first thing in that graph is KeystoreSecretCipher asking
// for AndroidKeyStore, which a JVM does not have. The class under test needs a
// Context and nothing else, so it gets one.
@Config(sdk = [36], application = Application::class)
class SeparateAppIconsTest {

    private val context = RuntimeEnvironment.getApplication()

    private val mail = AppLauncherIcon(context)

    private val icons = AppSeparateAppIcons(context, mail)

    private fun setting(icon: SeparateAppIcon) =
        context.packageManager.getComponentEnabledSetting(
            ComponentName(context.packageName, icon.alias)
        )

    private fun enabled(app: SeparateApp): List<String> =
        SeparateAppIcon.all
            .filter { it.app == app }
            .filter { setting(it) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED }
            .map { it.paint }

    @Test
    fun `a fresh install has no separate app icons`() {
        SeparateAppIcon.all.forEach { icon ->
            assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, setting(icon), icon.alias)
        }

        // DEFAULT and off are the same answer here, and this is the assertion
        // that says so. Reading DEFAULT as "on" is the obvious mistake, because
        // for a component with an intent filter and no android:enabled it would
        // be right.
        SeparateApp.entries.forEach { assertFalse(icons.isEnabled(it), it.name) }
    }

    @Test
    fun `switching one on wears the mail's paint and leaves the others off`() {
        // The default mail icon is the seal in its own colours.
        icons.setEnabled(SeparateApp.TASKS, true)

        assertEquals(listOf(LauncherIcon.ORIGINAL), enabled(SeparateApp.TASKS))
        assertTrue(icons.isEnabled(SeparateApp.TASKS))
        assertFalse(icons.isEnabled(SeparateApp.CALENDAR))
        assertFalse(icons.isEnabled(SeparateApp.CONTACTS))
    }

    @Test
    fun `switched on under another icon, it wears that icon's paint`() {
        mail.wear(LauncherIcon.resolve("pl", "ocean", null))

        icons.setEnabled(SeparateApp.CONTACTS, true)

        assertEquals(listOf("ocean"), enabled(SeparateApp.CONTACTS))
    }

    @Test
    fun `a changed mail icon repaints what is on, and only that`() {
        icons.setEnabled(SeparateApp.CALENDAR, true)

        icons.follow("burgundy")

        assertEquals(listOf("burgundy"), enabled(SeparateApp.CALENDAR))
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            setting(SeparateAppIcon.of(SeparateApp.CALENDAR, LauncherIcon.ORIGINAL)),
        )
        // Off stays off: following a paint is not switching an app on.
        assertEquals(emptyList(), enabled(SeparateApp.TASKS))
    }

    @Test
    fun `a paint this build lacks falls back to the seal's own colours`() {
        assertEquals(
            LauncherIcon.ORIGINAL,
            SeparateAppIcon.of(SeparateApp.TASKS, "a-paint-from-the-future").paint,
        )
    }

    @Test
    fun `switching it off disables it explicitly rather than returning it to default`() {
        SeparateApp.entries.forEach { app ->
            icons.setEnabled(app, true)
            val worn = SeparateAppIcon.of(app, LauncherIcon.ORIGINAL)
            icons.setEnabled(app, false)

            // DISABLED and not DEFAULT, so an unrelated manifest edit cannot switch
            // icons on for people who had turned them off.
            assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, setting(worn), app.name)
            assertFalse(icons.isEnabled(app), app.name)
        }
    }

    @Test
    fun `a task is recognised by its activity or any of its aliases, and only as its own`() {
        val pkg = context.packageName

        SeparateApp.entries.forEach { app ->
            // The base intent of a task started through an alias records the alias;
            // the activity that was instantiated is the target. Either can be what
            // the platform reports, so the Recents cleanup accepts both.
            SeparateAppIcon.all
                .filter { it.app == app }
                .forEach { icon ->
                    assertTrue(AppSeparateAppIcons.isTaskOf(app, ComponentName(pkg, icon.alias)))
                }
            assertTrue(AppSeparateAppIcons.isTaskOf(app, ComponentName(context, app.activity)))

            // And the mail's task is not this one. Without this the toggle would
            // close the mailbox on its way to removing an icon.
            assertFalse(
                AppSeparateAppIcons.isTaskOf(app, ComponentName(context, MainActivity::class.java))
            )
            assertFalse(AppSeparateAppIcons.isTaskOf(app, null))

            // Nor another separate app's.
            SeparateAppIcon.all
                .filter { it.app != app }
                .forEach { other ->
                    assertFalse(
                        AppSeparateAppIcons.isTaskOf(app, ComponentName(pkg, other.alias)),
                        "$app claimed ${other.alias}",
                    )
                }
        }
    }
}
