package app.absentmotion.feature.home

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import app.absentmotion.ImportHandOff
import app.absentmotion.audio.SoundFxManager
import app.absentmotion.feature.navigation.FeatureRouter
import app.absentmotion.i18n.AppText
import app.absentmotion.ui.editor.LocalWide
import app.absentmotion.ui.editor.isTablet
import app.absentmotion.ui.editor.wideEditor
import app.absentmotion.ui.home.HomeScreen
import app.absentmotion.ui.home.OpeningOverlay
import app.absentmotion.ui.home.RecoveryDialog
import app.absentmotion.ui.home.TemplateEditor
import app.absentmotion.ui.home.VersionHistory
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.PressIndication
import app.absentmotion.ui.theme.enterFade

class HomeActivity : ComponentActivity() {
    private val viewModel: HomeViewModel by viewModels()

    private val settingsLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK && result.data?.getBooleanExtra(FeatureRouter.RESULT_RESTORED, false) == true) {
            viewModel.bumpProjectsChanged()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AppText.install(this)
        SoundFxManager.init(this)
        followScreenSize(resources.configuration)
        consumePendingImports()

        setContent {
            val state by viewModel.uiState.collectAsState()
            val editingTemplate = state.editingTemplateId
            val light = if (editingTemplate == null) Am.homeIsLight else Am.editorIsLight

            LaunchedEffect(light) {
                val transparent = android.graphics.Color.TRANSPARENT
                enableEdgeToEdge(if (light) SystemBarStyle.light(transparent, transparent) else SystemBarStyle.dark(transparent))
            }

            LaunchedEffect(Unit) {
                viewModel.effects.collect { effect ->
                    when (effect) {
                        is HomeEffect.OpenEditor -> startActivity(FeatureRouter.editorIntent(this@HomeActivity, effect.projectId))
                    }
                }
            }

            val density = LocalDensity.current.density
            val press = remember(Am.PressHome) { PressIndication(Am.PressHome) }
            val screen = LocalConfiguration.current
            CompositionLocalProvider(
                LocalIndication provides press,
                LocalDensity provides remember(density) { Density(density, 1f) },
                LocalWide provides wideEditor(screen.smallestScreenWidthDp, screen.screenWidthDp),
            ) {
                Box(Modifier.fillMaxSize().enterFade()) {
                    HomeScreen(
                        store = viewModel.service.store,
                        settings = viewModel.service.settings,
                        onOpen = { id -> startActivity(FeatureRouter.editorIntent(this@HomeActivity, id)) },
                        onExport = { id -> startActivity(FeatureRouter.exportIntent(this@HomeActivity, id, frame = 0, fromProjectList = true)) },
                        imported = state.imported,
                        onImportShown = { viewModel.clearImported() },
                        onImportFile = { uri -> viewModel.importUris(listOf(uri)) },
                        onTemplate = { id -> viewModel.openTemplateEditor(id) },
                        onHistory = { info -> viewModel.showHistory(info) },
                        onCollect = { id -> viewModel.collectMedia(id) },
                        changes = state.projectsChanged,
                        onOpenSettings = { settingsLauncher.launch(FeatureRouter.settingsIntent(this@HomeActivity)) },
                        onOpenAbout = { startActivity(FeatureRouter.aboutIntent(this@HomeActivity)) },
                    )
                    editingTemplate?.let { id ->
                        TemplateEditor(
                            id,
                            viewModel.service.engine,
                            viewModel.service.settings,
                            onClose = { viewModel.openTemplateEditor(null) },
                        ) { scene -> viewModel.createFromTemplate(scene) }
                    }
                }
                if (state.busy) OpeningOverlay { viewModel.cancelActiveTask() }
                state.historyFor?.let { (id, title, damaged) ->
                    VersionHistory(
                        viewModel.service.store,
                        id,
                        title,
                        viewModel.service.engine,
                        onRestore = { viewModel.restoreVersion(id, it) },
                        onDelete = if (damaged) { { viewModel.deleteDamaged(id) } } else null,
                    ) { viewModel.dismissHistory() }
                }
                if (!state.busy) {
                    state.recovered?.let { offer ->
                        RecoveryDialog(
                            offer.title,
                            onRestore = { viewModel.answerRecovery(offer, true) },
                        ) { viewModel.answerRecovery(offer, false) }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumePendingImports()
    }

    override fun onResume() {
        super.onResume()
        viewModel.service.refreshMedia()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        followScreenSize(newConfig)
    }

    private fun consumePendingImports() {
        val uris = ImportHandOff.take().map(Uri::parse)
        if (uris.isNotEmpty()) viewModel.importUris(uris)
    }

    private fun followScreenSize(config: Configuration) {
        val wanted = if (isTablet(config.smallestScreenWidthDp)) ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        if (requestedOrientation != wanted) requestedOrientation = wanted
    }
}
