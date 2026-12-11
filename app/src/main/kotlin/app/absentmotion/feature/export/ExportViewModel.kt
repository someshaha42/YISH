package app.absentmotion.feature.export

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.absentmotion.feature.navigation.ExportLaunchArgs
import app.absentmotion.model.Scene
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface ExportUiState {
    data object Loading : ExportUiState
    data class Ready(val scene: Scene, val frame: Int, val fromProjectList: Boolean) : ExportUiState
    data object Failed : ExportUiState
}

class ExportViewModel(app: Application) : AndroidViewModel(app) {
    val manager = ExportManager()
    val service = ExportService(app)

    private val _uiState = MutableStateFlow<ExportUiState>(ExportUiState.Loading)
    val uiState: StateFlow<ExportUiState> = _uiState.asStateFlow()

    fun load(args: ExportLaunchArgs) {
        if (manager.currentArgs == args && _uiState.value is ExportUiState.Ready) return
        manager.bind(args)
        _uiState.value = ExportUiState.Loading
        viewModelScope.launch {
            val scene = runCatching { service.loadScene(args.projectId) }.getOrNull()
            _uiState.value = if (scene != null) {
                ExportUiState.Ready(
                    scene = scene,
                    frame = args.frame.coerceIn(0, scene.lastFrame),
                    fromProjectList = args.fromProjectList,
                )
            } else {
                ExportUiState.Failed
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        service.release()
    }
}
