package app.absentmotion.feature.export

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.absentmotion.R
import app.absentmotion.audio.SoundFxManager
import app.absentmotion.feature.navigation.FeatureRouter
import app.absentmotion.i18n.AppText
import app.absentmotion.library.AppSettings
import app.absentmotion.ui.animation.AnimatedWebpView
import app.absentmotion.ui.animation.WebpSolidBackdrop
import app.absentmotion.ui.export.ExportScreen
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.PressIndication

class ExportActivity : ComponentActivity() {
    private val viewModel: ExportViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AppText.install(this)
        AppSettings(this)
        SoundFxManager.init(this)

        val args = FeatureRouter.parseExportLaunch(intent)
        if (args == null) {
            Toast.makeText(this, getString(R.string.could_not_open_this_project), Toast.LENGTH_LONG).show()
            finish()
            return
        }
        viewModel.load(args)

        setContent {
            val state by viewModel.uiState.collectAsState()
            val light = Am.homeIsLight
            LaunchedEffect(light) {
                val transparent = android.graphics.Color.TRANSPARENT
                enableEdgeToEdge(if (light) SystemBarStyle.light(transparent, transparent) else SystemBarStyle.dark(transparent))
            }
            LaunchedEffect(state) {
                if (state is ExportUiState.Failed) {
                    Toast.makeText(this@ExportActivity, getString(R.string.could_not_open_this_project), Toast.LENGTH_LONG).show()
                    finish()
                }
            }
            val density = LocalDensity.current.density
            val press = remember(Am.PressHome) { PressIndication(Am.PressHome) }
            CompositionLocalProvider(
                LocalIndication provides press,
                LocalDensity provides remember(density) { Density(density, 1f) },
            ) {
                when (val ui = state) {
                    is ExportUiState.Loading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            WebpSolidBackdrop(R.drawable.bg_solid_scrim, Modifier.matchParentSize())
                            AnimatedWebpView(
                                assetPath = "animations/anim_loading.webp",
                                contentDescription = stringResource(R.string.anim_loading_desc),
                                modifier = Modifier.size(64.dp),
                            )
                        }
                    }
                    is ExportUiState.Ready -> {
                        ExportScreen(
                            scene = ui.scene,
                            frame = ui.frame,
                            engine = viewModel.service.engine,
                            fromProjectList = ui.fromProjectList,
                            onClose = { finish() },
                        )
                    }
                    is ExportUiState.Failed -> Unit
                }
            }
        }
    }
}
