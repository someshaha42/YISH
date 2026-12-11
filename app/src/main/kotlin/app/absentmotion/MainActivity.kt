package app.absentmotion

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import app.absentmotion.ai.AiMedia
import app.absentmotion.ai.BackgroundRemoval
import app.absentmotion.audio.SoundFxManager
import app.absentmotion.compat.EffectMigration
import app.absentmotion.engine.EngineThread
import app.absentmotion.export.ExportSettings
import app.absentmotion.feature.editor.EditorActivity
import app.absentmotion.feature.navigation.FeatureRouter
import app.absentmotion.i18n.AppText
import app.absentmotion.library.AppSettings
import app.absentmotion.media.DebugFrameInterpolation
import app.absentmotion.model.Scene
import app.absentmotion.model.ShapeCatalog
import app.absentmotion.ui.animation.AnimatedWebpView
import app.absentmotion.ui.animation.WebpSolidBackdrop
import app.absentmotion.ui.onboarding.FirstRun
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val engine by lazy { EngineThread(background = Am.PreviewBg.toArgb(), context = applicationContext) }
    private lateinit var settings: AppSettings

    override fun onCreate(savedInstanceState: Bundle?) {
        val started = SystemClock.elapsedRealtime()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AppText.install(this)
        settings = AppSettings(this)
        SoundFxManager.init(this)
        lifecycleScope.launch(Dispatchers.IO) { ShapeCatalog.load(applicationContext) }

        val debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (debuggable && handleTestIntent()) {
            setContent {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    WebpSolidBackdrop(R.drawable.bg_solid_dark, Modifier.matchParentSize())
                    AnimatedWebpView(
                        assetPath = "animations/anim_loading.webp",
                        contentDescription = stringResource(R.string.anim_loading_desc),
                        modifier = Modifier.size(64.dp),
                    )
                }
            }
            return
        }

        if (debuggable && intent.hasExtra("xml")) {
            val forward = Intent(this, EditorActivity::class.java).apply {
                replaceExtras(intent)
            }
            startActivity(forward)
            finish()
            return
        }

        val forced = intent.getStringExtra(FeatureRouter.EXTRA_FORCED_ONBOARDING)
            .takeIf { savedInstanceState == null && debuggable }
        val firstRun = FirstRun.of(settings, forced)

        if (firstRun != null) {
            startActivity(FeatureRouter.onboardingIntent(this, forced))
        } else {
            val pendingImport = ImportHandOff.let { false }
            startActivity(
                FeatureRouter.homeIntent(this, pendingImport).apply {
                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                },
            )
        }
        Log.i("AMStart", "MainActivity routed in ${SystemClock.elapsedRealtime() - started} ms")
        finish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (debuggable && (intent.hasExtra("aaccheck") || intent.hasExtra("devicecheck") || intent.hasExtra("capcheck"))) {
            handleTestIntent()
            return
        }
        if (debuggable && intent.hasExtra("xml")) {
            startActivity(Intent(this, EditorActivity::class.java).apply { replaceExtras(intent) })
            finish()
            return
        }
        startActivity(
            FeatureRouter.homeIntent(this, importPending = true).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
        )
        finish()
    }

    private fun handleTestIntent(): Boolean {
        DebugFrameInterpolation.divisor = intent.getIntExtra("interpDivisor", 4)
        DebugFrameInterpolation.levels = intent.getIntExtra("interpLevels", 5)
        DebugFrameInterpolation.iterations = intent.getIntExtra("interpIterations", 6)
        DebugFrameInterpolation.warps = intent.getIntExtra("interpWarps", 1)
        DebugFrameInterpolation.alpha = intent.getFloatExtra("interpAlpha", 0.15f)
        DebugFrameInterpolation.fuse = intent.getIntExtra("interpFuse", 4)
        if (intent.getBooleanExtra("audiolog", false)) engine.audio?.log = true
        if (intent.hasExtra("previewCopies")) settings.previewCopies = intent.getBooleanExtra("previewCopies", true)

        var runningHeadless = false
        if (intent.getBooleanExtra("effectcheck", false)) {
            runningHeadless = true
            lifecycleScope.launch {
                engine.effectCheck(getExternalFilesDir(null)!!)
                Log.i("AMEffects", "effectcheck.json written")
            }
        }
        if (intent.hasExtra("aaccheck")) {
            runningHeadless = true
            val duration = intent.getLongExtra("aaccheck", 32000L).coerceIn(1L, 10_000_000L)
            lifecycleScope.launch {
                try {
                    kotlinx.coroutines.withContext(Dispatchers.IO) {
                        app.absentmotion.export.exportAacForTest(File(getExternalFilesDir(null), "aaccheck.m4a"), duration)
                    }
                    Log.i("AMAac", "done")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e("AMAac", "failed", e)
                }
            }
        }
        if (intent.getBooleanExtra("capcheck", false)) {
            runningHeadless = true
            lifecycleScope.launch {
                try {
                    val caps = app.absentmotion.export.DeviceCapabilities.of(this@MainActivity)
                    val report = caps.runCheckNow(engine)
                    report.toJson().toString().chunked(3000).forEach { Log.i("AMCaps", it) }
                    for (codec in app.absentmotion.export.Codec.entries) {
                        for (side in listOf(1080, 2160)) {
                            Log.i("AMCaps", "check ${codec.name} ${side}p30: ${report.check(ExportSettings(side, 30, codec), side, side * 16 / 9)}")
                        }
                    }
                    Log.i("AMCaps", "done probe=${report.probe?.pixelsPerSecond}")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e("AMCaps", "failed", e)
                }
            }
        }
        if (intent.getBooleanExtra("devicecheck", false)) {
            runningHeadless = true
            lifecycleScope.launch {
                try {
                    checkDevice(this@MainActivity)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e("AMDevice", "failed", e)
                }
            }
        }
        intent.getStringExtra("bgremove")?.let { asset ->
            runningHeadless = true
            val runs = intent.getIntExtra("runs", 3).coerceAtLeast(1)
            lifecycleScope.launch(Dispatchers.IO) { checkBackgroundRemoval(asset, runs) }
        }
        intent.getStringExtra("batch")?.let { list ->
            runningHeadless = true
            val migration = EffectMigration.read(applicationContext)
            lifecycleScope.launch {
                for (line in File(list).readLines().filter { it.isNotBlank() }) {
                    val (path, frame, name) = line.trim().split(' ')
                    val scene = migration.migrate(Scene.parse(File(path).readText())).scene
                    val ok = engine.stillPng(scene.toXml(), scene.frameStart(frame.toInt()), scene.width, scene.height, File(getExternalFilesDir(null), "$name.png"))
                    Log.i("AMTest", "still $name ok=$ok render=${"%.1f".format(Locale.US, engine.lastStillMs)}ms")
                }
                Log.i("AMTest", "batch done")
            }
        }
        return runningHeadless
    }

    private suspend fun checkBackgroundRemoval(asset: String, runs: Int) {
        try {
            val input = File(asset).takeIf { it.isFile } ?: File(cacheDir, "bgremove-" + asset.substringAfterLast('/')).also { file ->
                assets.open(asset).use { source -> file.outputStream().use { source.copyTo(it) } }
            }
            val times = mutableListOf<Long>()
            var output: AiMedia? = null
            repeat(runs) {
                output?.file?.delete()
                val start = SystemClock.elapsedRealtime()
                output = BackgroundRemoval.run(applicationContext, Uri.fromFile(input).toString(), null, engine.maxPictureSize()) { _, _ -> }
                times += SystemClock.elapsedRealtime() - start
            }
            val result = File(getExternalFilesDir(null), "bgremove.png")
            checkNotNull(output).file.let { it.copyTo(result, overwrite = true); it.delete() }
            val source = checkNotNull(BitmapFactory.decodeFile(input.path))
            val cut = checkNotNull(BitmapFactory.decodeFile(result.path))
            val pixels = IntArray(cut.width * cut.height).also { cut.getPixels(it, 0, cut.width, 0, 0, cut.width, cut.height) }
            val clear = pixels.count { it ushr 24 <= 8 }
            val solid = pixels.count { it ushr 24 >= 247 }
            val ok = cut.width == source.width && cut.height == source.height && clear > 0 && solid > 0
            Log.i("AMTest", "bgremove $asset ${source.width}x${source.height} -> ${cut.width}x${cut.height} transparent=$clear opaque=$solid ms=$times ok=$ok")
        } catch (e: Throwable) {
            Log.e("AMTest", "bgremove failed", e)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        engine.close()
    }
}
