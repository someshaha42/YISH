package app.absentmotion.feature.editor

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.graphics.toArgb
import app.absentmotion.R
import app.absentmotion.compat.EffectMigration
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.MultiSelect
import app.absentmotion.editor.addImage
import app.absentmotion.editor.addVideo
import app.absentmotion.editor.keepCopy
import app.absentmotion.engine.EngineThread
import app.absentmotion.library.AppSettings
import app.absentmotion.library.DiskThread
import app.absentmotion.library.MediaRelink
import app.absentmotion.library.ProjectSaver
import app.absentmotion.library.ProjectStore
import app.absentmotion.library.ProjectVersions
import app.absentmotion.library.Recovery
import app.absentmotion.library.TemplateStore
import app.absentmotion.media.mediaDeclaration
import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import app.absentmotion.model.ShapeCatalog
import app.absentmotion.model.XmlNode
import app.absentmotion.model.formatFloats
import app.absentmotion.model.withCopiedLayerIds
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class EditorService(private val context: Context) {
    val store = ProjectStore(context)
    val settings = AppSettings(context)
    val templates = TemplateStore(context)
    val recovery = Recovery(File(context.filesDir, "recovery"))
    private val migration by lazy { EffectMigration.read(context.applicationContext) }

    val engine: EngineThread by lazy {
        EngineThread(background = Am.PreviewBg.toArgb(), context = context.applicationContext)
    }

    suspend fun loadScene(id: String): Scene? {
        val started = SystemClock.elapsedRealtime()
        return try {
            val loaded = withContext(DiskThread.dispatcher) {
                store.text(id)?.let { runCatching { store.versions.snapshot(id, it) } }
                store.load(id)
            }
            loaded?.let { scene ->
                withContext(Dispatchers.IO) {
                    ShapeCatalog.load(context.applicationContext)
                    migration.migrate(MediaRelink.relink(context, scene)).scene.also { migrated ->
                        if (migrated != scene) {
                            try {
                                store.save(id, migrated)
                            } catch (e: java.io.IOException) {
                                Log.e("AMStore", "cannot save the updated project $id", e)
                            }
                        }
                    }
                }
            }.also {
                Log.i("AMStart", "project $id loaded in ${SystemClock.elapsedRealtime() - started} ms")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.e("AMStore", "cannot open project $id", e)
            null
        }
    }

    fun parseAndStoreTestXml(path: String): String? {
        val parsed = runCatching { Scene.parse(File(path).readText()) }.getOrElse {
            Log.e("AMTest", "cannot read $path", it)
            return null
        }
        val id = "test-" + File(path).nameWithoutExtension
        store.save(id, parsed)
        return id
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

    suspend fun restoreVersion(id: String, version: ProjectVersions.Version): Boolean = withContext(DiskThread.dispatcher) {
        runCatching { store.restore(id, version) }
            .onFailure { Log.e("AMStore", "cannot restore a version of $id", it) }
            .isSuccess
    }

    suspend fun embedTemplate(state: EditorState, template: Scene) {
        val local = withContext(Dispatchers.IO) { templates.localize(template, store.mediaDir(state.projectId)) }
        val start = state.scene.frameStart(state.frame)
        val id = Layer.newId()
        val copied = local.withCopiedLayerIds().node
        val inner = copied.copy(children = copied.children.filterNot { it.name == "media" })
        val layer = Layer(
            XmlNode(
                "embedScene",
                linkedMapOf(
                    "id" to "$id",
                    "label" to local.title.ifBlank { context.getString(R.string.template) },
                    "startTime" to "$start",
                    "endTime" to "${start + local.totalTime}",
                ),
                listOf(
                    XmlNode(
                        "transform",
                        children = listOf(
                            XmlNode("location", mapOf("value" to formatFloats(floatArrayOf(state.scene.width / 2f, state.scene.height / 2f, 0f)))),
                        ),
                    ),
                    inner,
                ),
            ),
        )
        state.edit { it.add(layer, local.media) }
        state.selectedId = id
    }

    suspend fun addCapturedMedia(state: EditorState, uri: Uri, isVideo: Boolean): Boolean {
        val media = mediaDeclaration(context, uri)?.let { state.keepCopy(context, it) } ?: return false
        if (isVideo) state.addVideo(media) else state.addImage(media)
        return true
    }

    fun createSaver(id: String, onFailed: () -> Unit): ProjectSaver =
        ProjectSaver(id, store, recovery, failed = { _ -> onFailed() })

    fun refreshMedia() {
        engine.refreshMedia()
    }

    fun release() {
        MultiSelect.clear()
        runCatching { engine.audio?.release() }
        runCatching { engine.close() }
    }
}
