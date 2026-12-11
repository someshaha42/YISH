package app.absentmotion.feature.home

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.compose.ui.graphics.toArgb
import app.absentmotion.R
import app.absentmotion.engine.EngineThread
import app.absentmotion.library.AppSettings
import app.absentmotion.library.DiskThread
import app.absentmotion.library.ImportFailed
import app.absentmotion.library.ImportReport
import app.absentmotion.library.Importer
import app.absentmotion.library.MediaKeeper
import app.absentmotion.library.MediaRelink
import app.absentmotion.library.ProjectStore
import app.absentmotion.library.ProjectVersions
import app.absentmotion.library.Recovery
import app.absentmotion.library.RecoveryOffer
import app.absentmotion.library.TemplateStore
import app.absentmotion.model.Scene
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class ImportBatchResult(
    val reports: List<ImportReport>,
    val failureMessage: String?,
    val drewThumbnails: Boolean,
)

class HomeService(private val context: Context) {
    val store = ProjectStore(context)
    val settings = AppSettings(context)
    val templates = TemplateStore(context)
    val recovery = Recovery(File(context.filesDir, "recovery"))

    val engine: EngineThread by lazy {
        EngineThread(background = Am.PreviewBg.toArgb(), context = context.applicationContext)
    }

    suspend fun pendingRecovery(): RecoveryOffer? = withContext(DiskThread.dispatcher) {
        runCatching { recovery.pending(store) }.getOrNull()
    }

    suspend fun importUris(uris: List<Uri>): ImportBatchResult {
        val reports = ArrayList<ImportReport>()
        var failure: String? = null
        withContext(Dispatchers.IO) {
            val importer = Importer.forApp(context.applicationContext, store)
            for (uri in uris) {
                try {
                    reports += importer.import { context.contentResolver.openInputStream(uri) }.map {
                        if (!it.template) it else templates.adopt(store, it.id, engine)?.let { id -> it.copy(id = id) } ?: it.copy(template = false)
                    }
                } catch (e: Exception) {
                    Log.w("AMImport", "cannot import $uri", e)
                    failure = failure ?: (e as? ImportFailed)?.text?.resolve(context) ?: e.message ?: context.getString(R.string.library_err_unsupported_type)
                }
            }
        }
        var drawn = false
        for (report in reports) {
            if (!report.template) {
                val scene = withContext(Dispatchers.IO) { store.load(report.id) } ?: continue
                drawn = saveThumbnail(scene, scene.totalTime / 2, report.id) || drawn
            }
        }
        return ImportBatchResult(reports, failure, drawn)
    }

    suspend fun saveThumbnail(scene: Scene, timeMs: Int, id: String): Boolean {
        val longSide = maxOf(scene.width, scene.height, 1)
        return engine.stillPng(
            scene.toXml(),
            timeMs,
            (256 * scene.width / longSide).coerceAtLeast(1),
            (256 * scene.height / longSide).coerceAtLeast(1),
            store.thumbnailFile(id),
        )
    }

    suspend fun collectMedia(id: String): String = withContext(Dispatchers.IO) {
        val result = runCatching {
            store.load(id)?.let { scene ->
                MediaKeeper(store, { uri -> context.contentResolver.openInputStream(Uri.parse(uri)) })
                    .collect(id, MediaRelink.relink(context, scene))
                    .also {
                        if (it.copied > 0) {
                            store.text(id)?.let { old -> store.versions.snapshot(id, old) }
                            store.save(id, it.scene)
                        }
                    }
            }
        }.onFailure { Log.e("AMStore", "cannot collect the media of $id", it) }.getOrNull()

        when {
            result == null -> context.getString(R.string.home_collect_unreadable_project)
            result.copied == 0 && result.unreadable == 0 && !result.noSpace -> context.getString(R.string.home_collect_already_kept)
            else -> listOfNotNull(
                context.resources.getQuantityString(R.plurals.home_collect_copied, result.copied, result.copied.toString()),
                result.unreadable.takeIf { it > 0 }?.let { context.getString(R.string.home_collect_could_not_read, it.toString()) },
                context.getString(R.string.home_collect_storage_full).takeIf { result.noSpace },
            ).joinToString(" ")
        }
    }

    suspend fun answerRecovery(offer: RecoveryOffer, restore: Boolean): Boolean = withContext(DiskThread.dispatcher) {
        runCatching { if (restore) recovery.restore(store, offer) else recovery.discard(store, offer) }
            .onFailure { Log.e("AMStore", "cannot answer the recovery of ${offer.id}", it) }
            .isSuccess
    }

    suspend fun deleteDamaged(id: String) = withContext(Dispatchers.IO) {
        store.delete(id, context.getExternalFilesDir(null)?.resolve("ai"))
    }

    suspend fun restoreVersion(id: String, version: ProjectVersions.Version): Boolean = withContext(DiskThread.dispatcher) {
        runCatching { store.restore(id, version) }
            .onFailure { Log.e("AMStore", "cannot restore a version of $id", it) }
            .isSuccess
    }

    suspend fun createProjectFromTemplate(scene: Scene): String = withContext(Dispatchers.IO) {
        templates.createProject(scene, store)
    }

    fun refreshMedia() {
        engine.refreshMedia()
    }

    fun release() {
        runCatching { engine.close() }
    }
}
