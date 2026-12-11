package app.absentmotion.feature.home

import app.absentmotion.library.ImportReport
import app.absentmotion.library.RecoveryOffer

data class HomeUiState(
    val projectsChanged: Int = 0,
    val imported: List<ImportReport> = emptyList(),
    val editingTemplateId: String? = null,
    val busy: Boolean = false,
    val historyFor: Triple<String, String, Boolean>? = null,
    val recovered: RecoveryOffer? = null,
)

class HomeManager {
    fun nextRefreshVersion(current: HomeUiState): HomeUiState =
        current.copy(projectsChanged = current.projectsChanged + 1)
}
