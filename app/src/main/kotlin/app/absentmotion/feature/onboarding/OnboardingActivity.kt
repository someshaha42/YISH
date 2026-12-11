package app.absentmotion.feature.onboarding

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.LocalIndication
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import app.absentmotion.audio.SoundFxManager
import app.absentmotion.feature.navigation.FeatureRouter
import app.absentmotion.i18n.AppText
import app.absentmotion.ui.onboarding.Onboarding
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.PressIndication

class OnboardingActivity : ComponentActivity() {
    private val viewModel: OnboardingViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AppText.install(this)
        SoundFxManager.init(this)

        val forced = intent.getStringExtra(FeatureRouter.EXTRA_FORCED_ONBOARDING)
        viewModel.initialize(if (savedInstanceState == null) forced else null)

        setContent {
            val state by viewModel.uiState.collectAsState()
            LaunchedEffect(state.completed) {
                if (state.completed) {
                    startActivity(FeatureRouter.homeIntent(this@OnboardingActivity))
                    finish()
                }
            }
            val light = Am.homeIsLight
            LaunchedEffect(light) {
                val transparent = android.graphics.Color.TRANSPARENT
                enableEdgeToEdge(if (light) SystemBarStyle.light(transparent, transparent) else SystemBarStyle.dark(transparent))
            }
            val density = LocalDensity.current.density
            val press = remember(Am.PressHome) { PressIndication(Am.PressHome) }
            CompositionLocalProvider(
                LocalIndication provides press,
                LocalDensity provides remember(density) { Density(density, 1f) },
            ) {
                state.firstRun?.let { first ->
                    Onboarding(
                        settings = viewModel.settings,
                        first = first,
                        engine = { viewModel.service.engine },
                        onDone = { viewModel.completeOnboarding() },
                    )
                }
            }
        }
    }
}
