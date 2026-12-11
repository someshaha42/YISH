package app.absentmotion.ui.editor.panels

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.absentmotion.R
import app.absentmotion.engine.NativeEngine
import app.absentmotion.model.Easing

@Composable
internal fun CurveThumb(easing: Easing, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(72.px, 72.px)) {
        val x0 = size.width * 7f / 72f
        val span = size.width * 58f / 72f
        val y0 = size.height * 65f / 72f
        val samples = NativeEngine.ease(easing.toString(), FloatArray(49) { it / 48f })
        val path = Path()
        for (i in samples.indices) {
            val pt = Offset(x0 + span * i / 48f, y0 - span * samples[i])
            if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
        }
        drawPath(path, tint, style = Stroke(3.6f * size.width / 72f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
internal fun ReverseIcon(tint: Color, modifier: Modifier = Modifier) {
    Icon(
        painter = painterResource(R.drawable.ic_easing_reverse),
        contentDescription = null,
        modifier = modifier.size(30.dp),
        tint = tint,
    )
}

@Composable
internal fun ChevronIcon(next: Boolean, tint: Color) {
    Icon(
        painter = painterResource(if (next) R.drawable.ic_easing_chevron_right else R.drawable.ic_easing_chevron_left),
        contentDescription = null,
        modifier = Modifier.size(16.dp),
        tint = tint,
    )
}
