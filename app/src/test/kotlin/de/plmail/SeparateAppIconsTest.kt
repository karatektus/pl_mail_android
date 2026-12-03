package de.plmail

import android.app.Application
import android.content.ComponentName
import android.content.pm.PackageManager
import de.plmail.AppSeparateAppIcons.Companion.activity
import de.plmail.AppSeparateAppIcons.Companion.alias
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

    private val icons = AppSeparateAppIcons(context)

    private fun setting(app: SeparateApp) =
        context.packageManager.getComponentEnabledSetting(
            ComponentName(context.packageName, app.alias)
        )

    @Test
    fun `a fresh install has no separate app icons`() {
        SeparateApp.entries.forEach { app ->
            assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, setting(app))

            // DEFAULT and off are the same answer here, and this is the assertion
            // that says so. Reading DEFAULT as "on" is the obvious mistake, because
            // for a component with an intent filter and no android:enabled it would
            // be right.
            assertFalse(icons.isEnabled(app), app.name)
        }
    }

    @Test
    fun `switching one on enables its alias and no other`() {
        icons.setEnabled(SeparateApp.TASKS, true)

        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, setting(SeparateApp.TASKS))
        assertTrue(icons.isEnabled(SeparateApp.TASKS))
        assertFalse(icons.isEnabled(SeparateApp.CALENDAR))
        assertFalse(icons.isEnabled(SeparateApp.CONTACTS))
    }

    @Test
    fun `switching it off disables it explicitly rather than returning it to default`() {
        SeparateApp.entries.forEach { app ->
            icons.setEnabled(app, true)
            icons.setEnabled(app, false)

            // DISABLED and not DEFAULT. They look alike from isEnabled's side, and
            // they are not: DEFAULT would be the right answer only for as long as
            // the manifest keeps enabled="false", so writing it would make an
            // unrelated manifest edit switch icons on for people who had turned
            // them off.
            assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, setting(app), app.name)
            assertFalse(icons.isEnabled(app), app.name)
        }
    }

    @Test
    fun `it can be switched twice`() {
        icons.setEnabled(SeparateApp.CONTACTS, true)
        icons.setEnabled(SeparateApp.CONTACTS, false)
        icons.setEnabled(SeparateApp.CONTACTS, true)

        assertTrue(icons.isEnabled(SeparateApp.CONTACTS))
    }

    @Test
    fun `the aliases are named under the namespace, not the application id`() {
        // The class half of the component comes from the namespace and the
        // package half from the applicationId, and they are different strings in
        // three of the four variants. Getting this the obvious way round --
        // ComponentName(context, "...CalendarLauncher") -- yields a component
        // the system has never heard of, and setComponentEnabledSetting on one
        // of those throws.
        assertEquals("de.plmail.CalendarLauncher", SeparateApp.CALENDAR.alias)
        assertEquals("de.plmail.TasksLauncher", SeparateApp.TASKS.alias)
        assertEquals("de.plmail.ContactsLauncher", SeparateApp.CONTACTS.alias)
    }

    @Test
    fun `a task is recognised by either of the two names it can carry, and only as its own`() {
        val pkg = context.packageName

        SeparateApp.entries.forEach { app ->
            // The base intent of a task started through an alias records the alias;
            // the activity that was instantiated is the target. Which of the two a
            // task reports is the platform's bookkeeping rather than ours, so the
            // Recents cleanup accepts both.
            assertTrue(AppSeparateAppIcons.isTaskOf(app, ComponentName(pkg, app.alias)))
            assertTrue(AppSeparateAppIcons.isTaskOf(app, ComponentName(context, app.activity)))

            // And the mail's task is not this one. Without this the toggle would
            // close the mailbox on its way to removing an icon.
            assertFalse(
                AppSeparateAppIcons.isTaskOf(app, ComponentName(context, MainActivity::class.java))
            )
            assertFalse(AppSeparateAppIcons.isTaskOf(app, null))

            // Nor another separate app's: switching tasks off must leave an open
            // calendar alone.
            SeparateApp.entries
                .filter { it != app }
                .forEach { other ->
                    assertFalse(
                        AppSeparateAppIcons.isTaskOf(app, ComponentName(pkg, other.alias)),
                        "$app claimed $other's task",
                    )
                }
        }
    }
}
