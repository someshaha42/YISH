package app.absentmotion.feature.camera

import android.content.Intent
import android.net.Uri
import app.absentmotion.feature.navigation.FeatureRouter

class CameraManager {
    fun clampAspect(raw: Float): Float =
        if (raw.isFinite() && raw in 0.2f..5f) raw else 16f / 9f

    fun resultIntent(uri: Uri, isVideo: Boolean): Intent = Intent().apply {
        putExtra(FeatureRouter.RESULT_CAPTURED_URI, uri.toString())
        putExtra(FeatureRouter.RESULT_CAPTURED_IS_VIDEO, isVideo)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
