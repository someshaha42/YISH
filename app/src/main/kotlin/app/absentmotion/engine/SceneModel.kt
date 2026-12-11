package app.absentmotion.engine

import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Region
import app.absentmotion.model.XmlNode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

internal data class EngineKeyframe(
    val t: Float,
    val v: FloatArray,
    val easing: EasingSpec,
)

internal class Anim(
    val value: FloatArray = FloatArray(0),
    val keys: List<EngineKeyframe> = emptyList(),
    var lead: EngineKeyframe? = null,
) {
    val empty: Boolean get() = value.isEmpty() && keys.isEmpty()

    fun get(i: Int, t: Float, fallback: Float): Float {
        fun at(v: FloatArray) = if (i in v.indices) v[i] else fallback
        if (keys.isEmpty()) return if (value.isEmpty()) fallback else at(value)
        if (!t.isFinite()) return at(keys.first().v)
        val ld = lead
        if (ld != null && t < keys.first().t) {
            if (t <= ld.t) return at(ld.v)
            val u = (t - ld.t) / (keys.first().t - ld.t)
            return at(ld.v) + (at(keys.first().v) - at(ld.v)) * u
        }
        if (t <= keys.first().t) return at(keys.first().v)
        if (t >= keys.last().t) return at(keys.last().v)
        var lo = 0
        var hi = keys.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (keys[mid].t <= t) lo = mid + 1 else hi = mid
        }
        val b = keys[lo]
        val a = keys[lo - 1]
        val u = EasingEngine.ease(b.easing, if (b.t > a.t) (t - a.t) / (b.t - a.t) else 0f)
        return at(a.v) + (at(b.v) - at(a.v)) * u
    }
}

internal data class EngineProperty(val name: String, val type: String, val anim: Anim, val text: String = "")

internal data class EngineEffect(
    val id: String,
    val hidden: Boolean = false,
    val locallyApplied: Boolean = false,
    val toChildren: Boolean = false,
    val props: List<EngineProperty> = emptyList(),
) {
    fun prop(name: String): EngineProperty? = props.firstOrNull { it.name == name }
    fun value(name: String, t: Float, fallback: Float, i: Int = 0): Float = prop(name)?.anim?.get(i, t, fallback) ?: fallback
    fun color(name: String, t: Float, fallback: Int): Int {
        val a = prop(name)?.anim ?: return fallback
        val fa = ((fallback ushr 24) and 0xFF) / 255f
        val fr = ((fallback ushr 16) and 0xFF) / 255f
        val fg = ((fallback ushr 8) and 0xFF) / 255f
        val fb = (fallback and 0xFF) / 255f
        return Color.argb(
            (a.get(0, t, fa).coerceIn(0f, 1f) * 255f).roundToInt(),
            (a.get(1, t, fr).coerceIn(0f, 1f) * 255f).roundToInt(),
            (a.get(2, t, fg).coerceIn(0f, 1f) * 255f).roundToInt(),
            (a.get(3, t, fb).coerceIn(0f, 1f) * 255f).roundToInt(),
        )
    }
}

internal data class EngineStroke(
    val present: Boolean = false,
    var direction: String = "",
    var enabled: Boolean = true,
    var cap: String = "round",
    var join: String = "bevel",
    var start: String = "none",
    var end: String = "none",
    val endSize: Float = 1f,
    val color: Anim = Anim(),
    val size: Anim = Anim(),
)

internal data class EngineEdge(
    val enabled: Boolean = true,
    val direction: String = "inside",
    val color: Anim = Anim(),
    val size: Anim = Anim(),
    val opacity: Anim = Anim(),
    val hardness: Anim = Anim(),
    val offset: Anim = Anim(),
)

internal data class EngineGradient(
    val present: Boolean = false,
    val type: String = "linear",
    val startColor: Int = 0xFF000000.toInt(),
    val endColor: Int = 0xFFFFFFFF.toInt(),
    val startX: Float = 0f,
    val startY: Float = 0f,
    val endX: Float = 1f,
    val endY: Float = 1f,
)

internal data class EnginePathKnot(
    val p: Anim,
    val inCtrl: Anim?,
    val outCtrl: Anim?,
) {
    val keyed: Boolean get() = p.keys.isNotEmpty() || inCtrl?.keys?.isNotEmpty() == true || outCtrl?.keys?.isNotEmpty() == true
}

internal data class EnginePathContour(
    val path: Path,
    val exclude: Boolean,
    val closed: Boolean,
    val knots: List<EnginePathKnot>,
)

internal data class EngineFreehandStroke(
    val tool: Int, // 0=pen, 1=brush, 2=fill, 3=eraser
    val width: Float,
    val color: Int,
    val geometry: Path,
    val filled: Boolean,
    val points: List<PointF>,
    val radius: List<Float>,
)

internal data class EngineCamera(
    val orthographic: Boolean = false,
    val focusBlur: Boolean = false,
    val fog: Boolean = false,
    val fov: Anim = Anim(),
    val focusStrength: Anim = Anim(),
    val focusDepth: Anim = Anim(),
    val focusDistance: Anim = Anim(),
    val fogColor: Anim = Anim(),
    val fogNear: Anim = Anim(),
    val fogFar: Anim = Anim(),
)

internal data class EngineRetiming(
    val method: String = "off",
    val length: Int = 0,
    val inMs: Int = 0,
    val outMs: Int = 0,
    val hostFps: Int = 30,
    val fps: Double = 30.0,
    val speed: Float = 1f,
)

internal data class EngineTextLine(
    val content: String,
    val baseline: Float,
    val wordSpacing: Float,
    val rtl: Boolean,
)

internal data class EngineTextData(
    val content: String,
    val fontName: String,
    val fontFamily: String,
    val fontPath: String?,
    val align: String,
    val size: Float,
    val wrapWidth: Float,
    val layoutHeight: Float,
    val letterSpacing: Float,
    val lineSpacing: Float,
    val weight: Int,
    val italic: Boolean,
    val lines: List<EngineTextLine>,
)

internal data class EngineLayer(
    val id: Long,
    val kind: String,
    val label: String,
    val shape: String,
    val fillType: String,
    val mediaUri: String,
    val video: Boolean,
    val mediaFillMode: String,
    val startTime: Int,
    val endTime: Int,
    var hidden: Boolean,
    val location: Anim,
    val pivot: Anim,
    val scale: Anim,
    val rotation: Anim,
    val skew: Anim,
    var opacity: Anim,
    val fillColor: Anim,
    val tilt: Anim,
    val props: List<EngineProperty>,
    val effects: List<EngineEffect>,
    val stroke: EngineStroke,
    val text: EngineTextData?,
    val outline: Path,
    val borders: List<EngineEdge>,
    val shadow: EngineEdge?,
    val gradient: EngineGradient,
    val blending: String,
    val clippingMask: Boolean,
    val parent: Long,
    val children: List<EngineLayer>,
    val innerWidth: Int,
    val innerHeight: Int,
    val innerBackground: Int,
    val retiming: EngineRetiming,
    val fixedPrecompose: Boolean,
    val contours: List<EnginePathContour>,
    val keyedPoints: Boolean,
    val strokes: List<EngineFreehandStroke>,
    val camera: EngineCamera,
    val steps: Anim,
) {
    fun prop(name: String): EngineProperty? = props.firstOrNull { it.name == name }
    fun value(name: String, i: Int, t: Float, fallback: Float): Float = prop(name)?.anim?.get(i, t, fallback) ?: fallback
    fun effect(id: String): EngineEffect? = effects.firstOrNull { !it.hidden && it.id == id }
    fun activeAt(timeMs: Double): Boolean = !hidden && timeMs >= startTime && timeMs <= endTime

    fun steppedMs(timeMs: Double): Double {
        if (steps.empty || endTime <= startTime) return timeMs
        val fps = steps.get(0, ((timeMs - startTime) / (endTime - startTime)).toFloat(), 0f)
        if (!(fps > 0f)) return timeMs
        return startTime + floor((timeMs - startTime) * fps / 1000.0 + 1e-4) * 1000.0 / fps
    }

    fun localTime(timeMs: Double): Float =
        if (endTime > startTime) ((steppedMs(timeMs) - startTime) / (endTime - startTime)).toFloat() else 0f
}

