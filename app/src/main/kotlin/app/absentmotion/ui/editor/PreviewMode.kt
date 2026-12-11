package app.absentmotion.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.MultiSelect
import app.absentmotion.library.PreviewQuality
import androidx.compose.ui.res.stringResource
import app.absentmotion.R
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.absentmotion.ui.theme.Am

private val PanelBg = Color(0xFF333750)
private val ZoomBg = Color(0xFF191B27)
private val DisabledTint = Color(0xFF818390)

@Composable
internal fun PreviewModePanel(state: EditorState, modifier: Modifier = Modifier) {
    val selected = state.selectedId != null || MultiSelect.ids.isNotEmpty()
    val hasCamera = state.scene.layers.any { it.kind == "camera" }
    Column(modifier.width(55.dp).fillMaxHeight().background(PanelBg).pointerInput(Unit) {}) {
        val cell = Modifier.weight(1f)
        ModeCell(cell, true, { state.pixelMode = !state.pixelMode }, stringResource(R.string.a11y_pixel_preview)) { PixelIcon(state.pixelMode) }
        ModeCell(cell, true, { state.gridMode = !state.gridMode }, stringResource(R.string.camera_grid)) { GridIcon(state.gridMode) }
        ModeCell(cell, selected, { state.soloMode = (state.soloMode + 1) % 3 }, stringResource(R.string.a11y_solo)) { SoloIcon(state.soloMode, selected) }
        ModeCell(cell, hasCamera, { state.cameraMode = !state.cameraMode }, stringResource(R.string.camerapanel_tab_camera_view)) { CameraIcon(state.cameraMode, hasCamera) }
        val quality = state.settings.previewQuality
        ModeCell(cell, true, { state.settings.previewQuality = PreviewQuality.entries[(quality.ordinal + 1) % PreviewQuality.entries.size] }) {
            Text(stringResource(quality.label), color = if (quality == PreviewQuality.Full) Color.White else Am.Accent, fontSize = 10.sp, maxLines = 1)
        }
        val fullBlur = state.settings.fullMotionBlur
        ModeCell(cell, true, { state.settings.fullMotionBlur = !fullBlur }) {
            Text(stringResource(if (fullBlur) R.string.preview_full_blur else R.string.preview_fast_blur), color = if (fullBlur) Am.Accent else Color.White, fontSize = 10.sp,
                lineHeight = 11.sp, maxLines = 2, textAlign = TextAlign.Center)
        }
        ZoomBlock(state)
    }
}

@Composable
private fun ModeCell(modifier: Modifier, enabled: Boolean, onClick: () -> Unit, description: String? = null, icon: @Composable () -> Unit) {
    Box(modifier.fillMaxWidth().then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
        .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier), Alignment.Center) { icon() }
}

@Composable
private fun ZoomBlock(state: EditorState) {
    Column(Modifier.fillMaxWidth().height(127.dp).padding(5.dp).clip(RoundedCornerShape(3.dp)).background(ZoomBg)) {
        val zoomIn = stringResource(R.string.a11y_zoom_in)
        val zoomOut = stringResource(R.string.a11y_zoom_out)
        Box(Modifier.weight(1f).fillMaxWidth().semantics { contentDescription = zoomIn }.clickable { state.zoomStep(true) }, Alignment.Center) {
            Canvas(Modifier.size(8.dp)) { units(8f) {
                drawLine(Color.White, Offset(4f, 0.8f), Offset(4f, 7.2f), 1.2f, StrokeCap.Round)
                drawLine(Color.White, Offset(7.2f, 4f), Offset(0.8f, 4f), 1.2f, StrokeCap.Round)
            } }
        }
        Box(Modifier.height(20.dp).fillMaxWidth(), Alignment.Center) {
            Text("${(state.canvasZoom * 100).toInt()}%", color = Color.White, fontSize = 10.sp, textAlign = TextAlign.Center, maxLines = 1)
        }
        Box(Modifier.weight(1f).fillMaxWidth().semantics { contentDescription = zoomOut }.clickable { state.zoomStep(false) }, Alignment.Center) {
            Canvas(Modifier.size(8.dp)) { units(8f) { drawLine(Color.White, Offset(7.2f, 4f), Offset(0.8f, 4f), 1.2f, StrokeCap.Round) } }
        }
    }
}

private fun DrawScope.units(width: Float, block: DrawScope.() -> Unit) = scale(size.width / width, Offset.Zero, block)

private fun round(width: Float) = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)

