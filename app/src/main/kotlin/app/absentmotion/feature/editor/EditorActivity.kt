package app.absentmotion.feature.editor

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.lifecycle.lifecycleScope
import app.absentmotion.audio.AudioClip
import app.absentmotion.audio.SoundFxManager
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.ElementNav
import app.absentmotion.export.ExportKind
import app.absentmotion.export.Exporter
import app.absentmotion.export.FolderExport
import app.absentmotion.export.MediaStoreExport
import app.absentmotion.export.defaultSettings
import app.absentmotion.export.fixedFormat
import app.absentmotion.export.verifyExport
import app.absentmotion.export.verificationSummary
import app.absentmotion.feature.navigation.EditorLaunchArgs
import app.absentmotion.feature.navigation.FeatureRouter
import app.absentmotion.i18n.AppText
import app.absentmotion.i18n.Ltr
import app.absentmotion.runBench
import app.absentmotion.ui.editor.EditorScreen
import app.absentmotion.ui.editor.LocalWide
import app.absentmotion.ui.editor.isTablet
import app.absentmotion.ui.editor.wideEditor
import app.absentmotion.ui.home.EmbedRequest
import app.absentmotion.ui.home.OpenFailedDialog
import app.absentmotion.ui.home.OpeningOverlay
import app.absentmotion.ui.home.TemplateEditor
import app.absentmotion.ui.home.VersionHistory
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.PressIndication
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

class EditorActivity : ComponentActivity() {
    private val viewModel: EditorViewModel by viewModels()
    private var launchedTestXml = false