internal data class EngineScene(
    val width: Int = 0,
    val height: Int = 0,
    val fps: Int = 30,
    val totalTime: Int = 0,
    val bgColor: Int = 0,
    val layers: List<EngineLayer> = emptyList(),
    val mediaOrientation: Map<String, Int> = emptyMap(),
) {
    fun layer(id: Long): EngineLayer? = layers.firstOrNull { it.id == id }
}

internal object SceneParser {
    fun parse(xml: String): EngineScene {
        val root = XmlNode.parse(xml)
        require(root.name == "scene") { "root element is <${root.name}>, expected <scene>" }
        val width = root["width"]?.toIntOrNull() ?: 0
        val height = root["height"]?.toIntOrNull() ?: 0
        require(width > 0 && height > 0) { "scene has no size" }
        val fps = (root["fps"]?.toIntOrNull() ?: 30).coerceAtLeast(1)
        val totalTime = root["totalTime"]?.toIntOrNull() ?: 0
        val bgColor = parseHexArgb(root["bgcolor"]) ?: 0
        val orientation = HashMap<String, Int>()
        val layers = ArrayList<EngineLayer>()
        for (c in root.children) {
            if (c.name == "media") {
                val uri = c["uri"].orEmpty()
                if (uri.isNotEmpty()) orientation[uri] = c["orientation"]?.toIntOrNull() ?: 0
                continue
            }
            parseLayer(c, fps)?.let { layers += it }
        }
        return EngineScene(width, height, fps, totalTime, bgColor, layers, orientation)
    }

    private fun parseHexArgb(s: String?): Int? {
        if (s == null || !s.startsWith("#")) return null
        val hex = s.substring(1)
        val parsed = hex.toLongOrNull(16) ?: return null
        return (if (hex.length == 6) 0xFF000000L or parsed else parsed).toInt()
    }

    private fun parseValue(s: String?): FloatArray {
        if (s.isNullOrBlank()) return FloatArray(0)
        val trimmed = s.trim()
        if (trimmed == "true") return floatArrayOf(1f)
        if (trimmed == "false") return floatArrayOf(0f)
        if (trimmed.startsWith("#")) {
            val argb = parseHexArgb(trimmed) ?: return FloatArray(0)
            return floatArrayOf(
                ((argb ushr 24) and 0xFF) / 255f,
                ((argb ushr 16) and 0xFF) / 255f,
                ((argb ushr 8) and 0xFF) / 255f,
                (argb and 0xFF) / 255f,
            )
        }
        val out = ArrayList<Float>()
        for (part in trimmed.split(',', ' ')) {
            val v = part.trim().toFloatOrNull() ?: continue
            out += v
        }
        return out.toFloatArray()
    }

    private fun parseAnim(node: XmlNode?): Anim {
        if (node == null) return Anim()
        val value = parseValue(node["value"])
        val keys = node.children.mapNotNull { c ->
            if (c.name != "kf") return@mapNotNull null
            val t = c["t"]?.toFloatOrNull() ?: 0f
            if (!t.isFinite()) return@mapNotNull null
            EngineKeyframe(t, parseValue(c["v"]), EasingEngine.parseEasing(c["e"]))
        }.sortedBy { it.t }
        return Anim(value, keys)
    }

    private fun leadIn(location: Anim, frame: Float) {
        val k = location.keys
        if (k.size < 2 || !(k[0].t > 0f && k[0].t < frame) || !(k[1].t > k[0].t)) return
        val back = 0.75f * k[0].t / (k[1].t - k[0].t)
        val leadV = k[0].v.copyOf()
        for (i in 0 until min(k[0].v.size, k[1].v.size)) {
            leadV[i] -= back * (k[1].v[i] - k[0].v[i])
        }
        location.lead = EngineKeyframe(0f, leadV, k[0].easing)
    }

