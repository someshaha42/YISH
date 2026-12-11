package app.absentmotion.ui.interaction

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import app.absentmotion.audio.SoundFx
import app.absentmotion.audio.SoundFxManager
import androidx.compose.animation.core.animateFloatAsState

@Composable
fun rememberInteractionConfig(id: String): InteractionConfig {
    val context = LocalContext.current
    return remember(id, context) { InteractionRegistry.get(context, id) }
}

@Composable
fun rememberAnimationConfig(id: String): AnimationPresetConfig? {
    val context = LocalContext.current
    return remember(id, context) { MotionCatalogLoader.loadAnimation(context, id) }
}

@OptIn(ExperimentalFoundationApi::class)
fun Modifier.interactiveTouch(
    interactionId: String = "icon_button",
    enabled: Boolean = true,
    baseColor: Color = Color.Unspecified,
    role: Role? = null,
    playSound: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier = composed {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val config = rememberInteractionConfig(interactionId)
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) config.pressScale else config.releaseScale,
        animationSpec = tween(durationMillis = config.durationMs),
        label = "interactive_scale_$interactionId",
    )

    val animatedBg by animateColorAsState(
        targetValue = when {
            baseColor == Color.Unspecified -> Color.Transparent
            pressed && enabled -> config.highlightColor.copy(alpha = config.rippleAlpha.coerceAtLeast(0.14f))
            else -> baseColor
        },
        animationSpec = tween(durationMillis = config.durationMs),
        label = "interactive_color_$interactionId",
    )

    val clickAction: () -> Unit = {
        if (playSound) {
            SoundFx.of(config.soundEffect)?.let { SoundFxManager.play(context, it) }
                ?: SoundFxManager.playClick(context)
        }
        if (config.haptic) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        onClick()
    }

    val bgMod = if (baseColor != Color.Unspecified) Modifier.background(animatedBg) else Modifier
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .then(bgMod)
        .combinedClickable(
            interactionSource = source,
            indication = ripple(bounded = true, color = config.highlightColor),
            enabled = enabled,
            role = role,
            onLongClick = onLongClick,
            onClick = clickAction,
        )
}