    private val cameraLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val state = viewModel.currentState
        if (result.resultCode == RESULT_OK) {
            val uriStr = result.data?.getStringExtra(FeatureRouter.RESULT_CAPTURED_URI)
            val isVideo = result.data?.getBooleanExtra(FeatureRouter.RESULT_CAPTURED_IS_VIDEO, false) ?: false
            if (!uriStr.isNullOrBlank()) {
                viewModel.handleCapturedMedia(Uri.parse(uriStr), isVideo)
                return@registerForActivityResult
            }
        }
        state?.cameraOpen = false
    }

    private val exportLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        viewModel.currentState?.exportOpen = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AppText.install(this)
        SoundFxManager.init(this)
        followScreenSize(resources.configuration)

        ElementNav.open = { id -> viewModel.switchProject(id) }

        val args = FeatureRouter.parseEditorLaunch(intent)
        handleLaunchArgs(args)

        setContent {
            val uiState by viewModel.uiState.collectAsState()
            val light = Am.editorIsLight
            LaunchedEffect(light) {
                val transparent = android.graphics.Color.TRANSPARENT
                enableEdgeToEdge(if (light) SystemBarStyle.light(transparent, transparent) else SystemBarStyle.dark(transparent))
            }

            val density = LocalDensity.current.density
            val press = remember(Am.PressEditor) { PressIndication(Am.PressEditor) }
            val screen = LocalConfiguration.current

            CompositionLocalProvider(
                LocalIndication provides press,
                LocalDensity provides remember(density) { Density(density, 1f) },
                LocalWide provides wideEditor(screen.smallestScreenWidthDp, screen.screenWidthDp),
            ) {
                when (val ui = uiState) {
                    is EditorUiState.Loading -> {
                        OpeningOverlay {
                            viewModel.cancelLoad()
                            finish()
                        }
                    }
                    is EditorUiState.OpenFailed -> {
                        if (ui.showHistory) {
                            VersionHistory(
                                store = viewModel.service.store,
                                id = ui.projectId,
                                title = "",
                                engine = viewModel.service.engine,
                                onRestore = { viewModel.restoreVersion(ui.projectId, it) },
                            ) { finish() }
                        } else {
                            OpenFailedDialog(
                                onHistory = { viewModel.showFailureHistory(ui.projectId) },
                                onDismiss = { finish() },
                            )
                        }
                    }
                    is EditorUiState.Ready -> {
                        val open = ui.state
                        LaunchedEffect(open) {
                            if (launchedTestXml) {
                                launchedTestXml = false
                                runDebugHarness(open, args)
                            }
                        }
                        LaunchedEffect(open.exportOpen) {
                            if (open.exportOpen) {
                                viewModel.flushForExport { flushed ->
                                    exportLauncher.launch(
                                        FeatureRouter.exportIntent(
                                            this@EditorActivity,
                                            flushed.projectId,
                                            frame = flushed.frame,
                                            fromProjectList = false,
                                        ),
                                    )
                                }
                            }
                        }
                        LaunchedEffect(open.cameraOpen) {
                            if (open.cameraOpen) {
                                open.playing = false
                                val aspect = open.scene.width.toFloat() / open.scene.height.coerceAtLeast(1)
                                cameraLauncher.launch(FeatureRouter.cameraIntent(this@EditorActivity, aspect))
                            }
                        }
                        Box(Modifier.fillMaxSize()) {
                            val embed = EmbedRequest.templateId
                            if (embed != null) {
                                TemplateEditor(
                                    embed,
                                    viewModel.service.engine,
                                    viewModel.service.settings,
                                    onClose = { viewModel.endEmbed(open) },
                                ) { scene -> viewModel.embedTemplate(open, scene) }
                            } else {
                                key(open) {
                                    Ltr {
                                        EditorScreen(
                                            state = open,
                                            onExit = { viewModel.closeEditor { finish() } },
                                            externalCamera = true,
                                        )
                                    }
                                }
                            }
                        }
                        if (open.historyOpen) {
                            VersionHistory(
                                store = viewModel.service.store,
                                id = open.projectId,
                                title = open.scene.title,
                                engine = viewModel.service.engine,
                                onRestore = { viewModel.restoreVersion(open.projectId, it) },
                            ) { open.historyOpen = false }
                        }
                    }
                }
            }
        }
    }

    private fun handleLaunchArgs(args: EditorLaunchArgs) {
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            if (args.audioLog) viewModel.service.engine.audio?.log = true
            val xmlPath = args.testXmlPath
            if (!xmlPath.isNullOrBlank()) {
                val testId = viewModel.service.parseAndStoreTestXml(xmlPath)
                if (testId != null) {
                    launchedTestXml = true
                    viewModel.openProject(testId, args.initialFrame)
                    return
                }
            }
        }
        val projectId = args.projectId
        if (!projectId.isNullOrBlank()) {
            viewModel.openProject(projectId, args.initialFrame)
        } else {
            finish()
        }
    }

    private fun runDebugHarness(state: EditorState, args: EditorLaunchArgs) {
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        val scene = state.scene
        args.exportTestKind?.let { kindName ->
            val kind = mapOf(
                "video" to ExportKind.Video, "gif" to ExportKind.Gif, "frame" to ExportKind.Frame,
                "frameas" to ExportKind.FrameAs, "sequence" to ExportKind.Sequence, "xml" to ExportKind.Xml,
                "package" to ExportKind.Package, "audio" to ExportKind.Audio,
            )[kindName]
            if (kind != null) {
                val s = defaultSettings(kind, scene).fixedFormat()
                val dir = getExternalFilesDir(null)!!
                val name = if (kind == ExportKind.Sequence) "export.seq" else "export"
                lifecycleScope.launch {
                    runCatching {
                        val started = SystemClock.elapsedRealtime()
                        val mediaStore = intent.getBooleanExtra("mediastore", false)
                        val result = Exporter(applicationContext, viewModel.service.engine, if (mediaStore) MediaStoreExport(applicationContext) else FolderExport(dir))
                            .export(kind, scene, s, state.frame, name) { }
                        result.verification?.let { Log.i("AMExport", "verify " + verificationSummary(it)) }
                        Log.i("AMExport", "done ms=${SystemClock.elapsedRealtime() - started}")
                    }.onFailure { Log.e("AMExport", "failed", it) }
                }
            }
        }
        args.verifyFile?.let { file ->
            lifecycleScope.launch {
                val kind = if (file.endsWith(".mp4") || file.endsWith(".mkv")) ExportKind.Video else ExportKind.Audio
                val expect = app.absentmotion.export.expectationFor(kind, scene, defaultSettings(kind, scene), AudioClip.of(scene).isNotEmpty())!!
                val v = verifyExport(applicationContext, Uri.fromFile(File(file)), expect)
                Log.i("AMExport", "verify " + verificationSummary(v))
            }
        }
        lifecycleScope.launch {
            try {
                viewModel.service.engine.awaitMedia()
                runCatching { viewModel.service.engine.awaitVideoFrames(scene, state.timeMs) }
                args.stillName?.let { name ->
                    val ok = viewModel.service.engine.stillPng(scene.toXml(), state.timeMs, scene.width, scene.height, File(getExternalFilesDir(null), "$name.png"))
                    Log.i("AMTest", "still $name ok=$ok")
                }
                args.hitPoints?.split(';')?.forEach { point ->
                    val xy = point.split(',').mapNotNull { it.trim().toFloatOrNull() }
                    if (xy.size == 2) Log.i("AMTest", "hit $point ${viewModel.service.engine.hitTest(xy[0], xy[1], state.timeMs)}")
                }
                if (args.benchSeconds > 0) {
                    runBench(this@EditorActivity, state, args.benchSeconds, args.benchProxies)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w("AMTest", "debug harness aborted", e)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val args = FeatureRouter.parseEditorLaunch(intent)
        if (!args.testXmlPath.isNullOrBlank()) {
            handleLaunchArgs(args)
            return
        }
        val state = viewModel.currentState ?: return
        val frame = args.initialFrame.coerceIn(0, state.scene.lastFrame)
        if (args.loseGpu && applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            window.decorView.postDelayed({ viewModel.service.engine.simulateGpuLoss = true; state.frame = frame }, 2000)
        } else if (intent.hasExtra(FeatureRouter.EXTRA_FRAME)) {
            state.frame = frame
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        followScreenSize(newConfig)
    }

    private fun followScreenSize(config: Configuration) {
        val wanted = if (isTablet(config.smallestScreenWidthDp)) ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        if (requestedOrientation != wanted) requestedOrientation = wanted
    }

    override fun onPause() {
        super.onPause()
        viewModel.currentState?.saver?.flush()
    }

    override fun onStop() {
        super.onStop()
        viewModel.currentState?.let {
            it.playing = false
            viewModel.service.engine.audio?.stop()
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.service.refreshMedia()
    }
}