    private fun parseLayer(n: XmlNode, fps: Int): EngineLayer? {
        if (n.name !in LAYER_TAGS) return null
        val kind = n.name
        val id = n["id"]?.toLongOrNull() ?: 0L
        val label = n["label"].orEmpty()
        val shape = n["s"].orEmpty()
        val fillType = n["fillType"].orEmpty()
        var mediaUri = n["fillImage"] ?: n["fillVideo"] ?: ""
        if (kind == "model") mediaUri = n["src"].orEmpty()
        val video = fillType == "media" && n["fillImage"].isNullOrEmpty() && mediaUri.isNotEmpty()
        val mediaFillMode = n["mediaFillMode"].orEmpty()
        val startTime = n["startTime"]?.toIntOrNull() ?: 0
        val endTime = n["endTime"]?.toIntOrNull() ?: 0
        val hidden = n["hidden"] == "true"

        val tNode = n.child("transform")
        val location = parseAnim(tNode?.child("location"))
        if (endTime > startTime) leadIn(location, 1000f / fps / (endTime - startTime))
        val pivot = parseAnim(tNode?.child("pivot"))
        val scale = parseAnim(tNode?.child("scale"))
        val rotation = parseAnim(tNode?.child("rotation"))
        val tilt = parseAnim(tNode?.child("tilt"))
        val skew = parseAnim(tNode?.child("skew"))
        val opacity = parseAnim(tNode?.child("opacity"))
        val fillColor = parseAnim(n.child("fillColor"))

        val text = if (kind == "text") parseText(n) else null
        var innerWidth = 0
        var innerHeight = 0
        var innerBackground = 0
        var retiming = EngineRetiming()
        var fixedPrecompose = false
        var children = emptyList<EngineLayer>()
        if (kind == "embedScene") {
            val inner = n.child("scene")
            if (inner != null) {
                innerWidth = (inner["width"]?.toIntOrNull() ?: 0).coerceIn(1, 8192)
                innerHeight = (inner["height"]?.toIntOrNull() ?: 0).coerceIn(1, 8192)
                innerBackground = parseHexArgb(inner["bgcolor"]) ?: 0
                val innerFps = (inner["fps"]?.toIntOrNull() ?: 30).coerceAtLeast(1)
                val fallbackSpeed = n["speed"]?.toFloatOrNull() ?: 1f
                val speed = parseAnim(n.child("speedMap")).get(0, 0f, fallbackSpeed).let { if (it > 0f) it else 1f }
                retiming = EngineRetiming(
                    method = inner["retime"] ?: "off",
                    length = inner["totalTime"]?.toIntOrNull() ?: 0,
                    inMs = inner["retimeIn"]?.toIntOrNull() ?: 0,
                    outMs = inner["retimeOut"]?.toIntOrNull() ?: 0,
                    hostFps = fps,
                    fps = inner["fps"]?.toDoubleOrNull() ?: 30.0,
                    speed = speed,
                )
                fixedPrecompose = inner["precompose"] == "fixedResolution"
                children = inner.children.mapNotNull { parseLayer(it, innerFps) }
            }
        }

        val camera = if (kind == "camera") parseCamera(n) else EngineCamera()

        var keyedPoints = false
        val contours = ArrayList<EnginePathContour>()
        n.child("path")?.let { pathNode ->
            fun addContour(cn: XmlNode) {
                val exclude = cn["exclude"] == "true"
                val closed = cn["closed"] == "true"
                val knots = cn.children.mapNotNull { kn ->
                    if (kn.name != "knot") return@mapNotNull null
                    val pk = EnginePathKnot(
                        p = parseAnim(kn.child("p")),
                        inCtrl = kn.child("in")?.let(::parseAnim),
                        outCtrl = kn.child("out")?.let(::parseAnim),
                    )
                    if (pk.keyed) keyedPoints = true
                    pk
                }
                val path = when {
                    knots.isNotEmpty() -> SceneGeometry.knotsPath(knots, closed, 0f)
                    cn["d"] != null -> SceneGeometry.parseSvgPath(cn["d"]!!)
                    else -> return
                }
                contours += EnginePathContour(path, exclude, closed, knots)
            }
            addContour(pathNode)
            pathNode.children.filter { it.name == "contour" }.forEach(::addContour)
        }
        val outline = SceneGeometry.combineContours(contours, 0f, false)

        val strokes = if (kind == "drawing") parseStrokes(n) else emptyList()

        val strokeNode = n.child("path-stroke")
        val stroke = if (strokeNode != null) {
            EngineStroke(
                present = true,
                direction = strokeNode["direction"].orEmpty(),
                enabled = strokeNode["enabled"] != "false",
                cap = strokeNode["cap"]?.ifEmpty { null } ?: "round",
                join = strokeNode["join"]?.ifEmpty { null } ?: "bevel",
                start = strokeNode["start"]?.ifEmpty { null } ?: "none",
                end = strokeNode["end"]?.ifEmpty { null } ?: "none",
                endSize = strokeNode["end-size"]?.toFloatOrNull() ?: 1f,
                color = parseAnim(strokeNode.child("color")),
                size = parseAnim(strokeNode.child("size")),
            )
        } else EngineStroke()

        val effects = ArrayList<EngineEffect>()
        val props = ArrayList<EngineProperty>()
        val borders = ArrayList<EngineEdge>()
        var shadow: EngineEdge? = null
        var gradient = EngineGradient()

        for (c in n.children) {
            when (c.name) {
                "effect" -> {
                    val eProps = c.children.filter { it.name == "property" }.map { p ->
                        EngineProperty(p["name"].orEmpty(), p["type"].orEmpty(), parseAnim(p), p["value"].orEmpty())
                    }
                    effects += EngineEffect(
                        id = c["id"].orEmpty(),
                        hidden = c["hidden"] == "true",
                        locallyApplied = c["locallyApplied"] == "true",
                        toChildren = c["applyToChildren"] == "true",
                        props = eProps,
                    )
                }
                "property" -> props += EngineProperty(c["name"].orEmpty(), c["type"].orEmpty(), parseAnim(c), c["value"].orEmpty())
                "border", "shadow" -> {
                    val dir = c["direction"].orEmpty()
                    if (c.name == "shadow" && dir.isNotEmpty() && dir != "outside") continue
                    val edge = EngineEdge(
                        enabled = c["enabled"] != "false",
                        direction = if (c.name == "border") dir.ifEmpty { "inside" } else "outside",
                        color = parseAnim(c.child("color")),
                        size = parseAnim(c.child("size")),
                        opacity = parseAnim(c.child("opacity")),
                        hardness = parseAnim(c.child("hardness")),
                        offset = parseAnim(c.child("offset")),
                    )
                    if (c.name == "border") borders += edge else shadow = edge
                }
                "gradient" -> {
                    val startPt = parseValue(c["start"])
                    val endPt = parseValue(c["end"])
                    gradient = EngineGradient(
                        present = true,
                        type = c["type"]?.ifEmpty { null } ?: "linear",
                        startColor = parseHexArgb(c["startColor"]) ?: 0xFF000000.toInt(),
                        endColor = parseHexArgb(c["endColor"]) ?: 0xFFFFFFFF.toInt(),
                        startX = startPt.getOrElse(0) { 0f },
                        startY = startPt.getOrElse(1) { 0f },
                        endX = endPt.getOrElse(0) { 1f },
                        endY = endPt.getOrElse(1) { 1f },
                    )
                }
            }
        }

        val timeQuant = effects.firstOrNull { !it.hidden && it.id == "absent.timequant" }
        val steps = timeQuant?.prop("fps")?.anim ?: Anim()

        return EngineLayer(
            id = id, kind = kind, label = label, shape = shape, fillType = fillType,
            mediaUri = mediaUri, video = video, mediaFillMode = mediaFillMode,
            startTime = startTime, endTime = endTime, hidden = hidden,
            location = location, pivot = pivot, scale = scale, rotation = rotation,
            skew = skew, opacity = opacity, fillColor = fillColor, tilt = tilt,
            props = props, effects = effects, stroke = stroke, text = text,
            outline = outline, borders = borders, shadow = shadow, gradient = gradient,
            blending = n["blending"].orEmpty(), clippingMask = n["clippingMask"] == "true",
            parent = n["parent"]?.toLongOrNull() ?: 0L,
            children = children, innerWidth = innerWidth, innerHeight = innerHeight,
            innerBackground = innerBackground, retiming = retiming, fixedPrecompose = fixedPrecompose,
            contours = contours, keyedPoints = keyedPoints, strokes = strokes, camera = camera, steps = steps,
        )
    }

    private fun parseCamera(n: XmlNode): EngineCamera {
        var focusBlur = false
        var fog = false
        var focusStrength = Anim()
        var focusDepth = Anim()
        var focusDistance = Anim()
        var fogColor = Anim()
        var fogNear = Anim()
        var fogFar = Anim()
        for (k in n.children) {
            val on = k["enabled"] != "false"
            if (k.name == "focus-blur") {
                focusBlur = on
                focusStrength = parseAnim(k.child("strength"))
                focusDepth = parseAnim(k.child("depth-of-field"))
                focusDistance = parseAnim(k.child("distance"))
            } else if (k.name == "fog") {
                fog = on
                fogColor = parseAnim(k.child("color"))
                fogNear = parseAnim(k.child("near-z"))
                fogFar = parseAnim(k.child("far-z"))
            }
        }
        return EngineCamera(
            orthographic = n["type"] == "orthographic",
            focusBlur = focusBlur,
            fog = fog,
            fov = parseAnim(n.child("fov")),
            focusStrength = focusStrength,
            focusDepth = focusDepth,
            focusDistance = focusDistance,
            fogColor = fogColor,
            fogNear = fogNear,
            fogFar = fogFar,
        )
    }

    private fun parseText(n: XmlNode): EngineTextData {
        val content = n.child("content")?.text ?: n["text"] ?: ""
        val size = (n["size"]?.toFloatOrNull() ?: 18f) * 3f
        val wrapWidth = (n["wrapWidth"]?.toFloatOrNull() ?: 512f).coerceAtLeast(1f)
        val layoutNode = n.child("_layout")
        val layoutHeight = layoutNode?.get("height")?.toFloatOrNull() ?: (size * 1.3f)
        val lines = layoutNode?.children?.filter { it.name == "_line" }?.map { line ->
            EngineTextLine(
                content = line.text,
                baseline = line["baseline"]?.toFloatOrNull() ?: 0f,
                wordSpacing = line["wordSpacing"]?.toFloatOrNull() ?: 0f,
                rtl = line["rtl"] == "true",
            )
        } ?: emptyList()
        return EngineTextData(
            content = content,
            fontName = n["font"] ?: "Roboto",
            fontFamily = n["_fontFamily"] ?: n["font"] ?: "sans-serif",
            fontPath = n["_fontPath"],
            align = n["align"] ?: "left",
            size = size,
            wrapWidth = wrapWidth,
            layoutHeight = layoutHeight,
            letterSpacing = n["_letterSpacing"]?.toFloatOrNull() ?: 0f,
            lineSpacing = n["_lineSpacing"]?.toFloatOrNull() ?: 1f,
            weight = n["_fontWeight"]?.toIntOrNull() ?: 400,
            italic = n["_fontItalic"] == "true",
            lines = lines,
        )
    }

