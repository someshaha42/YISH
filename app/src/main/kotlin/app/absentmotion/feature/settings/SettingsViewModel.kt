package app.absentmotion.feature.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SettingsUiState(
    val restoredBackup: Boolean = false,
)

class SettingsViewModel(app: Application) : AndroidViewModel(app) {
    val manager = SettingsManager(app)
    val service = SettingsService(app)

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    fun markRestored() {
        _uiState.value = _uiState.value.copy(restoredBackup = true)
    }
}
