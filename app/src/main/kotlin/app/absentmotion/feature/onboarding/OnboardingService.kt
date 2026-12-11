package app.absentmotion.feature.onboarding

import android.content.Context
import androidx.compose.ui.graphics.toArgb
import app.absentmotion.engine.EngineThread
import app.absentmotion.ui.theme.Am

class OnboardingService(private val context: Context) {
    val engine: EngineThread by lazy {
        EngineThread(background = Am.PreviewBg.toArgb(), context = context.applicationContext)
    }

    fun release() {
        runCatching { engine.close() }
    }
}