    private fun parseStrokes(n: XmlNode): List<EngineFreehandStroke> {
        val out = ArrayList<EngineFreehandStroke>()
        for (c in n.children) {
            if (c.name != "stroke") continue
            val color = parseHexArgb(c["color"]) ?: 0xFFFF0000.toInt()
            val width = c["width"]?.toFloatOrNull() ?: 5f
            val tool = when (c["type"]?.lowercase()) {
                "brush" -> 1
                "fill" -> 2
                "eraser" -> 3
                else -> 0
            }
            val pts = ArrayList<PointF>()
            val pressure = ArrayList<Float>()
            val raw = c["points"].orEmpty()
            for (seg in raw.split(';')) {
                if (seg.isBlank()) continue
                val nums = seg.split(',').mapNotNull { it.trim().toFloatOrNull() }
                if (nums.size >= 2) {
                    pts += PointF(nums[0], nums[1])
                    pressure += if (nums.size >= 3) nums[2] else 1f
                }
            }
            if (pts.isEmpty()) continue
            val radius = pts.indices.map { i -> max(0.01f, (if (tool == 1) pressure[i] else 1f) * width * 0.5f) }
            val path = Path()
            var filled = false
            when (tool) {
                2 -> {
                    path.moveTo(pts[0].x, pts[0].y)
                    for (i in 1 until pts.size) path.lineTo(pts[i].x, pts[i].y)
                    path.close()
                    filled = true
                }
                1 -> {
                    for (i in pts.indices) path.addCircle(pts[i].x, pts[i].y, radius[i], Path.Direction.CW)
                    for (i in 0 until pts.size - 1) {
                        val a = pts[i]
                        val b = pts[i + 1]
                        val r0 = radius[i]
                        val r1 = radius[i + 1]
                        val d = hypot(b.x - a.x, b.y - a.y)
                        if (d <= abs(r0 - r1) + 1e-4f) continue
                        val ux = (b.x - a.x) / d
                        val uy = (b.y - a.y) / d
                        val nx = -uy
                        val ny = ux
                        val k = (r0 - r1) / d
                        val h = sqrt(max(0f, 1f - k * k))
                        val m1x = k * ux + h * nx
                        val m1y = k * uy + h * ny
                        val m2x = k * ux - h * nx
                        val m2y = k * uy - h * ny
                        path.moveTo(a.x + r0 * m1x, a.y + r0 * m1y)
                        path.lineTo(b.x + r1 * m1x, b.y + r1 * m1y)
                        path.lineTo(b.x + r1 * m2x, b.y + r1 * m2y)
                        path.lineTo(a.x + r0 * m2x, a.y + r0 * m2y)
                        path.close()
                    }
                    filled = true
                }
                else -> {
                    if (pts.size == 1) {
                        path.addCircle(pts[0].x, pts[0].y, max(0.01f, width * 0.5f), Path.Direction.CW)
                        filled = true
                    } else {
                        path.moveTo(pts[0].x, pts[0].y)
                        for (i in 1 until pts.size) path.lineTo(pts[i].x, pts[i].y)
                    }
                }
            }
            out += EngineFreehandStroke(tool, width, color, path, filled, pts, radius)
        }
        return out
    }

    private val LAYER_TAGS = setOf("shape", "text", "embedScene", "nullobj", "drawing", "camera", "model")
}

internal object SceneGeometry {
    private const val KAPPA = 0.55228475f

    fun knotsPath(knots: List<EnginePathKnot>, closed: Boolean, t: Float): Path {
        val path = Path()
        val n = knots.size
        if (n == 0) return path
        fun at(k: EnginePathKnot) = PointF(k.p.get(0, t, 0f), k.p.get(1, t, 0f))
        val p0 = at(knots[0])
        path.moveTo(p0.x, p0.y)
        val count = if (closed) n else n - 1
        for (i in 0 until count) {
            val a = knots[i]
            val next = knots[(i + 1) % n]
            val pa = at(a)
            val pb = at(next)
            if (a.outCtrl == null && next.inCtrl == null) {
                path.lineTo(pb.x, pb.y)
            } else {
                val c1x = if (a.outCtrl != null) pa.x + a.outCtrl.get(0, t, 0f) else pa.x
                val c1y = if (a.outCtrl != null) pa.y + a.outCtrl.get(1, t, 0f) else pa.y
                val c2x = if (next.inCtrl != null) pb.x + next.inCtrl.get(0, t, 0f) else pb.x
                val c2y = if (next.inCtrl != null) pb.y + next.inCtrl.get(1, t, 0f) else pb.y
                path.cubicTo(c1x, c1y, c2x, c2y, pb.x, pb.y)
            }
        }
        if (closed) path.close()
        return path
    }

    fun combineContours(contours: List<EnginePathContour>, t: Float, rebuild: Boolean): Path {
        if (contours.isEmpty()) return Path()
        var result = Path()
        var first = true
        for (c in contours) {
            val part = if (rebuild && c.knots.isNotEmpty()) knotsPath(c.knots, c.closed, t) else c.path
            if (first) {
                result = Path(part)
                first = false
            } else {
                val combined = Path()
                if (combined.op(result, part, if (c.exclude) Path.Op.XOR else Path.Op.UNION)) {
                    result = combined
                }
            }
        }
        return result
    }

    fun outlineAt(layer: EngineLayer, t: Float): Path =
        if (layer.keyedPoints) combineContours(layer.contours, t, true) else layer.outline

    fun shapePath(layer: EngineLayer, t: Float): Path {
        if (layer.text != null) {
            val w = layer.text.wrapWidth
            val h = layer.text.layoutHeight
            return Path().apply { addRect(-w * 0.5f, -h * 0.5f, w * 0.5f, h * 0.5f, Path.Direction.CW) }
        }
        if (layer.kind == "embedScene") {
            return Path().apply {
                addRect(
                    -layer.innerWidth * 0.5f, -layer.innerHeight * 0.5f,
                    layer.innerWidth * 0.5f, layer.innerHeight * 0.5f, Path.Direction.CW,
                )
            }
        }
        if (layer.kind == "drawing") {
            val bounds = RectF()
            var has = false
            val tmp = RectF()
            for (s in layer.strokes) {
                s.geometry.computeBounds(tmp, true)
                val pad = s.width * 0.5f
                tmp.inset(-pad, -pad)
                if (!has) {
                    bounds.set(tmp); has = true
                } else {
                    bounds.union(tmp)
                }
            }
            if (!has) return Path()
            return Path().apply { addRect(bounds, Path.Direction.CW) }
        }
        if (layer.kind == "model") {
            val r = abs(layer.value("size", 0, t, 200f))
            return Path().apply { addRect(-r, -r, r, r, Path.Direction.CW) }
        }
        if (layer.shape.isEmpty()) return outlineAt(layer, t)

        fun num(name: String, fallback: Float) = layer.value(name, 0, t, fallback)
        fun pt(name: String, fx: Float, fy: Float): PointF {
            val p = layer.prop(name)?.anim
            return if (p != null) PointF(p.get(0, t, fx), p.get(1, t, fy)) else PointF(fx, fy)
        }
        fun count(name: String, fallback: Int) = num(name, fallback.toFloat()).roundToInt().coerceIn(2, 64)

        val s = layer.shape
        val size = pt("size", if (s == ".stamp") 150f else 100f, if (s == ".stamp") 150f else 100f)
        val w = abs(size.x)
        val h = abs(size.y)
        val box = RectF(-w, -h, w, h)
        val offset = num("offsetAngle", 0f)

        return when (s) {
            ".circle" -> Path().apply { addOval(box, Path.Direction.CW) }
            ".roundrect" -> {
                val r = num("cornerRadius", 25f)
                Path().apply { addRoundRect(box, r, r, Path.Direction.CW) }
            }
            ".plus" -> {
                val stem = (num("stemSize", 50f) * 0.5f).coerceIn(0f, min(w, h))
                polygon(
                    listOf(
                        PointF(-stem, -h), PointF(stem, -h), PointF(stem, -stem), PointF(w, -stem),
                        PointF(w, stem), PointF(stem, stem), PointF(stem, h), PointF(-stem, h),
                        PointF(-stem, stem), PointF(-w, stem), PointF(-w, -stem), PointF(-stem, -stem),
                    ),
                )
            }
            ".triangle" -> namedPoints(layer, t, listOf(PointF(-100f, 100f), PointF(0f, -100f), PointF(100f, 100f)))
            ".quad" -> namedPoints(layer, t, listOf(PointF(-100f, -100f), PointF(50f, -100f), PointF(100f, 100f), PointF(-100f, 100f)))
            ".penta" -> namedPoints(layer, t, listOf(PointF(-100f, -100f), PointF(0f, -100f), PointF(0f, 0f), PointF(100f, 100f), PointF(-100f, 100f)))
            ".line" -> polygon(listOf(pt("p1", -100f, 100f), pt("p2", 100f, -100f)), closed = false)
            ".poly" -> {
                val r = num("radius", 100f)
                corners(count("sideCount", 6), r, r, offset)
            }
            ".star" -> corners(2 * count("pointCount", 5), num("outerRadius", 100f), num("innerRadius", 50f), offset)
            ".multifoil" -> multifoil(count("pointCount", 5), num("outerRadius", 100f), num("innerRadius", 50f), offset)
            ".arc", ".pie" -> {
                val r = num("radius", 100f)
                val start = num("startAngle", if (s == ".pie") 45f else 0f)
                val end = num("endAngle", 90f)
                val sweep = clockwiseSweep(start, end)
                val b = Path()
                val sp = polar(r, start)
                if (s == ".pie") {
                    b.moveTo(0f, 0f)
                    b.lineTo(sp.x, sp.y)
                } else {
                    b.moveTo(sp.x, sp.y)
                }
                arcTo(b, 0f, 0f, r, r, start, -sweep)
                if (s == ".pie" || num("closed", 0f) != 0f) b.close()
                b
            }
            ".moon" -> moon(num("radius", 100f), num("offset", 250f))
            ".teardrop" -> teardrop(num("radius", 100f), num("tail", 200f), num("squeeze", 2.5f), num("tailWidth", 0f))
            ".callout.roundrect" -> callout(w, h, num("cornerRadius", 25f), pt("tail", -50f, 150f), num("tailWidth", 40f))
            ".stamp" -> stamp(w, h, num("cornerRadius", 5f), num("perforationSize", 40f), num("perforationSpacing", 20f))
            ".arrow", ".wideline" -> arrow(
                pt("start", 0f, 0f), pt("end", 250f, -250f),
                num("lineWidth", 40f) * 0.5f, num("headWidth", 120f) * 0.5f,
                if (s == ".arrow") num("headLength", 130f) else 0f,
            )
            else -> Path().apply { addRect(box, Path.Direction.CW) }
        }
    }

