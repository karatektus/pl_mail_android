package de.plmail.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import de.plmail.core.data.SettingOutcome
import de.plmail.core.data.SettingsState
import de.plmail.core.data.UserSettingsRepository
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

/** The server's settings and what became of the last value put in each (#234). */
@HiltViewModel
class CatalogueViewModel @Inject constructor(private val settings: UserSettingsRepository) :
    ViewModel() {

    val state: StateFlow<SettingsState> = settings.state

    private val _problems = MutableStateFlow<Map<String, SettingOutcome>>(emptyMap())

    /** Settings whose last value was not stored, until the next one is put in them. */
    val problems: StateFlow<Map<String, SettingOutcome>> = _problems.asStateFlow()

    fun refresh() {
        viewModelScope.launch { settings.refresh() }
    }

    fun set(id: String, value: JsonElement) {
        _problems.update { it - id }
        viewModelScope.launch {
            val outcome = settings.set(id, value)
            if (outcome != SettingOutcome.Saved) _problems.update { it + (id to outcome) }
        }
    }
}
