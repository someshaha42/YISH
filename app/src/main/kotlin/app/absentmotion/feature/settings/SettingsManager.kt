package app.absentmotion.feature.settings

import android.content.Context
import app.absentmotion.library.AppSettings

class SettingsManager(context: Context) {
    val settings: AppSettings = AppSettings(context)
}