    private fun namedPoints(layer: EngineLayer, t: Float, defaults: List<PointF>): Path {
        val pts = defaults.mapIndexed { idx, d ->
            val p = layer.prop("p${idx + 1}")?.anim
            if (p != null) PointF(p.get(0, t, d.x), p.get(1, t, d.y)) else d
        }
        return polygon(pts)
    }

    private fun polygon(pts: List<PointF>, closed: Boolean = true): Path {
        val p = Path()
        if (pts.isEmpty()) return p
        p.moveTo(pts[0].x, pts[0].y)
        for (i in 1 until pts.size) p.lineTo(pts[i].x, pts[i].y)
        if (closed) p.close()
        return p
    }

    private fun polar(radius: Float, degrees: Float): PointF {
        val rad = degrees * PI / 180.0
        return PointF((radius * cos(rad)).toFloat(), (-radius * sin(rad)).toFloat())
    }

    private fun corners(n: Int, outer: Float, inner: Float, offset: Float): Path {
        val step = 360f / n
        val pts = (0 until n).map { k ->
            polar(if (k % 2 == 0) outer else inner, 90f + offset + k * step)
        }
        return polygon(pts)
    }

    private fun multifoil(points: Int, outer: Float, inner: Float, offset: Float): Path {
        val half = 180f / points
        val handle = inner * PI.toFloat() / points
        val b = Path()
        val p0 = polar(inner, 90f + offset - half)
        b.moveTo(p0.x, p0.y)
        for (k in 0 until points) {
            val a = 90f + offset + k * 2f * half
            val tip = polar(outer, a)
            val before = polar(inner, a - half)
            val after = polar(inner, a + half)
            val along = polar(handle, a + 90f)
            b.cubicTo(before.x, before.y, tip.x - along.x, tip.y - along.y, tip.x, tip.y)
            b.cubicTo(tip.x + along.x, tip.y + along.y, after.x, after.y, after.x, after.y)
        }
        b.close()
        return b
    }

    private fun clockwiseSweep(start: Float, end: Float): Float {
        val sweep = (start - end) % 360f
        return if (sweep > 0f) sweep else sweep + 360f
    }

    private fun arcTo(b: Path, cx: Float, cy: Float, rx: Float, ry: Float, startDeg: Float, sweepDeg: Float) {
        val rect = RectF(cx - abs(rx), cy - abs(ry), cx + abs(rx), cy + abs(ry))
        b.arcTo(rect, -startDeg, -sweepDeg, false)
    }

    private fun moon(radius: Float, offset: Float): Path {
        val cut = (1f - offset / 500f).coerceIn(-1f, 1f) * radius
        val b = Path()
        b.moveTo(0f, -radius)
        arcTo(b, 0f, 0f, radius, radius, 90f, 180f)
        arcTo(b, 0f, 0f, abs(cut).coerceAtLeast(0.01f), radius, 270f, -180f)
        b.close()
        return b
    }

    private fun teardrop(radius: Float, tail: Float, squeeze: Float, tipHalf: Float): Path {
        val s = max(squeeze, 0.01f)
        val cx = radius / s
        val cy = -tail / s
        val b = Path()
        b.moveTo(radius, 0f)
        b.cubicTo(radius, -KAPPA * radius, cx, cy, tipHalf, -tail)
        b.lineTo(-tipHalf, -tail)
        b.cubicTo(-cx, cy, -radius, -KAPPA * radius, -radius, 0f)
        arcTo(b, 0f, 0f, radius, radius, 180f, 180f)
        b.close()
        return b
    }

    private inline fun roundedBox(w: Float, h: Float, radius: Float, edge: (Path, Int, PointF, PointF, Float) -> Unit): Path {
        val r = radius.coerceIn(0f, min(w, h))
        val starts = arrayOf(PointF(-w + r, -h), PointF(w, -h + r), PointF(w - r, h), PointF(-w, h - r))
        val dirs = arrayOf(PointF(1f, 0f), PointF(0f, 1f), PointF(-1f, 0f), PointF(0f, -1f))
        val b = Path()
        b.moveTo(starts[0].x, starts[0].y)
        for (i in 0 until 4) {
            val along = dirs[i]
            val inward = PointF(-along.y, along.x)
            val length = 2f * ((if (i % 2 == 1) h else w) - r)
            edge(b, i, starts[i], along, length)
            val endX = starts[i].x + along.x * length
            val endY = starts[i].y + along.y * length
            b.lineTo(endX, endY)
            arcTo(b, endX + inward.x * r, endY + inward.y * r, r, r, 90f - 90f * i, -90f)
        }
        b.close()
        return b
    }

    private fun callout(w: Float, h: Float, radius: Float, tip: PointF, tailWidth: Float): Path {
        val ax = abs(tip.x)
        val ay = abs(tip.y)
        val side = if (ax > w || ay > h) {
            if (ay * w >= ax * h) (if (tip.y > 0f) 2 else 0) else (if (tip.x > 0f) 1 else 3)
        } else -1
        return roundedBox(w, h, radius) { b, i, from, along, length ->
            if (i != side) return@roundedBox
            val base = tailWidth.coerceIn(0f, length)
            val midX = from.x + along.x * (length * 0.5f)
            val midY = from.y + along.y * (length * 0.5f)
            val dot = (tip.x - midX) * along.x + (tip.y - midY) * along.y
            val start = if (dot < 0f) 0f else length - base
            b.lineTo(from.x + along.x * start, from.y + along.y * start)
            b.lineTo(tip.x, tip.y)
            b.lineTo(from.x + along.x * (start + base), from.y + along.y * (start + base))
        }
    }

