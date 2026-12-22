package de.plmail.core.data

import de.plmail.jmap.methods.UserSettingsGet
import de.plmail.jmap.methods.UserSettingsSet
import de.plmail.jmap.protocol.Capability
import de.plmail.jmap.protocol.RequestBuilder
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

/** What the settings screen has to draw from. */
sealed interface SettingsState {
    data object Loading : SettingsState

    /** A server before v0.6.0, whose settings are only on the web. */
    data object Unavailable : SettingsState

    /** The server could not be reached, and nothing was read before. */
    data object Failed : SettingsState

    data class Ready(val catalogue: SettingsCatalogue) : SettingsState
}

sealed interface SettingOutcome {
    data object Saved : SettingOutcome

    /** The server's own sentence for why, in the person's language. */
    data class Refused(val reason: String?) : SettingOutcome

    data object Unreachable : SettingOutcome
}

/**
 * The person's settings, as the server describes them (#234, pl_mail#1030).
 *
 * **Nothing here knows what a setting means.** The value goes to the server as it was put, shown at
 * once and taken back if it is refused; [SettingsEffects] is where the few settings this app acts
 * on itself are told apart.
 */
@Singleton
class UserSettingsRepository
@Inject
constructor(private val clients: AccountClients, private val effects: SettingsEffects) {

    private val _state = MutableStateFlow<SettingsState>(SettingsState.Loading)
    val state: StateFlow<SettingsState> = _state.asStateFlow()

    /** One write at a time, so the last one put is the last one stored. */
    private val writing = Mutex()
    private val waiting = MutableStateFlow(0)

    suspend fun refresh() {
        try {
            val client = clients.current() ?: return
            val version = client.session().userSettings

            if (version == null) {
                _state.value = SettingsState.Unavailable
                return
            }

            val request = RequestBuilder(using = Capability.USING_USER_SETTINGS)
            val get = request.add(UserSettingsGet())
            val read = client.send(request).result(get)

            // A value put while this was under way is newer than the answer.
            if (waiting.value > 0) return

            _state.value =
                SettingsState.Ready(SettingsCatalogue(read.tree, read.list, version.serverVersion))
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            _state.update { if (it is SettingsState.Ready) it else SettingsState.Failed }
        }
    }

    /** Not cancelled by leaving the page: the switch was already shown as thrown. */
    suspend fun set(id: String, value: JsonElement): SettingOutcome =
        withContext(NonCancellable) {
            val before = current()?.setting(id)?.value ?: JsonNull

            waiting.update { it + 1 }
            put(id, value)

            val outcome =
                try {
                    writing.withLock { write(id, value) }
                } catch (_: Exception) {
                    SettingOutcome.Unreachable
                } finally {
                    waiting.update { it - 1 }
                }

            if (outcome == SettingOutcome.Saved) {
                effects.after(id, current()?.setting(id)?.value ?: value)
                // One setting can show, hide or rename others: the language does all of them.
                refresh()
            } else if (current()?.setting(id)?.value == value) {
                put(id, before)
            }

            outcome
        }

    private suspend fun write(id: String, value: JsonElement): SettingOutcome {
        val client = clients.current() ?: return SettingOutcome.Unreachable
        val request = RequestBuilder(using = Capability.USING_USER_SETTINGS)
        val set = request.add(UserSettingsSet(id, value))
        val result = client.send(request).result(set)

        result.notUpdated?.get(id)?.let {
            return SettingOutcome.Refused(it.description)
        }
        result.updated?.get(id)?.get("value")?.let { put(id, it) }

        return SettingOutcome.Saved
    }

    private fun current(): SettingsCatalogue? = (_state.value as? SettingsState.Ready)?.catalogue

    private fun put(id: String, value: JsonElement) {
        _state.update {
            if (it is SettingsState.Ready) it.copy(catalogue = it.catalogue.with(id, value)) else it
        }
    }
}
