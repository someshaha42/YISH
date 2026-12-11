package app.absentmotion.feature.onboarding

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import app.absentmotion.library.AppSettings
import app.absentmotion.ui.onboarding.FirstRun
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class OnboardingUiState(
    val firstRun: FirstRun? = null,
    val completed: Boolean = false,
)

class OnboardingViewModel(app: Application) : AndroidViewModel(app) {
    val settings = AppSettings(app)
    val manager = OnboardingManager(settings)
    val service = OnboardingService(app)

    private val _uiState = MutableStateFlow(OnboardingUiState())
    val uiState: StateFlow<OnboardingUiState> = _uiState.asStateFlow()

    fun initialize(forcedStep: String?) {
        val step = manager.resolveFirstRun(forcedStep)
        _uiState.value = OnboardingUiState(firstRun = step, completed = step == null)
    }

    fun completeOnboarding() {
        manager.markCompleted()
        _uiState.value = _uiState.value.copy(completed = true)
    }

    override fun onCleared() {
        super.onCleared()
        service.release()
    }
}