    private fun stamp(w: Float, h: Float, radius: Float, size: Float, spacing: Float): Path {
        return roundedBox(w, h, radius) { b, _, from, along, length ->
            val fit = if (size > 0f && size + spacing > 0f) (length - spacing) / (size + spacing) else 0f
            val count = if (fit >= 1f) min(fit, 512f).toInt() else 0
            val gap = (length - count * size) / (count + 1)
            val inward = PointF(-along.y, along.x)
            val hx = along.x * (KAPPA * size * 0.5f)
            val hy = along.y * (KAPPA * size * 0.5f)
            for (k in 0 until count) {
                val dist = gap + k * (size + gap)
                val inX = from.x + along.x * dist
                val inY = from.y + along.y * dist
                val outX = inX + along.x * size
                val outY = inY + along.y * size
                val botX = inX + (along.x + inward.x) * (size * 0.5f)
                val botY = inY + (along.y + inward.y) * (size * 0.5f)
                b.lineTo(inX, inY)
                b.cubicTo(inX, inY, botX - hx, botY - hy, botX, botY)
                b.cubicTo(botX + hx, botY + hy, outX, outY, outX, outY)
            }
        }
    }

    private fun arrow(start: PointF, end: PointF, half: Float, headHalf: Float, headLength: Float): Path {
        val dx = end.x - start.x
        val dy = end.y - start.y
        val len = hypot(dx, dy)
        if (len < 1e-5f) return Path()
        val ux = dx / len
        val uy = dy / len
        val nx = -uy
        val ny = ux
        if (headLength <= 0f) {
            return polygon(
                listOf(
                    PointF(start.x + nx * half, start.y + ny * half),
                    PointF(end.x + nx * half, end.y + ny * half),
                    PointF(end.x - nx * half, end.y - ny * half),
                    PointF(start.x - nx * half, start.y - ny * half),
                ),
            )
        }
        val neckLen = min(headLength, len)
        val neckX = end.x - ux * neckLen
        val neckY = end.y - uy * neckLen
        return polygon(
            listOf(
                PointF(start.x + nx * half, start.y + ny * half),
                PointF(neckX + nx * half, neckY + ny * half),
                PointF(neckX + nx * headHalf, neckY + ny * headHalf),
                end,
                PointF(neckX - nx * headHalf, neckY - ny * headHalf),
                PointF(neckX - nx * half, neckY - ny * half),
                PointF(start.x - nx * half, start.y - ny * half),
            ),
        )
    }

    fun strokePath(layer: EngineLayer, path: Path, t: Float): Path {
        val width = if (layer.stroke.present && layer.stroke.enabled) layer.stroke.size.get(0, t, 0f) else 0f
        if (!(width > 0f)) return Path()
        val out = Path()
        val paint = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = width
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        paint.getFillPath(path, out)
        return out
    }

    fun parseSvgPath(d: String): Path {
        val path = Path()
        if (d.isBlank()) return path
        val tokens = ArrayList<String>()
        var i = 0
        while (i < d.length) {
            val ch = d[i]
            when {
                ch.isLetter() -> {
                    tokens += ch.toString()
                    i++
                }
                ch == ',' || ch.isWhitespace() -> i++
                else -> {
                    val start = i
                    if (ch == '-' || ch == '+') i++
                    var dot = false
                    while (i < d.length) {
                        val c = d[i]
                        if (c.isDigit()) i++
                        else if (c == '.' && !dot) { dot = true; i++ }
                        else if ((c == 'e' || c == 'E') && i + 1 < d.length) {
                            i++
                            if (d[i] == '+' || d[i] == '-') i++
                        } else break
                    }
                    if (i > start) tokens += d.substring(start, i) else i++
                }
            }
        }
        var idx = 0
        var cmd = 'M'
        var cx = 0f
        var cy = 0f
        var sx = 0f
        var sy = 0f
        var lcX = 0f
        var lcY = 0f
        var prevCmd = ' '
        fun hasNum() = idx < tokens.size && tokens[idx].toFloatOrNull() != null
        fun nextF() = if (idx < tokens.size) tokens[idx++].toFloatOrNull() ?: 0f else 0f

        while (idx < tokens.size) {
            val tok = tokens[idx]
            if (tok.length == 1 && tok[0].isLetter()) {
                cmd = tok[0]
                idx++
            }
            when (cmd) {
                'M', 'm' -> {
                    val rel = cmd == 'm'
                    var first = true
                    while (hasNum()) {
                        val x = nextF() + if (rel) cx else 0f
                        val y = nextF() + if (rel) cy else 0f
                        if (first) {
                            path.moveTo(x, y); sx = x; sy = y; first = false
                        } else {
                            path.lineTo(x, y)
                        }
                        cx = x; cy = y
                    }
                    cmd = if (rel) 'l' else 'L'
                }
                'L', 'l' -> {
                    val rel = cmd == 'l'
                    while (hasNum()) {
                        cx = nextF() + if (rel) cx else 0f
                        cy = nextF() + if (rel) cy else 0f
                        path.lineTo(cx, cy)
                    }
                }
                'H', 'h' -> {
                    val rel = cmd == 'h'
                    while (hasNum()) {
                        cx = nextF() + if (rel) cx else 0f
                        path.lineTo(cx, cy)
                    }
                }
                'V', 'v' -> {
                    val rel = cmd == 'v'
                    while (hasNum()) {
                        cy = nextF() + if (rel) cy else 0f
                        path.lineTo(cx, cy)
                    }
                }
                'C', 'c' -> {
                    val rel = cmd == 'c'
                    while (hasNum()) {
                        val x1 = nextF() + if (rel) cx else 0f
                        val y1 = nextF() + if (rel) cy else 0f
                        val x2 = nextF() + if (rel) cx else 0f
                        val y2 = nextF() + if (rel) cy else 0f
                        val x = nextF() + if (rel) cx else 0f
                        val y = nextF() + if (rel) cy else 0f
                        path.cubicTo(x1, y1, x2, y2, x, y)
                        lcX = x2; lcY = y2; cx = x; cy = y
                    }
                }
                'S', 's' -> {
                    val rel = cmd == 's'
                    while (hasNum()) {
                        val x1 = if (prevCmd in "CcSs") 2f * cx - lcX else cx
                        val y1 = if (prevCmd in "CcSs") 2f * cy - lcY else cy
                        val x2 = nextF() + if (rel) cx else 0f
                        val y2 = nextF() + if (rel) cy else 0f
                        val x = nextF() + if (rel) cx else 0f
                        val y = nextF() + if (rel) cy else 0f
                        path.cubicTo(x1, y1, x2, y2, x, y)
                        lcX = x2; lcY = y2; cx = x; cy = y
                        prevCmd = cmd
                    }
                }
                'Q', 'q' -> {
                    val rel = cmd == 'q'
                    while (hasNum()) {
                        val x1 = nextF() + if (rel) cx else 0f
                        val y1 = nextF() + if (rel) cy else 0f
                        val x = nextF() + if (rel) cx else 0f
                        val y = nextF() + if (rel) cy else 0f
                        path.quadTo(x1, y1, x, y)
                        lcX = x1; lcY = y1; cx = x; cy = y
                    }
                }
                'T', 't' -> {
                    val rel = cmd == 't'
                    while (hasNum()) {
                        val x1 = if (prevCmd in "QqTt") 2f * cx - lcX else cx
                        val y1 = if (prevCmd in "QqTt") 2f * cy - lcY else cy
                        val x = nextF() + if (rel) cx else 0f
                        val y = nextF() + if (rel) cy else 0f
                        path.quadTo(x1, y1, x, y)
                        lcX = x1; lcY = y1; cx = x; cy = y
                        prevCmd = cmd
                    }
                }
                'A', 'a' -> {
                    val rel = cmd == 'a'
                    while (hasNum()) {
                        val rx = nextF()
                        val ry = nextF()
                        val rot = nextF()
                        val large = nextF() != 0f
                        val sweep = nextF() != 0f
                        val x = nextF() + if (rel) cx else 0f
                        val y = nextF() + if (rel) cy else 0f
                        svgArcTo(path, cx, cy, x, y, rx, ry, rot, large, sweep)
                        cx = x; cy = y
                    }
                }
                'Z', 'z' -> {
                    path.close()
                    cx = sx; cy = sy
                }
                else -> idx++
            }
            prevCmd = cmd
        }
        return path
    }

