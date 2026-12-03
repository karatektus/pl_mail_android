package de.plmail

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import dagger.hilt.android.qualifiers.ApplicationContext
import de.plmail.AppSeparateAppIcons.Companion.activity
import de.plmail.core.data.ApplicationScope
import de.plmail.core.data.CalendarRepository
import de.plmail.core.data.ContactsRepository
import de.plmail.core.data.SeparateApp
import de.plmail.core.data.TasksRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * The long-press menu on the mail's icon: calendar, tasks and contacts, each opening its separate
 * app — its own task, no way back into the mail — whether or not its own home-screen icon is on.
 *
 * Dynamic rather than static shortcuts, for two reasons the manifest cannot meet. Only the parts
 * the server offers are listed, which is known only at run time. And shortcuts hang off a launcher
 * activity, which here is whichever of three hundred-odd icon aliases is enabled: a static
 * `<meta-data>` would have to sit on every one of them, and the system drops dynamic shortcuts
 * whose activity is disabled, so they are published again against the alias worn now each time the
 * icon changes ([publish], called by `LauncherIconSync`).
 *
 * The shortcuts wear the separate apps' own icons in the mail's current paint, so a shortcut
 * dragged out onto the home screen looks like the app it opens.
 */
@Singleton
class SeparateAppShortcuts
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val launcherIcon: AppLauncherIcon,
    private val icons: AppSeparateAppIcons,
    private val calendars: CalendarRepository,
    private val tasks: TasksRepository,
    private val contacts: ContactsRepository,
    @param:ApplicationScope private val scope: CoroutineScope,
) {

    /** What the server offers, last we heard; nothing until the first read. */
    @Volatile private var offered: List<SeparateApp> = emptyList()

    private var following: Job? = null

    /** Starts following what the server offers. Called once, from the application object. */
    fun start() {
        if (following?.isActive == true) return

        following = scope.launch {
            combine(calendars.isAvailable(), tasks.isAvailable(), contacts.isAvailable()) {
                    calendar,
                    task,
                    contact ->
                    buildList {
                        if (calendar) add(SeparateApp.CALENDAR)
                        if (task) add(SeparateApp.TASKS)
                        if (contact) add(SeparateApp.CONTACTS)
                    }
                }
                .distinctUntilChanged()
                .collect {
                    offered = it
                    publish()
                }
        }
    }

    /**
     * Replaces the shortcuts with one per offered app, under the icon alias worn now.
     *
     * Shortcuts for apps the server stopped offering are disabled as well as dropped, so a copy
     * somebody pinned to the home screen greys out rather than opening an empty screen.
     *
     * Every call into the shortcut service is caught: it rate-limits apps in the background, and a
     * menu that is a refresh late is better than a sync that crashes over it.
     */
    fun publish() {
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return
        // No single alias worn means a switch is half-applied; the next wear publishes again.
        val host = launcherIcon.worn() ?: return
        val apps = offered

        val shortcuts = apps.mapIndexed { rank, app ->
            val label = context.getString(app.label)

            ShortcutInfo.Builder(context, app.id)
                .setShortLabel(label)
                .setLongLabel(label)
                .setIcon(Icon.createWithResource(context, icons.current(app).mipmap))
                .setActivity(ComponentName(context.packageName, host.alias))
                .setIntent(Intent(Intent.ACTION_MAIN).setClassName(context, app.activity.name))
                .setRank(rank)
                .build()
        }

        // Enabled first: a shortcut disabled earlier cannot be published over until it is.
        if (apps.isNotEmpty()) runCatching { manager.enableShortcuts(apps.map { it.id }) }
        runCatching { manager.dynamicShortcuts = shortcuts }

        val gone = SeparateApp.entries.filter { it !in apps }.map { it.id }
        if (gone.isNotEmpty()) runCatching { manager.disableShortcuts(gone) }
    }

    private val SeparateApp.id: String
        get() = name.lowercase()

    private val SeparateApp.label: Int
        get() =
            when (this) {
                SeparateApp.CALENDAR -> R.string.calendar_app_name
                SeparateApp.TASKS -> R.string.tasks_app_name
                SeparateApp.CONTACTS -> R.string.contacts_app_name
            }
}
