package app.absentmotion.feature.home

import android.app.Application
import android.net.Uri
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.absentmotion.R
import app.absentmotion.library.ProjectInfo
import app.absentmotion.library.ProjectVersions
import app.absentmotion.library.RecoveryOffer
import app.absentmotion.model.Scene
import app.absentmotion.model.ShapeCatalog
import app.absentmotion.ui.home.autoBackupIfDue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface HomeEffect {
    data class OpenEditor(val projectId: String) : HomeEffect
}

class HomeViewModel(app: Application) : AndroidViewModel(app) {
    val service = HomeService(app)
    private val manager = HomeManager()

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<HomeEffect>(extraBufferCapacity = 4)
    val effects: SharedFlow<HomeEffect> = _effects.asSharedFlow()

    private var activeJob: Job? = null

    init {
        viewModelScope.launch {
            val offer = service.pendingRecovery()
            _uiState.update { it.copy(recovered = offer) }
        }
        viewModelScope.launch {
            delay(15_000)
            autoBackupIfDue(getApplication(), service.settings)
        }
        viewModelScope.launch(Dispatchers.IO) {
            ShapeCatalog.load(getApplication())
        }
    }

    fun bumpProjectsChanged() {
        _uiState.update { manager.nextRefreshVersion(it) }
    }

    fun clearImported() {
        _uiState.update { it.copy(imported = emptyList()) }
    }

    fun openTemplateEditor(id: String?) {
        _uiState.update { it.copy(editingTemplateId = id) }
    }

    fun showHistory(info: ProjectInfo) {
        _uiState.update { it.copy(historyFor = Triple(info.id, info.title, info.damaged)) }
    }

    fun dismissHistory() {
        _uiState.update { it.copy(historyFor = null) }
    }

    fun cancelActiveTask() {
        activeJob?.cancel()
        activeJob = null
        _uiState.update { it.copy(busy = false) }
    }

    fun importUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val app = getApplication<Application>()
        viewModelScope.launch {
            val batch = service.importUris(uris)
            batch.failureMessage?.let {
                Toast.makeText(app, app.getString(R.string.home_import_failed, it), Toast.LENGTH_LONG).show()
            }
            if (batch.reports.isNotEmpty()) {
                _uiState.update { it.copy(imported = batch.reports) }
            }
            if (batch.drewThumbnails) bumpProjectsChanged()
        }
    }

    fun collectMedia(id: String) {
        if (_uiState.value.busy) return
        val app = getApplication<Application>()
        _uiState.update { it.copy(busy = true) }
        activeJob = viewModelScope.launch {
            val msg = try {
                service.collectMedia(id)
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
            bumpProjectsChanged()
            Toast.makeText(app, msg, Toast.LENGTH_LONG).show()
        }
    }

    fun answerRecovery(offer: RecoveryOffer, restore: Boolean) {
        val app = getApplication<Application>()
        _uiState.update { it.copy(recovered = null) }
        viewModelScope.launch {
            val done = service.answerRecovery(offer, restore)
            bumpProjectsChanged()
            when {
                !done -> Toast.makeText(app, app.getString(R.string.home_restore_edits_failed), Toast.LENGTH_LONG).show()
                restore -> _effects.tryEmit(HomeEffect.OpenEditor(offer.id))
                else -> {
                    val next = service.pendingRecovery()
                    _uiState.update { it.copy(recovered = next) }
                }
            }
        }
    }

    fun deleteDamaged(id: String) {
        _uiState.update { it.copy(historyFor = null) }
        viewModelScope.launch {
            service.deleteDamaged(id)
            bumpProjectsChanged()
        }
    }

    fun restoreVersion(id: String, version: ProjectVersions.Version) {
        val app = getApplication<Application>()
        _uiState.update { it.copy(historyFor = null, busy = true) }
        activeJob = viewModelScope.launch {
            val restored = try {
                service.restoreVersion(id, version)
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
            bumpProjectsChanged()
            if (!restored) {
                Toast.makeText(app, app.getString(R.string.home_restore_version_failed), Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(app, app.getString(R.string.home_version_restored), Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun createFromTemplate(scene: Scene) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            val project = try {
                service.createProjectFromTemplate(scene)
            } catch (_: java.io.IOException) {
                Toast.makeText(app, app.getString(R.string.home_create_project_failed), Toast.LENGTH_LONG).show()
                return@launch
            }
            _uiState.update { it.copy(editingTemplateId = null) }
            _effects.tryEmit(HomeEffect.OpenEditor(project))
        }
    }

    override fun onCleared() {
        super.onCleared()
        service.release()
    }
}