    private fun svgArcTo(
        p: Path, x0: Float, y0: Float, x: Float, y: Float,
        rxIn: Float, ryIn: Float, thetaDeg: Float, largeArc: Boolean, sweepFlag: Boolean,
    ) {
        if (x0 == x && y0 == y) return
        var rx = abs(rxIn)
        var ry = abs(ryIn)
        if (rx == 0f || ry == 0f) { p.lineTo(x, y); return }
        val theta = Math.toRadians(thetaDeg.toDouble())
        val cosT = cos(theta)
        val sinT = sin(theta)
        val dx2 = (x0 - x) * 0.5
        val dy2 = (y0 - y) * 0.5
        val x1p = cosT * dx2 + sinT * dy2
        val y1p = -sinT * dx2 + cosT * dy2
        val rxSq = rx * rx.toDouble()
        val rySq = ry * ry.toDouble()
        val x1pSq = x1p * x1p
        val y1pSq = y1p * y1p
        val lam = x1pSq / rxSq + y1pSq / rySq
        if (lam > 1.0) {
            val s = sqrt(lam).toFloat()
            rx *= s
            ry *= s
        }
        val sign = if (largeArc == sweepFlag) -1.0 else 1.0
        val rx2 = (rx * rx).toDouble()
        val ry2 = (ry * ry).toDouble()
        val num = max(0.0, rx2 * ry2 - rx2 * y1pSq - ry2 * x1pSq)
        val den = rx2 * y1pSq + ry2 * x1pSq
        val factor = if (den > 1e-12) sign * sqrt(num / den) else 0.0
        val cxp = factor * (rx * y1p / ry)
        val cyp = factor * (-ry * x1p / rx)
        val cx = cosT * cxp - sinT * cyp + (x0 + x) * 0.5
        val cy = sinT * cxp + cosT * cyp + (y0 + y) * 0.5
        val ux = (x1p - cxp) / rx
        val uy = (y1p - cyp) / ry
        val vx = (-x1p - cxp) / rx
        val vy = (-y1p - cyp) / ry
        val startAngle = Math.toDegrees(atan2(uy, ux))
        var dTheta = Math.toDegrees(atan2(ux * vy - uy * vx, ux * vx + uy * vy))
        if (!sweepFlag && dTheta > 0) dTheta -= 360.0
        if (sweepFlag && dTheta < 0) dTheta += 360.0
        val segs = ceil(abs(dTheta) / 90.0).toInt().coerceAtLeast(1)
        val segAngle = Math.toRadians(dTheta / segs)
        var a1 = Math.toRadians(startAngle)
        for (k in 0 until segs) {
            val a2 = a1 + segAngle
            val alpha = sin(segAngle) * (sqrt(4.0 + 3.0 * tan(segAngle * 0.5).let { it * it }) - 1.0) / 3.0
            val q1x = cos(a1)
            val q1y = sin(a1)
            val q2x = cos(a2)
            val q2y = sin(a2)
            val p1x = q1x - alpha * q1y
            val p1y = q1y + alpha * q1x
            val p2x = q2x + alpha * q2y
            val p2y = q2y - alpha * q2x
            fun mapX(px: Double, py: Double) = (cosT * rx * px - sinT * ry * py + cx).toFloat()
            fun mapY(px: Double, py: Double) = (sinT * rx * px + cosT * ry * py + cy).toFloat()
            p.cubicTo(mapX(p1x, p1y), mapY(p1x, p1y), mapX(p2x, p2y), mapY(p2x, p2y), mapX(q2x, q2y), mapY(q2x, q2y))
            a1 = a2
        }
    }

    fun outlineToSvg(path: Path): String {
        val sb = StringBuilder()
        val pm = PathMeasure(path, false)
        do {
            val len = pm.length
            if (len <= 0f) continue
            val steps = (len / 4f).roundToInt().coerceIn(2, 256)
            val pos = FloatArray(2)
            for (s in 0..steps) {
                pm.getPosTan(len * s / steps, pos, null)
                sb.append(if (s == 0) 'M' else 'L')
                sb.append("%.2f %.2f ".format(java.util.Locale.US, pos[0], pos[1]))
            }
            if (pm.isClosed) sb.append("Z ")
        } while (pm.nextContour())
        return sb.toString().trim()
    }
}

internal object SceneTransforms {
    private const val TAU = 2.0 * PI

    fun activeCamera(layers: List<EngineLayer>, timeMs: Double): EngineLayer? =
        layers.lastOrNull { it.kind == "camera" && it.activeAt(timeMs) }

    fun retimedTime(r: EngineRetiming, startTime: Int, endTime: Int, at: Double): Double {
        val local = at - startTime
        if (r.method == "off") return local * r.speed
        val fps = if (r.fps > 0.0) r.fps else 30.0
        fun toLastFrameMiddle(length: Double, f: Double): Double {
            val rf = if (f > 0.0) f else 30.0
            val lastFrame = floor(length * rf / 1000.0 + 1e-9)
            return floor((2.0 * lastFrame + 1.0) * 500.0 / rf)
        }
        val sceneEnd = toLastFrameMiddle(r.length.toDouble(), fps)
        if (r.method == "blank") return if (local < sceneEnd) kotlin.math.round(local) else -1.0
        val layerEnd = toLastFrameMiddle((endTime - startTime).toDouble(), r.hostFps.toDouble())
        val inMs = r.inMs.toDouble().coerceIn(0.0, sceneEnd)
        val outMs = if (r.outMs > 0) r.outMs.toDouble().coerceIn(inMs, sceneEnd) else sceneEnd
        val outroStart = layerEnd - (sceneEnd - outMs)
        val t = when {
            local >= outroStart -> outMs + (local - outroStart)
            local < inMs -> local
            else -> {
                val into = local - inMs
                val room = outroStart - inMs
                val middle = outMs - inMs
                when (r.method) {
                    "stretch" -> if (room > 0.0) inMs + into * middle / room else inMs
                    "loop" -> inMs + if (middle > 0.0) into % middle else 0.0
                    "loop-stretch" -> if (middle > 0.0 && room > 0.0) {
                        val each = room / max(1.0, kotlin.math.round(room / middle))
                        inMs + (into % each) * middle / each
                    } else inMs
                    else -> inMs + min(into, middle)
                }
            }
        }
        return kotlin.math.round(t)
    }

    fun nestedTime(group: EngineLayer, timeMs: Double): Double =
        retimedTime(group.retiming, group.startTime, group.endTime, group.steppedMs(timeMs))

