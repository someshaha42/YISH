package app.absentmotion.ui.interaction

import androidx.compose.ui.graphics.Color
import org.json.JSONObject

data class InteractionConfig(
    val id: String,
    val pressScale: Float = 0.94f,
    val releaseScale: Float = 1f,
    val durationMs: Int = 110,
    val rippleAlpha: Float = 0.16f,
    val colorHighlightHex: String = "#38BDF8",
    val soundEffect: String = "click",
    val haptic: Boolean = false,
    val routeTarget: String = "",
) {
    val highlightColor: Color
        get() = parseHexColor(colorHighlightHex)

    companion object {
        fun defaultFor(id: String): InteractionConfig = InteractionConfig(id = id)

        fun fromJson(raw: String, fallbackId: String = "default"): InteractionConfig {
            val obj = JSONObject(raw)
            return InteractionConfig(
                id = obj.optString("id", fallbackId).ifBlank { fallbackId },
                pressScale = obj.optDouble("pressScale", 0.94).toFloat().coerceIn(0.6f, 1.2f),
                releaseScale = obj.optDouble("releaseScale", 1.0).toFloat().coerceIn(0.8f, 1.2f),
                durationMs = obj.optInt("durationMs", 110).coerceIn(30, 1000),
                rippleAlpha = obj.optDouble("rippleAlpha", 0.16).toFloat().coerceIn(0f, 0.8f),
                colorHighlightHex = obj.optString("colorHighlightHex", "#38BDF8"),
                soundEffect = obj.optString("soundEffect", "click"),
                haptic = obj.optBoolean("haptic", false),
                routeTarget = obj.optString("routeTarget", ""),
            )
        }

        internal fun parseHexColor(hex: String): Color {
            val clean = hex.trim().removePrefix("#")
            val value = clean.toLongOrNull(16) ?: return Color(0xFF38BDF8)
            val argb = when (clean.length) {
                6 -> 0xFF000000L or value
                8 -> value
                else -> 0xFF38BDF8L
            }
            return Color(argb)
        }
    }
}

data class TransitionMotionConfig(
    val id: String,
    val category: String = "transition",
    val overlap: Boolean = true,
    val direction: String = "left",
    val defaultDurationMs: Int = 500,
    val minMs: Int = 100,
    val maxMs: Int = 2000,
    val easing: String = "cubicBezier(0.42, 0.0, 0.58, 1.0)",
    val supportsFx: Boolean = false,
    val soundEffect: String = "click",
) {
    companion object {
        fun fromJson(raw: String, fallbackId: String = ""): TransitionMotionConfig {
            val obj = JSONObject(raw)
            return TransitionMotionConfig(
                id = obj.optString("id", fallbackId).ifBlank { fallbackId },
                category = obj.optString("category", "transition"),
                overlap = obj.optBoolean("overlap", true),
                direction = obj.optString("direction", "left"),
                defaultDurationMs = obj.optInt("defaultDurationMs", 500),
                minMs = obj.optInt("minMs", 100),
                maxMs = obj.optInt("maxMs", 2000),
                easing = obj.optString("easing", "cubicBezier(0.42, 0.0, 0.58, 1.0)"),
                supportsFx = obj.optBoolean("supportsFx", false),
                soundEffect = obj.optString("soundEffect", "click"),
            )
        }
    }
}

data class AnimationPresetConfig(
    val id: String,
    val type: String = "preset",
    val category: String = "in_out",
    val assetPath: String = "",
    val frames: List<String> = emptyList(),
    val fps: Int = 24,
    val loop: Boolean = true,
    val defaultDurationMs: Int = 500,
    val minMs: Int = 100,
    val maxMs: Int = 2000,
    val easing: String = "cubicBezier(0.22, 1.0, 0.36, 1.0)",
    val properties: List<String> = emptyList(),
    val soundEffect: String = "click",
) {
    companion object {
        fun fromJson(raw: String, fallbackId: String = ""): AnimationPresetConfig {
            val obj = JSONObject(raw)
            val framesArr = obj.optJSONArray("frames")
            val frames = if (framesArr != null) {
                List(framesArr.length()) { framesArr.optString(it) }.filter { it.isNotBlank() }
            } else emptyList()
            val propsArr = obj.optJSONArray("properties")
            val props = if (propsArr != null) {
                List(propsArr.length()) { propsArr.optString(it) }.filter { it.isNotBlank() }
            } else emptyList()
            return AnimationPresetConfig(
                id = obj.optString("id", fallbackId).ifBlank { fallbackId },
                type = obj.optString("type", "preset"),
                category = obj.optString("category", "in_out"),
                assetPath = obj.optString("assetPath", ""),
                frames = frames,
                fps = obj.optInt("fps", 24),
                loop = obj.optBoolean("loop", true),
                defaultDurationMs = obj.optInt("defaultDurationMs", 500),
                minMs = obj.optInt("minMs", 100),
                maxMs = obj.optInt("maxMs", 2000),
                easing = obj.optString("easing", "cubicBezier(0.22, 1.0, 0.36, 1.0)"),
                properties = props,
                soundEffect = obj.optString("soundEffect", "click"),
            )
        }
    }
}
