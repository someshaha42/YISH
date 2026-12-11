package app.absentmotion.ui.editor

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.absentmotion.R
import app.absentmotion.audio.SoundFxManager
import app.absentmotion.ui.interaction.interactiveTouch
import app.absentmotion.ui.theme.Am

internal object ChromeIcons {
    @DrawableRes val Exit = R.drawable.ic_chrome_exit
    @DrawableRes val Back = R.drawable.ic_chrome_back
    @DrawableRes val Gear = R.drawable.ic_chrome_gear
    @DrawableRes val Share = R.drawable.ic_chrome_share
    @DrawableRes val Trash = R.drawable.ic_chrome_trash
    @DrawableRes val More = R.drawable.ic_chrome_more
    @DrawableRes val Undo = R.drawable.ic_chrome_undo
    @DrawableRes val Redo = R.drawable.ic_chrome_redo
    @DrawableRes val SkipBack = R.drawable.ic_chrome_skip_back
    @DrawableRes val SkipForward = R.drawable.ic_chrome_skip_forward
    @DrawableRes val Play = R.drawable.ic_chrome_play
    @DrawableRes val PlayRepeat = R.drawable.ic_chrome_play_repeat
    @DrawableRes val Pause = R.drawable.ic_chrome_pause
    @DrawableRes val CopyPaste = R.drawable.ic_chrome_copy_paste
    @DrawableRes val PreviewMode = R.drawable.ic_chrome_preview_mode
    @DrawableRes val PreviewModeOpen = R.drawable.ic_chrome_preview_mode_open
    @DrawableRes val PreviewCamera = R.drawable.ic_chrome_preview_camera
    @DrawableRes val Duplicate = R.drawable.ic_chrome_duplicate
    @DrawableRes val Copy = R.drawable.ic_chrome_copy
    @DrawableRes val Paste = R.drawable.ic_chrome_paste
    @DrawableRes val PasteStyle = R.drawable.ic_chrome_paste_style
    @DrawableRes val SelectAll = R.drawable.ic_chrome_select_all
    @DrawableRes val SavePreset = R.drawable.ic_chrome_save_preset
    @DrawableRes val Transition = R.drawable.ic_chrome_transition
    @DrawableRes val Pencil = R.drawable.ic_chrome_pencil
    @DrawableRes val ShapeTab = R.drawable.ic_chrome_shape_tab
    @DrawableRes val MediaTab = R.drawable.ic_chrome_media_tab
    @DrawableRes val AudioTab = R.drawable.ic_chrome_audio_tab
    @DrawableRes val ObjectTab = R.drawable.ic_chrome_object_tab
    @DrawableRes val TemplateTab = R.drawable.ic_chrome_template_tab
    @DrawableRes val TextTool = R.drawable.ic_chrome_text_tool
    @DrawableRes val VectorDrawing = R.drawable.ic_chrome_vector_drawing
    @DrawableRes val Freehand = R.drawable.ic_chrome_freehand
    @DrawableRes val Captions = R.drawable.ic_chrome_captions
    @DrawableRes val Close = R.drawable.ic_chrome_close
    @DrawableRes val CloseThick = R.drawable.ic_chrome_close_thick
    @DrawableRes val Plus = R.drawable.ic_chrome_plus
    @DrawableRes val ChevronDown = R.drawable.ic_chrome_chevron_down
    @DrawableRes val ChevronRight = R.drawable.ic_chrome_chevron_right
}

internal const val DimAlpha = 0.35f

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BarButton(
    @DrawableRes icon: Int,
    description: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 24.dp,
    iconSize: DpSize = DpSize(size, size),
    interactionId: String = "icon_button",
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val clickable = Modifier.interactiveTouch(
        interactionId = interactionId,
        enabled = enabled,
        onLongClick = onLongClick,
        onClick = onClick,
    )
    Box(modifier.alpha(if (enabled) 1f else DimAlpha).then(clickable), Alignment.Center) {
        Icon(painterResource(icon), description, Modifier.size(iconSize), tint = Am.OnDark)
    }
}

@Composable
internal fun LayerParentIcon() {
    Canvas(Modifier.size(28.dp)) {
        val w = size.width
        val stroke = 2.dp.toPx()
        val off = Am.OnDark.copy(alpha = 0.25f)
        drawRoundRect(off, Offset(w * 0.14f, w * 0.14f), Size(w * 0.44f, w * 0.44f), CornerRadius(w * 0.08f), style = Stroke(stroke))
        drawRoundRect(Am.OnDark, Offset(w * 0.42f, w * 0.42f), Size(w * 0.44f, w * 0.44f), CornerRadius(w * 0.08f))
    }
}
