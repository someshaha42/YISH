package app.absentmotion.feature.export

import android.content.Context
import android.util.Log
import androidx.compose.ui.graphics.toArgb
import app.absentmotion.compat.EffectMigration
import app.absentmotion.engine.EngineThread
import app.absentmotion.library.DiskThread
import app.absentmotion.library.MediaRelink
import app.absentmotion.library.ProjectStore
import app.absentmotion.model.Scene
import app.absentmotion.model.ShapeCatalog
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ExportService(private val context: Context) {
    private val store = ProjectStore(context)
    private val migration by lazy { EffectMigration.read(context.applicationContext) }

    val engine: EngineThread by lazy {
        EngineThread(background = Am.PreviewBg.toArgb(), context = context.applicationContext)
    }

    suspend fun loadScene(projectId: String): Scene? = withContext(DiskThread.dispatcher) {
        val loaded = store.load(projectId) ?: return@withContext null
        withContext(Dispatchers.IO) {
            ShapeCatalog.load(context.applicationContext)
            migration.migrate(MediaRelink.relink(context, loaded)).scene
        }
    }.also {
        if (it == null) Log.w("AMExportFeature", "Unable to load scene $projectId")
    }

    fun release() {
        runCatching { engine.close() }
    }
}
