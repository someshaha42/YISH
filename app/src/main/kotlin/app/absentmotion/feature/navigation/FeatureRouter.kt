package app.absentmotion.feature.navigation

import android.content.Context
import android.content.Intent
import app.absentmotion.feature.about.AboutActivity
import app.absentmotion.feature.camera.CameraActivity
import app.absentmotion.feature.editor.EditorActivity
import app.absentmotion.feature.export.ExportActivity
import app.absentmotion.feature.home.HomeActivity
import app.absentmotion.feature.onboarding.OnboardingActivity
import app.absentmotion.feature.settings.SettingsActivity

data class EditorLaunchArgs(
    val projectId: String?,
    val initialFrame: Int = 0,
    val testXmlPath: String? = null,
    val stillName: String? = null,
    val hitPoints: String? = null,
    val benchSeconds: Int = 0,
    val benchProxies: Boolean = false,
    val exportTestKind: String? = null,
    val verifyFile: String? = null,
    val loseGpu: Boolean = false,
    val audioLog: Boolean = false,
)

data class ExportLaunchArgs(
    val projectId: String,
    val frame: Int = 0,
    val fromProjectList: Boolean = false,
)

data class CameraLaunchArgs(
    val aspectRatio: Float = 16f / 9f,
)

object FeatureRouter {
    const val ROUTE_HOME = "home"
    const val ROUTE_ONBOARDING = "onboarding"
    const val ROUTE_SETTINGS = "settings"
    const val ROUTE_ABOUT = "about"
    const val ROUTE_EDITOR = "editor"
    const val ROUTE_EXPORT = "export"
    const val ROUTE_CAMERA = "camera"

    const val EXTRA_PROJECT_ID = "extra_project_id"
    const val EXTRA_FRAME = "frame"
    const val EXTRA_FROM_PROJECT_LIST = "extra_from_project_list"
    const val EXTRA_ASPECT_RATIO = "extra_aspect_ratio"
    const val EXTRA_FORCED_ONBOARDING = "onboarding"
    const val EXTRA_IMPORT_PENDING = "extra_import_pending"

    const val EXTRA_TEST_XML = "xml"
    const val EXTRA_TEST_STILL = "still"
    const val EXTRA_TEST_HIT = "hit"
    const val EXTRA_TEST_BENCH = "bench"
    const val EXTRA_TEST_PROXIES = "proxies"
    const val EXTRA_TEST_EXPORT = "export"
    const val EXTRA_TEST_VERIFY = "verify"
    const val EXTRA_TEST_LOSE_GPU = "losegpu"
    const val EXTRA_TEST_AUDIO_LOG = "audiolog"

    const val RESULT_RESTORED = "result_restored"
    const val RESULT_CAPTURED_URI = "result_captured_uri"
    const val RESULT_CAPTURED_IS_VIDEO = "result_captured_is_video"
    const val RESULT_EXPORT_MODIFIED = "result_export_modified"

    fun homeIntent(context: Context, importPending: Boolean = false): Intent =
        Intent(context, HomeActivity::class.java).apply {
            putExtra(EXTRA_IMPORT_PENDING, importPending)
        }

    fun onboardingIntent(context: Context, forcedStep: String? = null): Intent =
        Intent(context, OnboardingActivity::class.java).apply {
            if (forcedStep != null) putExtra(EXTRA_FORCED_ONBOARDING, forcedStep)
        }

    fun settingsIntent(context: Context): Intent =
        Intent(context, SettingsActivity::class.java)

    fun aboutIntent(context: Context): Intent =
        Intent(context, AboutActivity::class.java)

    fun editorIntent(
        context: Context,
        projectId: String,
        frame: Int = 0,
    ): Intent =
        Intent(context, EditorActivity::class.java).apply {
            putExtra(EXTRA_PROJECT_ID, projectId)
            putExtra(EXTRA_FRAME, frame)
        }

    fun exportIntent(
        context: Context,
        projectId: String,
        frame: Int = 0,
        fromProjectList: Boolean = false,
    ): Intent =
        Intent(context, ExportActivity::class.java).apply {
            putExtra(EXTRA_PROJECT_ID, projectId)
            putExtra(EXTRA_FRAME, frame)
            putExtra(EXTRA_FROM_PROJECT_LIST, fromProjectList)
        }

    fun cameraIntent(context: Context, aspectRatio: Float): Intent =
        Intent(context, CameraActivity::class.java).apply {
            putExtra(EXTRA_ASPECT_RATIO, aspectRatio.takeIf { it.isFinite() && it > 0.05f } ?: (16f / 9f))
        }

    fun parseEditorLaunch(intent: Intent): EditorLaunchArgs = EditorLaunchArgs(
        projectId = intent.getStringExtra(EXTRA_PROJECT_ID),
        initialFrame = intent.getIntExtra(EXTRA_FRAME, 0),
        testXmlPath = intent.getStringExtra(EXTRA_TEST_XML),
        stillName = intent.getStringExtra(EXTRA_TEST_STILL),
        hitPoints = intent.getStringExtra(EXTRA_TEST_HIT),
        benchSeconds = intent.getIntExtra(EXTRA_TEST_BENCH, 0),
        benchProxies = intent.getBooleanExtra(EXTRA_TEST_PROXIES, false),
        exportTestKind = intent.getStringExtra(EXTRA_TEST_EXPORT),
        verifyFile = intent.getStringExtra(EXTRA_TEST_VERIFY),
        loseGpu = intent.getBooleanExtra(EXTRA_TEST_LOSE_GPU, false),
        audioLog = intent.getBooleanExtra(EXTRA_TEST_AUDIO_LOG, false),
    )

    fun parseExportLaunch(intent: Intent): ExportLaunchArgs? {
        val id = intent.getStringExtra(EXTRA_PROJECT_ID)?.takeIf { it.isNotBlank() } ?: return null
        return ExportLaunchArgs(
            projectId = id,
            frame = intent.getIntExtra(EXTRA_FRAME, 0),
            fromProjectList = intent.getBooleanExtra(EXTRA_FROM_PROJECT_LIST, false),
        )
    }

    fun parseCameraLaunch(intent: Intent): CameraLaunchArgs {
        val raw = intent.getFloatExtra(EXTRA_ASPECT_RATIO, 16f / 9f)
        val safe = if (raw.isFinite() && raw in 0.2f..5f) raw else 16f / 9f
        return CameraLaunchArgs(aspectRatio = safe)
    }
}
