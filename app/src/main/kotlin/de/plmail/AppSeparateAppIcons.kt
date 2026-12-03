package de.plmail

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import de.plmail.core.data.SeparateApp
import de.plmail.core.data.SeparateAppIcons
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The separate apps' launcher aliases, switched through `PackageManager`.
 *
 * Each app has an alias per paint of the wax seal ([SeparateAppIcon.all]). "On" means exactly one
 * of them is enabled, the one in the paint the mail's icon is wearing; "off" means none. [follow]
 * keeps an app that is on in step when the mail's icon changes.
 *
 * This lives in `:app` because it is the only module that can name a component in `:app`'s
 * manifest. See that manifest for why each alias exists and why the task it opens is a separate
 * one.
 */
@Singleton
class AppSeparateAppIcons
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val launcherIcon: AppLauncherIcon,
) : SeparateAppIcons {

    /**
     * The system's answer, not ours: whether any of [app]'s aliases is a launcher entry.
     *
     * Every alias is `enabled="false"` in the manifest, so `DEFAULT` is off, and the launcher's own
     * question answers that without being told — see [showing].
     */
    override fun isEnabled(app: SeparateApp): Boolean = showing().any { it.app == app }

    /**
     * Adds or removes [app]'s icon, and tidies Recents on the way out.
     *
     * On: the alias in the mail's current paint is enabled **before** any other of the app's is
     * disabled, for the reason `AppLauncherIcon.wear` gives — never an instant with no entry.
     *
     * Off: the task is closed **before** the components are disabled, so the removal runs while the
     * component the task is rooted at still resolves. See [closeTask].
     *
     * `DONT_KILL_APP` because the alternative is the system stopping our process to apply a
     * component change — which, from a settings screen, is the app vanishing under the finger that
     * just flipped a switch.
     */
    override fun setEnabled(app: SeparateApp, enabled: Boolean) {
        if (enabled) {
            wear(current(app))
        } else {
            closeTask(app)
            showing().filter { it.app == app }.forEach { set(it, enabled = false) }
        }
    }

    /**
     * Repaints every separate app that is on to [paint], after the mail's icon changed.
     *
     * A no-op for apps that are off, and for apps already wearing it — which is nearly always, so
     * no package change is broadcast on a sync that changed nothing.
     */
    fun follow(paint: String) {
        val on = showing().map { it.app }.toSet()

        on.forEach { app -> wear(SeparateAppIcon.of(app, paint)) }
    }

    /** [app]'s icon in the paint the mail's icon is wearing now: what it shows when switched on. */
    fun current(app: SeparateApp): SeparateAppIcon =
        SeparateAppIcon.of(app, (launcherIcon.worn() ?: LauncherIcon.Default).paint)

    private fun wear(icon: SeparateAppIcon) {
        val showing = showing().filter { it.app == icon.app }
        if (showing == listOf(icon)) return

        if (icon !in showing) set(icon, enabled = true)
        showing.filter { it != icon }.forEach { set(it, enabled = false) }
    }

    /**
     * The separate-app aliases the system is offering a launcher entry for, found with the
     * launcher's own question — the same one, and for the same reasons, as `AppLauncherIcon`'s.
     */
    private fun showing(): List<SeparateAppIcon> {
        val launcher =
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(context.packageName)
        val packages = context.packageManager
        val entries =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packages.queryIntentActivities(launcher, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION") packages.queryIntentActivities(launcher, 0)
            }

        return entries.mapNotNull { SeparateAppIcon.byAlias(it.activityInfo?.name) }.distinct()
    }

    /**
     * The package half from the applicationId, the class half from the namespace: see
     * `AppLauncherIcon.component` for why the two must not be built the same way.
     */
    private fun set(icon: SeparateAppIcon, enabled: Boolean) {
        context.packageManager.setComponentEnabledSetting(
            ComponentName(context.packageName, icon.alias),
            if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
    }

    /**
     * Finishes [app]'s task and takes its card out of Recents.
     *
     * **What Android does on its own is not enough to rely on.** Disabling a component broadcasts a
     * package change, and the activity manager does clean up activities of disabled components when
     * it sees one; what it does with a *finished* task still sitting in Recents is less certain,
     * and it is launcher and OEM specific besides. The failure mode if nothing does it is a dead
     * card: an app in the recents list that relaunches into a component that no longer resolves.
     *
     * `getAppTasks` returns only this app's own tasks and needs no permission, and
     * `finishAndRemoveTask` is the documented way to do both halves at once. Wrapped in a
     * `runCatching` because the task can go away between being listed and being finished.
     */
    private fun closeTask(app: SeparateApp) {
        val activities = context.getSystemService(ActivityManager::class.java) ?: return

        activities.appTasks
            .filter { task ->
                // Null means the task went away between being listed and being
                // asked about: nothing to close.
                val info = task.taskInfo ?: return@filter false

                isTaskOf(app, info.baseIntent.component) || isTaskOf(app, info.baseActivity)
            }
            .forEach { task -> runCatching { task.finishAndRemoveTask() } }
    }

    internal companion object {

        /** The activity behind the app's aliases, which owns its task. */
        val SeparateApp.activity: Class<*>
            get() =
                when (this) {
                    SeparateApp.CALENDAR -> CalendarActivity::class.java
                    SeparateApp.TASKS -> TasksActivity::class.java
                    SeparateApp.CONTACTS -> ContactsActivity::class.java
                }

        /**
         * Whether a task rooted at [root] is [app]'s: by the activity, or by any of its aliases. A
         * task started through an alias records the alias in its base intent, while the activity
         * actually instantiated is the target, so either can be what the platform reports.
         */
        fun isTaskOf(app: SeparateApp, root: ComponentName?): Boolean =
            root != null &&
                (root.className == app.activity.name ||
                    SeparateAppIcon.byAlias(root.className)?.app == app)
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SeparateAppsModule {

    @Binds @Singleton abstract fun icons(real: AppSeparateAppIcons): SeparateAppIcons
}
