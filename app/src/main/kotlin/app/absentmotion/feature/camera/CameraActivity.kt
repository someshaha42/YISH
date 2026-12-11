package app.absentmotion.feature.camera

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.LocalIndication
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import app.absentmotion.audio.SoundFxManager
import app.absentmotion.feature.navigation.FeatureRouter
import app.absentmotion.i18n.AppText
import app.absentmotion.ui.camera.CameraContent
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.PressIndication

class CameraActivity : ComponentActivity() {
    private val viewModel: CameraViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        AppText.install(this)
        SoundFxManager.init(this)

        val args = FeatureRouter.parseCameraLaunch(intent)
        viewModel.setAspectRatio(args.aspectRatio)

        setContent {
            val state by viewModel.uiState.collectAsState()
            val density = LocalDensity.current.density
            val press = remember(Am.PressEditor) { PressIndication(Am.PressEditor) }
            CompositionLocalProvider(
                LocalIndication provides press,
                LocalDensity provides remember(density) { Density(density, 1f) },
            ) {
                CameraContent(
                    aspect = state.aspectRatio,
                    onClose = {
                        setResult(RESULT_CANCELED)
                        finish()
                    },
                    onCaptured = { uri, isVideo ->
                        SoundFxManager.playDone(this@CameraActivity)
                        setResult(RESULT_OK, viewModel.buildCaptureResult(uri, isVideo))
                        finish()
                    },
                )
            }
        }
    }
}
