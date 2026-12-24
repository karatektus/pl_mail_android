package de.plmail

import de.plmail.core.data.ApplicationScope
import de.plmail.core.data.ServerPreferencesRepository
import de.plmail.core.designsystem.ClockChoice
import de.plmail.core.designsystem.PlMailClock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Keeps [PlMailClock] on the clock the person chose (#257), for the life of the process. */
@Singleton
class ClockSync
@Inject
constructor(
    private val preferences: ServerPreferencesRepository,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    fun start() {
        scope.launch {
            preferences.prefs
                .map { ClockChoice.fromWire(it.clock) }
                .distinctUntilChanged()
                .collect { PlMailClock.choice = it }
        }
    }
}
