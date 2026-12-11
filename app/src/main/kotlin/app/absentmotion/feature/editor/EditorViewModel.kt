package app.absentmotion.feature.editor

import android.app.Application
import android.net.Uri
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.MultiSelect
import app.absentmotion.library.ProjectVersions
import app.absentmotion.library.RecoveryHandler
import app.absentmotion.model.Scene
import app.absentmotion.ui.home.EmbedRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface EditorUiState {
    data object Loading : EditorUiState
    data class Ready(val state: EditorState) : EditorUiState
    data class OpenFailed(val projectId: String, val showHistory: Boolean = false) : EditorUiState
}

class EditorViewModel(app: Application) : AndroidViewModel(app) {
    val service = EditorService(app)
    val manager = EditorManager()

    private val _uiState = MutableStateFlow<EditorUiState>(EditorUiState.Loading)
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    private var activeJob: Job? = null

    val currentState: EditorState?
        get() = (_uiState.value as? EditorUiState.Ready)?.state

    init {
        RecoveryHandler.install(service.recovery) {
            currentState?.let { it.projectId to it.scene.toXml() }
        }
    }

    fun openProject(id: String, initialFrame: Int = 0) {
        if (currentState?.projectId == id && _uiState.value is EditorUiState.Ready) return
        val app = getApplication<Application>()
        _uiState.value = EditorUiState.Loading
        activeJob = viewModelScope.launch {
            val scene = service.loadScene(id)
            if (scene == null) {
                _uiState.value = EditorUiState.OpenFailed(id)
                return@launch
            }
            val state = manager.createState(id, scene, service) {
                Toast.makeText(app, app.getString(R.string.home_save_project_failed), Toast.LENGTH_LONG).show()
            }
            if (initialFrame > 0) {
                state.frame = initialFrame.coerceIn(0, scene.lastFrame)
            }
            _uiState.value = EditorUiState.Ready(state)
        }
    }

    fun switchProject(id: String) {
        currentState?.let {
            it.playing = false
            it.endGesture()
            it.saver.snapshot(it.scene.toXml())
        }
        MultiSelect.clear()
        val app = getApplication<Application>()
        _uiState.value = EditorUiState.Loading
        activeJob = viewModelScope.launch {
            val scene = service.loadScene(id)
            if (scene == null) {
                _uiState.value = EditorUiState.OpenFailed(id)
                return@launch
            }
            val state = manager.createState(id, scene, service) {
                Toast.makeText(app, app.getString(R.string.home_save_project_failed), Toast.LENGTH_LONG).show()
            }
            _uiState.value = EditorUiState.Ready(state)
        }
    }

    fun cancelLoad() {
        activeJob?.cancel()
        activeJob = null
    }

    fun showFailureHistory(id: String) {
        _uiState.value = EditorUiState.OpenFailed(id, showHistory = true)
    }

    fun restoreVersion(id: String, version: ProjectVersions.Version) {
        val app = getApplication<Application>()
        currentState?.let {
            it.playing = false
            it.endGesture()
            it.historyOpen = false
        }
        _uiState.value = EditorUiState.Loading
        activeJob = viewModelScope.launch {
            val restored = service.restoreVersion(id, version)
            if (!restored) {
                Toast.makeText(app, app.getString(R.string.home_restore_version_failed), Toast.LENGTH_LONG).show()
                _uiState.value = EditorUiState.OpenFailed(id)
            } else {
                openProject(id)
            }
        }
    }

    fun endEmbed(state: EditorState) {
        EmbedRequest.templateId = null
        service.engine.setScene(state.scene)
    }

    fun embedTemplate(state: EditorState, template: Scene) {
        viewModelScope.launch {
            service.embedTemplate(state, template)
            endEmbed(state)
        }
    }

    fun handleCapturedMedia(uri: Uri, isVideo: Boolean) {
        val state = currentState ?: return
        val app = getApplication<Application>()
        viewModelScope.launch {
            try {
                if (!service.addCapturedMedia(state, uri, isVideo)) {
                    Toast.makeText(app, app.getString(R.string.mediatab_capture_failed), Toast.LENGTH_LONG).show()
                }
            } finally {
                state.cameraOpen = false
            }
        }
    }

    fun flushForExport(onReady: (EditorState) -> Unit) {
        val state = currentState ?: return
        state.playing = false
        state.endGesture()
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { state.saver.flush().get() } }
            state.saver.snapshot(state.scene.toXml())
            onReady(state)
        }
    }

    fun closeEditor(onClosed: () -> Unit) {
        val closing = currentState ?: run {
            onClosed()
            return
        }
        if (manager.closing) return
        manager.closing = true
        closing.playing = false
        closing.endGesture()
        val scene = closing.scene
        val app = getApplication<Application>()
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { closing.saver.flush().get() } }
            if (closing.saver.failing && !manager.closeAnyway) {
                manager.closeAnyway = true
                manager.closing = false
                Toast.makeText(app, app.getString(R.string.home_close_save_failed), Toast.LENGTH_LONG).show()
                return@launch
            }
            manager.closeAnyway = false
            closing.saver.snapshot(scene.toXml())
            service.engine.audio?.release()
            try {
                service.saveThumbnail(scene, closing.timeMs, closing.projectId)
            } finally {
                MultiSelect.clear()
                manager.closing = false
                onClosed()
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        service.release()
    }
}