    fun layerMatrix(l: EngineLayer, t: Float, timeMs: Double? = null): Matrix {
        var lx = l.location.get(0, t, 0f)
        var ly = l.location.get(1, t, 0f)
        var sx = l.scale.get(0, t, 1f)
        var sy = l.scale.get(1, t, 1f)
        var rot = l.rotation.get(0, t, 0f)
        val px = l.pivot.get(0, t, 0f)
        val py = l.pivot.get(1, t, 0f)
        val skx = tan(l.skew.get(0, t, 0f))
        val sky = tan(l.skew.get(1, t, 0f))

        if (timeMs != null && l.effects.isNotEmpty()) {
            val sec = max(0.0, (l.steppedMs(timeMs) - l.startTime) / 1000.0)
            for (e in l.effects) {
                if (e.hidden) continue
                when (e.id) {
                    "absent.oscillate" -> {
                        val angle = e.value("angle", t, 45f) * TAU / 360.0
                        val freq = e.value("freq", t, 2f).toDouble()
                        val mag = e.value("mag", t, 25f).toDouble()
                        val d = mag * sin(TAU * freq * sec)
                        lx += (cos(angle) * d).toFloat()
                        ly += (sin(angle) * d).toFloat()
                    }
                    "absent.swing" -> {
                        val freq = e.value("freq", t, 2f).toDouble()
                        val a1 = e.value("a1", t, -30f)
                        val a2 = e.value("a2", t, 30f)
                        val phase = e.value("phase", t, 0f).toDouble()
                        val u = 0.5 + 0.5 * sin(TAU * (freq * sec + phase))
                        rot += (a1 + (a2 - a1) * u).toFloat()
                    }
                    "absent.spin" -> {
                        val speed = e.value("speed", t, 1f).toDouble()
                        rot += (speed * 360.0 * sec).toFloat()
                    }
                    "absent.pulse" -> {
                        val freq = e.value("freq", t, 2f).toDouble()
                        val shrink = e.value("shrink", t, 0.8f)
                        val grow = e.value("grow", t, 1.2f)
                        val u = 0.5 + 0.5 * sin(TAU * freq * sec)
                        val k = (shrink + (grow - shrink) * u).toFloat()
                        sx *= k
                        sy *= k
                    }
                    "absent.autoshake", "absent.randomdisp" -> {
                        val freq = e.value("freq", t, 4f).toDouble()
                        val mag = e.value("mag", t, 25f).toDouble()
                        val seed = e.value("seed", t, 1f).toDouble()
                        lx += (mag * EasingEngine.simplexNoise2(sec * freq, seed * 7.919)).toFloat()
                        ly += (mag * EasingEngine.simplexNoise2(sec * freq, seed * 7.919 + 101.37)).toFloat()
                        if (e.id == "absent.autoshake") {
                            val angle = e.value("angle", t, 0f).toDouble()
                            rot += (angle * EasingEngine.simplexNoise2(sec * freq, seed * 7.919 + 203.11)).toFloat()
                        }
                    }
                }
            }
        }

        val m = Matrix()
        m.setTranslate(lx, ly)
        if (rot != 0f) m.preRotate(rot)
        if (skx != 0f || sky != 0f) m.preSkew(skx, sky)
        if (sx != 1f || sy != 1f) m.preScale(sx, sy)
        if (px != 0f || py != 0f) m.preTranslate(-px, -py)
        return m
    }

    fun siblingMatrix(siblings: List<EngineLayer>, layer: EngineLayer, timeMs: Double): Matrix {
        val chain = ArrayList<EngineLayer>()
        val visited = HashSet<Long>()
        var cur: EngineLayer? = layer
        while (cur != null && visited.add(cur.id)) {
            chain += cur
            val p = cur.parent
            cur = if (p == 0L) null else siblings.firstOrNull { it.id == p }
        }
        val out = Matrix()
        for (i in chain.indices.reversed()) {
            val l = chain[i]
            out.preConcat(layerMatrix(l, l.localTime(timeMs), timeMs))
        }
        return out
    }

    fun worldMatrix(scene: EngineScene, layer: EngineLayer, timeMs: Double, cameraView: Boolean): Matrix {
        val m = siblingMatrix(scene.layers, layer, timeMs)
        if (!cameraView || layer.kind == "camera") return m
        val cam = activeCamera(scene.layers, timeMs) ?: return m
        val camMat = siblingMatrix(scene.layers, cam, timeMs)
        val invCam = Matrix()
        if (!camMat.invert(invCam)) return m
        val ct = cam.localTime(timeMs)
        val fov = cam.camera.fov.get(0, ct, 60f)
        val z = -cam.location.get(2, ct, 0f)
        val reach = if (z > 0f) {
            tan(fov * 0.5f * PI.toFloat() / 180f) * 2f * z / max(scene.width, scene.height)
        } else 1f
        val zoom = if (reach > 1e-4f) 1f / reach else 1f
        val view = Matrix()
        view.setTranslate(scene.width * 0.5f, scene.height * 0.5f)
        view.preScale(zoom, zoom)
        view.preConcat(invCam)
        view.postConcat(m)
        return view
    }

    fun motionOpacity(l: EngineLayer, timeMs: Double): Float {
        val t = l.localTime(timeMs)
        var alpha = 1f
        val blink = l.effect("absent.blink")
        if (blink != null) {
            val freq = blink.value("freq", t, 4f).toDouble()
            val sec = max(0.0, (l.steppedMs(timeMs) - l.startTime) / 1000.0)
            val phase = (sec * freq) % 1.0
            val strength = blink.value("strength", t, 1f).coerceIn(0f, 1f)
            if (phase >= 0.5) alpha *= (1f - strength)
        }
        return alpha
    }

    fun layerQuad(scene: EngineScene, layerId: Long, timeMs: Double, cameraView: Boolean): FloatArray? {
        val layer = scene.layer(layerId) ?: return null
        if (!layer.activeAt(timeMs)) return null
        val t = layer.localTime(timeMs)
        val bounds = RectF()
        SceneGeometry.shapePath(layer, t).computeBounds(bounds, true)
        val pts = floatArrayOf(bounds.left, bounds.top, bounds.right, bounds.top, bounds.right, bounds.bottom, bounds.left, bounds.bottom)
        worldMatrix(scene, layer, timeMs, cameraView).mapPoints(pts)
        return pts
    }

    fun layerBounds(scene: EngineScene, layerId: Long, timeMs: Double, cameraView: Boolean): FloatArray? {
        val layer = scene.layer(layerId) ?: return null
        val t = layer.localTime(timeMs)
        val path = Path(SceneGeometry.shapePath(layer, t))
        path.transform(worldMatrix(scene, layer, timeMs, cameraView))
        val b = RectF()
        path.computeBounds(b, true)
        if (b.isEmpty) return null
        return floatArrayOf(b.left, b.top, b.right, b.bottom)
    }

    fun hitLayer(scene: EngineScene, layer: EngineLayer, timeMs: Double, x: Float, y: Float, cameraView: Boolean): Boolean {
        if (!layer.activeAt(timeMs) || layer.kind == "camera" || layer.kind == "nullobj") return false
        val m = worldMatrix(scene, layer, timeMs, cameraView)
        val inv = Matrix()
        if (!m.invert(inv)) return false
        val pt = floatArrayOf(x, y)
        inv.mapPoints(pt)
        val px = pt[0]
        val py = pt[1]
        val t = layer.localTime(timeMs)
        val path = SceneGeometry.shapePath(layer, t)
        val bounds = RectF()
        path.computeBounds(bounds, true)
        if (bounds.isEmpty) return false
        val pad = max(8f, if (layer.stroke.present && layer.stroke.enabled) layer.stroke.size.get(0, t, 0f) * 0.5f else 0f)
        if (px < bounds.left - pad || px > bounds.right + pad || py < bounds.top - pad || py > bounds.bottom + pad) return false
        if (layer.kind == "text" || layer.kind == "embedScene" || layer.kind == "drawing" || layer.kind == "model") return true
        val region = Region()
        val clip = Region(bounds.left.toInt() - 1, bounds.top.toInt() - 1, bounds.right.toInt() + 1, bounds.bottom.toInt() + 1)
        region.setPath(path, clip)
        if (region.contains(px.roundToInt(), py.roundToInt())) return true
        if (layer.fillType == "none") {
            val strokePath = SceneGeometry.strokePath(layer, path, t)
            val sr = Region()
            sr.setPath(strokePath, Region((bounds.left - pad).toInt() - 2, (bounds.top - pad).toInt() - 2, (bounds.right + pad).toInt() + 2, (bounds.bottom + pad).toInt() + 2))
            if (sr.contains(px.roundToInt(), py.roundToInt())) return true
        }
        return false
    }

    fun topLayerAt(scene: EngineScene, timeMs: Double, x: Float, y: Float, cameraView: Boolean): Long {
        for (i in scene.layers.indices.reversed()) {
            val l = scene.layers[i]
            if (hitLayer(scene, l, timeMs, x, y, cameraView)) return l.id
        }
        return 0L
    }
}
