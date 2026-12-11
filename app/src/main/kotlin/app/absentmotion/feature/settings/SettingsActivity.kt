package app.absentmotion.feature.settings

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import app.absentmotion.R
import app.absentmotion.audio.SoundFxManager
import app.absentmotion.feature.navigation.FeatureRouter
import app.absentmotion.i18n.AppText
import app.absentmotion.ui.home.HomeIcons
import app.absentmotion.ui.home.SettingsContent
import app.absentmotion.ui.home.TitleBar
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.PressIndication

class SettingsActivity : ComponentActivity() {
    private val viewModel: SettingsViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AppText.install(this)
        SoundFxManager.init(this)

        setContent {
            val state by viewModel.uiState.collectAsState()
            val light = Am.homeIsLight
            LaunchedEffect(light) {
                val transparent = android.graphics.Color.TRANSPARENT
                enableEdgeToEdge(if (light) SystemBarStyle.light(transparent, transparent) else SystemBarStyle.dark(transparent))
            }
            LaunchedEffect(state.restoredBackup) {
                if (state.restoredBackup) {
                    setResult(RESULT_OK, Intent().putExtra(FeatureRouter.RESULT_RESTORED, true))
                }
            }
            val density = LocalDensity.current.density
            val press = remember(Am.PressHome) { PressIndication(Am.PressHome) }
            CompositionLocalProvider(
                LocalIndication provides press,
                LocalDensity provides remember(density) { Density(density, 1f) },
            ) {
                Column(Modifier.fillMaxSize().background(Am.Card)) {
                    TitleBar(
                        title = stringResource(R.string.settings),
                        icon = HomeIcons.Close,
                        description = stringResource(R.string.action_close),
                        onClick = { finish() },
                    )
                    SettingsContent(
                        settings = viewModel.manager.settings,
                        onRestored = { viewModel.markRestored() },
                        onOpenAbout = { startActivity(FeatureRouter.aboutIntent(this@SettingsActivity)) },
                        modifier = Modifier.weight(1f).background(Am.Card),
                    )
                }
            }
        }
    }
}
