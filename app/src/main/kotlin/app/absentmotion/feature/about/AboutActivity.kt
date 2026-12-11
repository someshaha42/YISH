package app.absentmotion.feature.about

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.LocalIndication
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import app.absentmotion.i18n.AppText
import app.absentmotion.library.AppSettings
import app.absentmotion.ui.editor.PhoneScreen
import app.absentmotion.ui.home.AboutContent
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.PressIndication

class AboutActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AppText.install(this)
        AppSettings(this)

        setContent {
            var showLicences by remember { mutableStateOf(false) }
            val light = Am.Card.luminance() > 0.5f
            LaunchedEffect(light) {
                val transparent = android.graphics.Color.TRANSPARENT
                enableEdgeToEdge(if (light) SystemBarStyle.light(transparent, transparent) else SystemBarStyle.dark(transparent))
            }
            BackHandler(showLicences) { showLicences = false }
            val density = LocalDensity.current.density
            val press = remember(Am.PressHome) { PressIndication(Am.PressHome) }
            CompositionLocalProvider(
                LocalIndication provides press,
                LocalDensity provides remember(density) { Density(density, 1f) },
            ) {
                PhoneScreen {
                    AboutContent(
                        onClose = { finish() },
                        licences = showLicences,
                        onLicencesChange = { showLicences = it },
                    )
                }
            }
        }
    }
}