@Composable
private fun PixelIcon(on: Boolean) {
    val colour = if (on) Am.Accent else Color.White
    Canvas(Modifier.size(24.dp)) { units(24f) {
        for (row in 0..2) for (col in 0..2) {
            val at = Offset(3.5f + col * 6f, 3.5f + row * 6f)
            if (on && col <= row) drawRect(colour, at, Size(5f, 5f))
            else drawRect(colour, at + Offset(0.6f, 0.6f), Size(3.8f, 3.8f), style = Stroke(1.2f))
        }
    } }
}

@Composable
private fun GridIcon(on: Boolean) {
    val colour = if (on) Am.Accent else Color.White
    Canvas(Modifier.size(24.dp)) { units(24f) {
        val stroke = round(1.5f)
        drawRoundRect(colour, Offset(3f, 3f), Size(18f, 18f), CornerRadius(2f, 2f), style = stroke)
        drawLine(colour, Offset(3f, 9f), Offset(21f, 9f), 1.5f, StrokeCap.Round)
        drawLine(colour, Offset(3f, 15f), Offset(21f, 15f), 1.5f, StrokeCap.Round)
        drawLine(colour, Offset(9f, 3f), Offset(9f, 21f), 1.5f, StrokeCap.Round)
        drawLine(colour, Offset(15f, 3f), Offset(15f, 21f), 1.5f, StrokeCap.Round)
    } }
}

@Composable
private fun SoloIcon(mode: Int, enabled: Boolean) {
    val colour = if (mode == 0) Color.White else Am.Accent
    val top = Path().apply {
        moveTo(12.5f, 3.4f); lineTo(23f, 8.8f); lineTo(12.5f, 14.2f); lineTo(2f, 8.8f); close()
    }
    val bottom = Path().apply {
        moveTo(2f, 13.6f); lineTo(12.5f, 19f); lineTo(23f, 13.6f); lineTo(12.5f, 8.2f); close()
    }
    val under = Path.combine(PathOperation.Difference, bottom, top)
    Canvas(Modifier.size(25.dp, 22.dp).alpha(if (enabled) 1f else DimAlpha)) { units(25f) {
        drawPath(under, colour, alpha = when (mode) { 0 -> 0.7f; 1 -> 0.3f; else -> 0.8f })
        drawPath(top, colour, alpha = when (mode) { 0 -> 0.92f; 1 -> 1f; else -> 0.5f })
        drawPath(top, colour, style = round(1.3f))
    } }
}

@Composable
private fun CameraIcon(on: Boolean, enabled: Boolean) {
    val colour = if (!enabled) DisabledTint else if (on) Am.Accent else Color.White
    val lens = Path().apply {
        moveTo(16f, 10.5f); lineTo(21.6f, 7.6f); lineTo(21.6f, 16.4f); lineTo(16f, 13.3f); close()
    }
    Canvas(Modifier.size(27.dp, 23.dp)) { units(27f) {
        withTransform({ translate(13.5f, 11.5f); scale(1.1f, 1.1f, Offset.Zero); translate(-12f, -12f) }) {
            val stroke = round(1.5f)
            if (on) {
                drawRoundRect(colour, Offset(2f, 6f), Size(14f, 12f), CornerRadius(2f, 2f))
                drawPath(lens, colour)
            }
            drawRoundRect(colour, Offset(2f, 6f), Size(14f, 12f), CornerRadius(2f, 2f), style = stroke)
            drawPath(lens, colour, style = stroke)
            if (!on) drawLine(colour, Offset(2f, 2f), Offset(22f, 22f), 1.6f, StrokeCap.Round)
        }
    } }
}

@Composable
internal fun CanvasZoomIcon(on: Boolean, guide: Boolean) {
    val glyph = if (guide) Color.Black.copy(alpha = 0.4f) else if (on) Am.Accent else Color.White
    Canvas(Modifier.size(28.dp)) { units(28f) {
        drawRoundRect(if (guide) Color.White.copy(alpha = 0.2f) else Color(0xFF2C3046), size = Size(28f, 28f), cornerRadius = CornerRadius(3f))
        withTransform({ translate(14f, 14f); scale(0.8f, 0.8f, Offset.Zero); translate(-12f, -12f) }) {
            drawCircle(glyph, radius = 8f, center = Offset(11f, 11f), style = round(1.9f))
            drawLine(glyph, Offset(21f, 21f), Offset(16.65f, 16.65f), 1.9f, StrokeCap.Round)
            drawLine(glyph, Offset(11f, 8f), Offset(11f, 14f), 1.9f, StrokeCap.Round)
            drawLine(glyph, Offset(8f, 11f), Offset(14f, 11f), 1.9f, StrokeCap.Round)
        }
    } }
}
