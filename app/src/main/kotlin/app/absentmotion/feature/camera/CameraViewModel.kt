package app.absentmotion.feature.camera

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class CameraUiState(
    val aspectRatio: Float = 16f / 9f,
)

class CameraViewModel(app: Application) : AndroidViewModel(app) {
    private val manager = CameraManager()

    private val _uiState = MutableStateFlow(CameraUiState())
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    fun setAspectRatio(raw: Float) {
        _uiState.value = CameraUiState(aspectRatio = manager.clampAspect(raw))
    }

    fun buildCaptureResult(uri: Uri, isVideo: Boolean): Intent =
        manager.resultIntent(uri, isVideo)
}
