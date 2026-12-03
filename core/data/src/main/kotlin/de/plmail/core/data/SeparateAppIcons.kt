package de.plmail.core.data

/**
 * The parts of plMail that can also be their own app on the home screen.
 *
 * Each one is a second launcher icon that opens a task of its own: its own card in Recents, its own
 * back stack, room beside the mail in split screen. The calendar came first; tasks and contacts
 * followed, built the same way.
 */
enum class SeparateApp {
    CALENDAR,
    TASKS,
    CONTACTS,
}

/**
 * A separate app's launcher icon, asked about and switched.
 *
 * An interface here for the same reason `MailDestinations` is one: the components this turns on and
 * off are declared in `:app`'s manifest, and `:app` is above every module that has a settings
 * screen to offer them from. The implementation is `AppSeparateAppIcons`.
 *
 * **[isEnabled] asks the system every time, and there is no flow.** The enabled state of a manifest
 * component is a fact `PackageManager` owns; a copy of it in DataStore would be a second answer
 * that can disagree with the launcher, and the way it disagrees is silent. There is also nothing to
 * observe — the system publishes no change signal for a component's enabled state — so a screen
 * that shows this re-reads it when it comes back into view rather than subscribing to it.
 *
 * Both calls are synchronous and cheap: a binder round trip to the package manager, no disk of
 * ours.
 */
interface SeparateAppIcons {

    /** Whether the launcher is currently showing [app]'s own icon for this install. */
    fun isEnabled(app: SeparateApp): Boolean

    /**
     * Adds or removes [app]'s icon.
     *
     * Switching it off also closes that app's task, so the disabled state does not leave a card in
     * Recents pointing at a component that can no longer be started.
     */
    fun setEnabled(app: SeparateApp, enabled: Boolean)
}
