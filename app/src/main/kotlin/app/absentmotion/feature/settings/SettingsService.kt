package app.absentmotion.feature.settings

import android.content.Context
import app.absentmotion.ai.CaptionModel
import app.absentmotion.media.VideoProxies

class SettingsService(private val context: Context) {
    fun proxyCacheBytes(): Long = VideoProxies.bytes(context)
    fun clearProxyCache() = VideoProxies.clear(context)
    fun captionModelBytes(): Long = CaptionModel.file(context).length()
    fun clearCaptionModel() = CaptionModel.remove(context)
}
