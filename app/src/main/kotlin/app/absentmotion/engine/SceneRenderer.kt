package app.absentmotion.engine

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.HardwareRenderer
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import app.absentmotion.media.Mesh
import app.absentmotion.model.XmlNode
import java.io.File
import java.nio.ByteBuffer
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
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

internal data class VideoFrameEntry(
    val pts: Long,
    val bitmap: Bitmap,
)

internal data class MoshConfig(
    val pts: LongArray,
    val mosh: FloatArray,
    val flow: FloatArray,
    val frames: HashMap<Int, Bitmap> = HashMap(),
)

internal class CompiledEffect(
    val id: String,
    val sksl: String?,
    val defaults: Map<String, Anim>,
    val hasBlurred: Boolean,
    val hasBrightPass: Boolean,
    val hasBackdrop: Boolean,
    val hasBelow: Boolean,
)

internal class MediaStore {
    val pictures = HashMap<String, Bitmap>()
    val videoFrames = HashMap<String, MutableList<VideoFrameEntry>>()
    val models = HashMap<String, Mesh>()
    val moshSessions = HashMap<String, MoshConfig>()

    fun key(uri: String, layerId: Long): String = if (layerId == 0L) uri else "$uri@$layerId"

    fun setPicture(uri: String, layerId: Long, bitmap: Bitmap?) {
        val k = key(uri, layerId)
        if (bitmap == null) {
            pictures.remove(k)
        } else {
            pictures[k] = bitmap
        }
    }

    fun getPicture(uri: String, layerId: Long): Bitmap? =
        pictures[key(uri, layerId)] ?: pictures[uri]

    fun setVideoFrame(uri: String, layerId: Long, pts: Long, bitmap: Bitmap) {
        val k = key(uri, layerId)
        val list = videoFrames.getOrPut(k) { ArrayList() }
        list.removeAll { it.pts == pts }
        list += VideoFrameEntry(pts, bitmap)
        if (list.size > 8) list.removeAt(0)
    }

    fun clear() {
        pictures.clear()
        videoFrames.clear()
        moshSessions.clear()
    }
}

internal class SceneRenderer(
    private val media: MediaStore,
    private val effectRegistry: MutableMap<String, CompiledEffect>,
) {
    private var hardwareRenderer: HardwareRenderer? = null
    private var reader: ImageReader? = null
    private var readerW = 0
    private var readerH = 0
    private val typefaceCache = HashMap<String, Typeface>()

    fun close() {
        runCatching { hardwareRenderer?.stop() }
        runCatching { hardwareRenderer?.setSurface(null) }
        runCatching { reader?.close() }
        reader = null
        runCatching { hardwareRenderer?.destroy() }
        hardwareRenderer = null
        typefaceCache.clear()
    }

    fun loadEffect(xml: String): String {
        val root = runCatching { XmlNode.parse(xml) }.getOrNull()
            ?: return "shader error: bad definition"
        if (root.name != "effect") return "shader error: bad definition"
        val id = root["id"].orEmpty()
        if (id.isEmpty()) return "shader error: missing id"
        val defaults = HashMap<String, Anim>()
        for (c in root.children) {
            if (c.name == "param") {
                val pname = c["name"].orEmpty()
                if (pname.isNotEmpty()) {
                    defaults[pname] = parseSimpleAnim(c["value"])
                }
            }
        }
        val sksl = root["sksl"]?.takeIf { it.isNotBlank() }
        val hasBlurred = sksl?.contains("uniform shader blurred") == true || sksl?.contains("blurred.eval") == true
        val hasBrightPass = hasBlurred && (sksl?.contains("uniform float threshold") == true)
        val hasBackdrop = sksl?.contains("uniform shader backdrop") == true || sksl?.contains("backdrop.eval") == true
        val hasBelow = sksl?.contains("uniform shader below") == true || sksl?.contains("below.eval") == true
        effectRegistry[id] = CompiledEffect(id, sksl, defaults, hasBlurred, hasBrightPass, hasBackdrop, hasBelow)
        return "ok"
    }

    private fun parseSimpleAnim(raw: String?): Anim {
        if (raw.isNullOrBlank()) return Anim()
        val trimmed = raw.trim()
        if (trimmed == "true") return Anim(floatArrayOf(1f))
        if (trimmed == "false") return Anim(floatArrayOf(0f))
        if (trimmed.startsWith("#")) {
            val hex = trimmed.substring(1).toLongOrNull(16) ?: return Anim()
            val argb = (if (trimmed.length == 7) 0xFF000000L or hex else hex).toInt()
            return Anim(
                floatArrayOf(
                    ((argb ushr 24) and 0xFF) / 255f,
                    ((argb ushr 16) and 0xFF) / 255f,
                    ((argb ushr 8) and 0xFF) / 255f,
                    (argb and 0xFF) / 255f,
                ),
            )
        }
        val floats = trimmed.split(',', ' ').mapNotNull { it.trim().toFloatOrNull() }.toFloatArray()
        return Anim(floats)
    }

    fun renderPreview(
        canvas: Canvas,
        width: Int,
        height: Int,
        scene: EngineScene,
        timeMs: Double,
        scale: Float,
        dx: Float,
        dy: Float,
        background: Int,
        selectedId: Long,
        handles: Int,
        view: PreviewView,
        cameraView: Boolean,
        accurateBlur: Boolean,
    ) {
        val shown = applySolo(scene, view)
        canvas.drawColor(background, PorterDuff.Mode.SRC)
        val px = if (view.refPx > 0f) view.refPx else width / 1080f

        if (((shown.bgColor ushr 24) and 0xFF) != 0xFF) {
            drawCheckerboard(canvas, shown, scale, dx, dy, px)
        }

        val divisor = max(view.divisor, 1)
        val bufW = (width / scale / divisor).roundToInt()
        val bufH = (height / scale / divisor).roundToInt()
        if (view.pixels && bufW > 0 && bufH > 0 && (bufW < width || bufH < height)) {
            val bmp = Bitmap.createBitmap(bufW, bufH, Bitmap.Config.ARGB_8888)
            val small = Canvas(bmp)
            val kx = bufW.toFloat() / width
            val ky = bufH.toFloat() / height
            small.translate((dx * kx).roundToInt().toFloat(), (dy * ky).roundToInt().toFloat())
            small.scale(scale * kx, scale * ky)
            drawScene(small, shown, timeMs, cameraView, accurateBlur)
            val p = Paint().apply { isFilterBitmap = false }
            canvas.drawBitmap(bmp, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), p)
            bmp.recycle()
        } else {
            canvas.save()
            canvas.translate(dx, dy)
            canvas.scale(scale, scale)
            drawScene(canvas, shown, timeMs, cameraView, accurateBlur)
            canvas.restore()
        }

        if (view.gridSpacing > 0f) {
            drawGrid(canvas, width, height, scene, scale, dx, dy, view.gridSpacing)
        }
        drawCameraFrames(canvas, scene, timeMs, cameraView, scale, dx, dy, px)

        val selected = if (selectedId != 0L) scene.layer(selectedId) else null
        if (selected != null && handles == -2) {
            if (selected.activeAt(timeMs)) {
                drawMotionPath(canvas, selected, timeMs, scene.fps, scale, dx, dy, px)
            }
        } else if (selected != null && handles >= 100) {
            if (selected.activeAt(timeMs)) {
                val toTarget = Matrix().apply {
                    setTranslate(dx, dy)
                    preScale(scale, scale)
                    preConcat(SceneTransforms.worldMatrix(scene, selected, timeMs, cameraView))
                }
                drawPointEdit(canvas, selected, toTarget, px, handles, selected.localTime(timeMs))
            }
        } else if (selected != null) {
            val xy = SceneTransforms.layerQuad(scene, selectedId, timeMs, cameraView)
            if (xy != null) {
                val q = Array(4) { i -> PointF(xy[2 * i] * scale + dx, xy[2 * i + 1] * scale + dy) }
                drawSelection(canvas, q, handles, px)
            }
        }
        drawSnapGuides(canvas, width, height, view.guides, scale, dx, dy, px)
    }

    fun renderFrame(
        canvas: Canvas,
        width: Int,
        height: Int,
        scene: EngineScene,
        timeMs: Double,
        background: Int,
        cameraView: Boolean,
        accurateBlur: Boolean,
    ) {
        canvas.drawColor(background, PorterDuff.Mode.SRC)
        if (scene.width <= 0 || scene.height <= 0 || width <= 0 || height <= 0) return
        val sx = width.toFloat() / scene.width
        val sy = height.toFloat() / scene.height
        canvas.save()
        canvas.scale(sx, sy)
        drawScene(canvas, scene, timeMs, cameraView, accurateBlur)
        canvas.restore()
    }

    fun renderStillBitmap(
        scene: EngineScene,
        timeMs: Double,
        width: Int,
        height: Int,
        background: Int,
        cameraView: Boolean,
        accurateBlur: Boolean,
    ): Bitmap {
        val hw = renderOffscreenHardware(width, height) { c ->
            renderFrame(c, width, height, scene, timeMs, background, cameraView, accurateBlur)
        }
        if (hw != null) return hw
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        renderFrame(canvas, width, height, scene, timeMs, background, cameraView, accurateBlur)
        return bmp
    }

    fun renderShapeIconBitmap(layer: EngineLayer, size: Int, color: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val path = SceneGeometry.shapePath(layer, 0f)
        val bounds = RectF()
        path.computeBounds(bounds, true)
        val pad = if (layer.stroke.present && layer.stroke.enabled) max(4f, layer.stroke.size.get(0, 0f, 8f) * 0.5f) else 2f
        bounds.inset(-pad, -pad)
        val maxDim = max(bounds.width(), bounds.height()).coerceAtLeast(1f)
        val fit = (size * 0.78f) / maxDim
        canvas.save()
        canvas.translate(size * 0.5f - bounds.centerX() * fit, size * 0.5f - bounds.centerY() * fit)
        canvas.scale(fit, fit)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            if (layer.fillType == "none") {
                style = Paint.Style.STROKE
                strokeWidth = max(2f, layer.stroke.size.get(0, 0f, 8f))
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            } else {
                style = Paint.Style.FILL
            }
        }
        canvas.drawPath(path, paint)
        canvas.restore()
        return bmp
    }

    private fun renderOffscreenHardware(width: Int, height: Int, draw: (Canvas) -> Unit): Bitmap? {
        if (width <= 0 || height <= 0) return null
        return runCatching {
            val hr = hardwareRenderer ?: HardwareRenderer().also { hardwareRenderer = it }
            if (reader == null || readerW != width || readerH != height) {
                runCatching { hr.stop() }
                runCatching { hr.setSurface(null) }
                reader?.close()
                reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
                readerW = width
                readerH = height
            }
            val r = reader!!
            hr.setSurface(r.surface)
            val node = RenderNode("am-still").apply {
                setPosition(0, 0, width, height)
                val c = beginRecording(width, height)
                try {
                    draw(c)
                } finally {
                    endRecording()
                }
            }
            hr.setContentRoot(node)
            hr.createRenderRequest().setWaitForPresent(true).syncAndDraw()
            val img = r.acquireLatestImage() ?: return null
            try {
                val plane = img.planes[0]
                val buf = plane.buffer
                val rowStride = plane.rowStride
                val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                if (rowStride == width * 4) {
                    buf.rewind()
                    bmp.copyPixelsFromBuffer(buf)
                } else {
                    val row = ByteArray(width * 4)
                    val out = ByteBuffer.allocate(width * height * 4)
                    for (y in 0 until height) {
                        buf.position(y * rowStride)
                        buf.get(row, 0, width * 4)
                        out.put(row)
                    }
                    out.rewind()
                    bmp.copyPixelsFromBuffer(out)
                }
                bmp
            } finally {
                img.close()
            }
        }.getOrNull()
    }

    private fun applySolo(scene: EngineScene, view: PreviewView): EngineScene {
        if (view.solo == 0 || view.soloIds.isEmpty()) return scene
        val pickedSet = view.soloIds.toHashSet()
        val updated = scene.layers.map { l ->
            if (l.kind == "camera") l
            else {
                val picked = l.id in pickedSet
                when {
                    view.solo == 1 && !picked -> l.copy(hidden = true)
                    view.solo == 2 && picked -> l.copy(opacity = Anim(floatArrayOf(0.5f)))
                    else -> l
                }
            }
        }
        return scene.copy(layers = updated)
    }

    private fun drawScene(
        canvas: Canvas,
        scene: EngineScene,
        timeMs: Double,
        cameraView: Boolean,
        accurateBlur: Boolean,
    ) {
        canvas.save()
        canvas.clipRect(0f, 0f, scene.width.toFloat(), scene.height.toFloat())
        if (scene.bgColor != 0) {
            canvas.drawColor(scene.bgColor)
        }

        val activeCam = if (cameraView) SceneTransforms.activeCamera(scene.layers, timeMs) else null
        var fogColor = 0
        var fogNear = 0f
        var fogFar = 0f
        var fogActive = false
        if (activeCam != null) {
            val ct = activeCam.localTime(timeMs)
            val camMat = SceneTransforms.siblingMatrix(scene.layers, activeCam, timeMs)
            val invCam = Matrix()
            if (camMat.invert(invCam)) {
                val fov = activeCam.camera.fov.get(0, ct, 60f)
                val z = -activeCam.location.get(2, ct, 0f)
                val reach = if (z > 0f) {
                    tan(fov * 0.5f * PI.toFloat() / 180f) * 2f * z / max(scene.width, scene.height)
                } else 1f
                val zoom = if (reach > 1e-4f) 1f / reach else 1f
                canvas.translate(scene.width * 0.5f, scene.height * 0.5f)
                canvas.scale(zoom, zoom)
                canvas.concat(invCam)
            }
            if (activeCam.camera.fog) {
                fogActive = true
                val fc = activeCam.camera.fogColor
                fogColor = Color.argb(
                    (fc.get(0, ct, 1f) * 255f).roundToInt().coerceIn(0, 255),
                    (fc.get(1, ct, 1f) * 255f).roundToInt().coerceIn(0, 255),
                    (fc.get(2, ct, 1f) * 255f).roundToInt().coerceIn(0, 255),
                    (fc.get(3, ct, 1f) * 255f).roundToInt().coerceIn(0, 255),
                )
                fogNear = activeCam.camera.fogNear.get(0, ct, 500f)
                fogFar = activeCam.camera.fogFar.get(0, ct, 2000f)
            }
        }

        var i = 0
        val layers = scene.layers
        while (i < layers.size) {
            val layer = layers[i]
            if (!layer.activeAt(timeMs) || layer.kind == "camera" || layer.kind == "nullobj") {
                i++
                continue
            }
            if (layer.clippingMask) {
                val group = ArrayList<EngineLayer>()
                group += layer
                var j = i + 1
                while (j < layers.size && layers[j].clippingMask) {
                    if (layers[j].activeAt(timeMs)) group += layers[j]
                    j++
                }
                drawMaskGroup(canvas, scene, group, timeMs, cameraView, accurateBlur)
                i = j
            } else {
                drawLayerWithEffects(canvas, scene, layer, timeMs, cameraView, accurateBlur)
                i++
            }
        }

        if (fogActive && activeCam != null && fogFar > fogNear) {
            val ct = activeCam.localTime(timeMs)
            val dist = abs(activeCam.location.get(2, ct, 0f))
            val fogAlpha = ((dist - fogNear) / (fogFar - fogNear)).coerceIn(0f, 1f)
            if (fogAlpha > 0.01f) {
                val a = (((fogColor ushr 24) and 0xFF) * fogAlpha * 0.35f).roundToInt().coerceIn(0, 255)
                canvas.drawColor((fogColor and 0x00FFFFFF) or (a shl 24))
            }
        }
        canvas.restore()
    }

    private fun drawMaskGroup(
        canvas: Canvas,
        scene: EngineScene,
        group: List<EngineLayer>,
        timeMs: Double,
        cameraView: Boolean,
        accurateBlur: Boolean,
    ) {
        if (group.isEmpty()) return
        val save = canvas.saveLayer(0f, 0f, scene.width.toFloat(), scene.height.toFloat(), null)
        drawLayerWithEffects(canvas, scene, group[0], timeMs, cameraView, accurateBlur)
        val maskPaint = Paint().apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        }
        val contentSave = canvas.saveLayer(0f, 0f, scene.width.toFloat(), scene.height.toFloat(), maskPaint)
        for (idx in 1 until group.size) {
            drawLayerWithEffects(canvas, scene, group[idx], timeMs, cameraView, accurateBlur)
        }
        canvas.restoreToCount(contentSave)
        canvas.restoreToCount(save)
    }

    private fun drawLayerWithEffects(
        canvas: Canvas,
        scene: EngineScene,
        layer: EngineLayer,
        timeMs: Double,
        cameraView: Boolean,
        accurateBlur: Boolean,
    ) {
        val t = layer.localTime(timeMs)
        var alpha = layer.opacity.get(0, t, 1f).coerceIn(0f, 1f) * SceneTransforms.motionOpacity(layer, timeMs)
        val pulseOp = layer.effect("absent.pulseopacity")
        if (pulseOp != null) {
            val sec = max(0.0, (layer.steppedMs(timeMs) - layer.startTime) / 1000.0)
            val freq = pulseOp.value("freq", t, 2f).toDouble()
            val lo = pulseOp.value("min", t, 0.2f)
            val hi = pulseOp.value("max", t, 1f)
            val u = 0.5f + 0.5f * sin(2.0 * PI * freq * sec).toFloat()
            alpha *= (lo + (hi - lo) * u).coerceIn(0f, 1f)
        }
        if (alpha <= 0.001f) return

        val echo = layer.effect("absent.echo")
        val repeatCopies = computeRepeatCopies(layer, t, timeMs)
        val activeFilters = layer.effects.filter { !it.hidden && !isMotionOnlyEffect(it.id) && !isRepeatEffect(it.id) }

        if (activeFilters.isEmpty() || !canvas.isHardwareAccelerated) {
            // Direct canvas path (also supports built-in color/blur fallbacks in software mode)
            val blend = toBlendMode(layer.blending)
            val needSaveLayer = blend != null || activeFilters.isNotEmpty()
            val layerPaint = Paint().apply {
                if (blend != null) this.blendMode = blend
                applySoftwareColorEffects(activeFilters, t, this)
                val blurFx = activeFilters.firstOrNull { it.id == "absent.blur" }
                if (blurFx != null) {
                    val sigma = max(blurFx.value("strength", t, 10f), 0f) / 3f
                    if (sigma > 0.2f) maskFilter = BlurMaskFilter(sigma, BlurMaskFilter.Blur.NORMAL)
                }
            }
            val sc = if (needSaveLayer) {
                canvas.saveLayer(null, layerPaint)
            } else -1

            if (echo != null) {
                drawEcho(canvas, scene, layer, echo, timeMs, alpha, cameraView)
            }
            if (repeatCopies != null) {
                for (copy in repeatCopies) {
                    drawSingleLayer(canvas, scene, layer, copy.shiftMs + timeMs, alpha * copy.alpha, copy.matrix, cameraView)
                }
            } else {
                drawSingleLayer(canvas, scene, layer, timeMs, alpha, null, cameraView)
            }
            if (sc >= 0) canvas.restoreToCount(sc)
            return
        }

        // Hardware-accelerated path with RenderNode + RenderEffect / RuntimeShader
        val renderEffect = buildRenderEffectChain(scene, layer, activeFilters, timeMs, t)
        val node = RenderNode("layer-${layer.id}").apply {
            setPosition(0, 0, scene.width, scene.height)
            setClipToBounds(false)
            if (renderEffect != null) setRenderEffect(renderEffect)
            val rec = beginRecording(scene.width, scene.height)
            try {
                if (echo != null) {
                    drawEcho(rec, scene, layer, echo, timeMs, alpha, cameraView)
                }
                if (repeatCopies != null) {
                    for (copy in repeatCopies) {
                        drawSingleLayer(rec, scene, layer, copy.shiftMs + timeMs, alpha * copy.alpha, copy.matrix, cameraView)
                    }
                } else {
                    drawSingleLayer(rec, scene, layer, timeMs, alpha, null, cameraView)
                }
            } finally {
                endRecording()
            }
        }
        val blend = toBlendMode(layer.blending)
        if (blend != null) {
            val bp = Paint().apply { this.blendMode = blend }
            val sc = canvas.saveLayer(null, bp)
            canvas.drawRenderNode(node)
            canvas.restoreToCount(sc)
        } else {
            canvas.drawRenderNode(node)
        }
    }

    private fun buildRenderEffectChain(
        scene: EngineScene,
        layer: EngineLayer,
        filters: List<EngineEffect>,
        timeMs: Double,
        t: Float,
    ): RenderEffect? {
        var current: RenderEffect? = null
        val sec = max(0.0, (layer.steppedMs(timeMs) - layer.startTime) / 1000.0).toFloat()
        val dur = ((layer.endTime - layer.startTime).coerceAtLeast(1) / 1000f)

        for (fx in filters) {
            val next: RenderEffect? = when (fx.id) {
                "absent.blur" -> {
                    val sigma = max(fx.value("strength", t, 10f), 0f) / 3f
                    if (sigma > 0.1f) {
                        if (current != null) RenderEffect.createBlurEffect(sigma, sigma, current, Shader.TileMode.DECAL)
                        else RenderEffect.createBlurEffect(sigma, sigma, Shader.TileMode.DECAL)
                    } else null
                }
                "absent.glow" -> {
                    val sigma = max(fx.value("strength", t, 20f), 0f) / 3f
                    if (sigma > 0.1f) {
                        val blurred = if (current != null) {
                            RenderEffect.createBlurEffect(sigma, sigma, current, Shader.TileMode.DECAL)
                        } else {
                            RenderEffect.createBlurEffect(sigma, sigma, Shader.TileMode.DECAL)
                        }
                        if (current != null) {
                            RenderEffect.createBlendModeEffect(current, blurred, BlendMode.PLUS)
                        } else {
                            blurred
                        }
                    } else null
                }
                else -> {
                    val compiled = effectRegistry[fx.id]
                    val sksl = compiled?.sksl
                    if (sksl != null && !compiled.hasBackdrop && !compiled.hasBelow) {
                        runCatching {
                            val shader = RuntimeShader(sksl)
                            bindUniforms(shader, sksl, fx, compiled, scene, sec, dur, t)
                            if (compiled.hasBlurred) {
                                // Provide a decal copy or fallback so blurred sampler is bound
                                val blurRadius = max(fx.value("blur", t, 8f), 1f)
                                val dummy = RuntimeShader(
                                    "uniform shader image; half4 main(float2 c) { return image.eval(c); }",
                                )
                                shader.setInputShader("blurred", dummy)
                                if (current != null) {
                                    val blurEffect = RenderEffect.createBlurEffect(blurRadius, blurRadius, current, Shader.TileMode.DECAL)
                                    val effect = RenderEffect.createRuntimeShaderEffect(shader, "image")
                                    RenderEffect.createChainEffect(effect, blurEffect)
                                } else {
                                    RenderEffect.createRuntimeShaderEffect(shader, "image")
                                }
                            } else {
                                val effect = RenderEffect.createRuntimeShaderEffect(shader, "image")
                                if (current != null) RenderEffect.createChainEffect(effect, current) else effect
                            }
                        }.getOrNull()
                    } else null
                }
            }
            if (next != null) current = next
        }
        return current
    }

    private fun bindUniforms(
        shader: RuntimeShader,
        sksl: String,
        fx: EngineEffect,
        compiled: CompiledEffect,
        scene: EngineScene,
        sec: Float,
        dur: Float,
        t: Float,
    ) {
        val uniformRegex = Regex("""(?:layout\([^)]*\)\s*)?uniform\s+(float|float2|float3|float4|half|half2|half3|half4|int)\s+(\w+)\s*;""")
        for (m in uniformRegex.findAll(sksl)) {
            val type = m.groupValues[1]
            val name = m.groupValues[2]
            val isColor = m.value.contains("layout(color)")
            val def = compiled.defaults[name]
            fun valAt(idx: Int, fallback: Float): Float {
                val p = fx.prop(name)
                if (p != null) return p.anim.get(idx, t, fallback)
                return def?.get(idx, t, fallback) ?: fallback
            }
            when {
                name == "size" && fx.prop(name) == null -> {
                    shader.setFloatUniform("size", scene.width.toFloat(), scene.height.toFloat())
                }
                name == "time" && fx.prop(name) == null -> {
                    shader.setFloatUniform("time", sec)
                }
                name == "duration" && fx.prop(name) == null -> {
                    shader.setFloatUniform("duration", dur)
                }
                name == "screen" && fx.prop(name) == null -> {
                    shader.setFloatUniform("screen", 0f, 0f, scene.width.toFloat(), scene.height.toFloat())
                }
                isColor -> {
                    shader.setFloatUniform(
                        name,
                        valAt(1, 0f),
                        valAt(2, 0f),
                        valAt(3, 0f),
                        valAt(0, 1f),
                    )
                }
                type == "float" || type == "half" -> shader.setFloatUniform(name, valAt(0, 0f))
                type == "float2" || type == "half2" -> shader.setFloatUniform(name, valAt(0, 0f), valAt(1, 0f))
                type == "float3" || type == "half3" -> shader.setFloatUniform(name, valAt(0, 0f), valAt(1, 0f), valAt(2, 0f))
                type == "float4" || type == "half4" -> shader.setFloatUniform(name, valAt(0, 0f), valAt(1, 0f), valAt(2, 0f), valAt(3, 0f))
                type == "int" -> shader.setIntUniform(name, valAt(0, 0f).roundToInt())
            }
        }
    }

    private fun applySoftwareColorEffects(filters: List<EngineEffect>, t: Float, paint: Paint) {
        val cm = ColorMatrix()
        var modified = false
        for (fx in filters) {
            when (fx.id) {
                "absent.brightnesscontrast" -> {
                    val b = fx.value("brightness", t, 0f) * 255f
                    val c = 1f + fx.value("contrast", t, 0f)
                    val shift = 128f * (1f - c) + b
                    val m = ColorMatrix(
                        floatArrayOf(
                            c, 0f, 0f, 0f, shift,
                            0f, c, 0f, 0f, shift,
                            0f, 0f, c, 0f, shift,
                            0f, 0f, 0f, 1f, 0f,
                        ),
                    )
                    cm.postConcat(m)
                    modified = true
                }
                "absent.huesaturation" -> {
                    val sat = (1f + fx.value("saturation", t, 0f)).coerceAtLeast(0f)
                    val m = ColorMatrix().apply { setSaturation(sat) }
                    cm.postConcat(m)
                    modified = true
                }
                "absent.invert" -> {
                    val m = ColorMatrix(
                        floatArrayOf(
                            -1f, 0f, 0f, 0f, 255f,
                            0f, -1f, 0f, 0f, 255f,
                            0f, 0f, -1f, 0f, 255f,
                            0f, 0f, 0f, 1f, 0f,
                        ),
                    )
                    cm.postConcat(m)
                    modified = true
                }
                "absent.sepia" -> {
                    val m = ColorMatrix(
                        floatArrayOf(
                            0.393f, 0.769f, 0.189f, 0f, 0f,
                            0.349f, 0.686f, 0.168f, 0f, 0f,
                            0.272f, 0.534f, 0.131f, 0f, 0f,
                            0f, 0f, 0f, 1f, 0f,
                        ),
                    )
                    cm.postConcat(m)
                    modified = true
                }
            }
        }
        if (modified) paint.colorFilter = ColorMatrixColorFilter(cm)
    }

    private data class RepeatCopy(val matrix: Matrix, val alpha: Float, val shiftMs: Double = 0.0)

    private fun computeRepeatCopies(layer: EngineLayer, t: Float, timeMs: Double): List<RepeatCopy>? {
        val e = layer.effects.firstOrNull { !it.hidden && isRepeatEffect(it.id) } ?: return null
        val out = ArrayList<RepeatCopy>()
        when (e.id) {
            "absent.repeat" -> {
                val n = e.value("count", t, 5f).roundToInt().coerceIn(0, 200)
                val ox = e.value("offset", t, 0f, 0)
                val oy = e.value("offset", t, 0f, 1)
                val angle = e.value("angle", t, 0f)
                val sc = e.value("scale", t, 1f).coerceAtLeast(0f)
                val alphaEnd = e.value("alpha", t, 1f).coerceIn(0f, 1f)
                val stepMs = e.value("time", t, 0f).coerceAtLeast(0f) * 1000.0
                val each = Matrix().apply {
                    setTranslate(ox, oy)
                    preRotate(angle)
                    preScale(sc, sc)
                }
                val cur = Matrix()
                val tmp = ArrayList<RepeatCopy>(n)
                for (i in 0 until n) {
                    val a = if (n > 1) 1f + (alphaEnd - 1f) * i / (n - 1) else 1f
                    tmp += RepeatCopy(Matrix(cur), a, -stepMs * i)
                    cur.preConcat(each)
                }
                out.addAll(tmp.reversed())
            }
            "absent.linearrepeat" -> {
                val n = e.value("count", t, 5f).roundToInt().coerceIn(0, 150)
                val sx = e.value("position", t, 500f, 0)
                val sy = e.value("position", t, 0f, 1)
                for (i in (n - 1) downTo 0) {
                    val u = if (n > 1) i.toFloat() / (n - 1) else 0.5f
                    val m = Matrix().apply { setTranslate((u - 0.5f) * sx, (u - 0.5f) * sy) }
                    out += RepeatCopy(m, 1f)
                }
            }
            "absent.radialrepeat" -> {
                val n = e.value("count", t, 8f).roundToInt().coerceIn(0, 150)
                val radius = e.value("radius", t, 300f)
                val orientation = e.value("orientation", t, 0f)
                val angle = e.value("angle", t, 0f)
                val sweep = e.value("sweep", t, 360f)
                val sc = e.value("scale", t, 1f).coerceAtLeast(0f)
                val round = abs(sweep) >= 359.99f
                for (i in (n - 1) downTo 0) {
                    val a = angle + if (n > 1) sweep * i / (if (round) n else n - 1) else 0f
                    val rad = a * 2.0 * PI / 360.0
                    val m = Matrix().apply {
                        setTranslate((sin(rad) * radius).toFloat(), (-cos(rad) * radius).toFloat())
                        preRotate(a + orientation)
                        preScale(sc, sc)
                    }
                    out += RepeatCopy(m, 1f)
                }
            }
            "absent.gridrepeat" -> {
                val n = e.value("count", t, 5f).roundToInt().coerceIn(0, 30)
                val sx = e.value("position", t, 500f, 0)
                val sy = e.value("position", t, 500f, 1)
                val stagger = e.value("stagger", t, 0f)
                for (row in (n - 1) downTo 0) {
                    for (col in (n - 1) downTo 0) {
                        val ax = (if (n > 1) col.toFloat() / (n - 1) - 0.5f else 0f) * sx + if (row % 2 != 0) stagger else 0f
                        val ay = (if (n > 1) row.toFloat() / (n - 1) - 0.5f else 0f) * sy
                        out += RepeatCopy(Matrix().apply { setTranslate(ax, ay) }, 1f)
                    }
                }
            }
            else -> return null
        }
        return out
    }

    private fun drawEcho(
        canvas: Canvas,
        scene: EngineScene,
        layer: EngineLayer,
        echo: EngineEffect,
        timeMs: Double,
        alpha: Float,
        cameraView: Boolean,
    ) {
        val t = layer.localTime(timeMs)
        val count = echo.value("count", t, 3f).roundToInt().coerceIn(1, 16)
        val delayMs = echo.value("time", t, 0.1f) * 1000.0
        val decay = echo.value("alpha", t, 0.5f).coerceIn(0f, 1f)
        for (i in count downTo 1) {
            val past = timeMs - i * delayMs
            if (layer.activeAt(past)) {
                val a = alpha * Math.pow(decay.toDouble(), i.toDouble()).toFloat()
                if (a > 0.01f) drawSingleLayer(canvas, scene, layer, past, a, null, cameraView)
            }
        }
    }

    private fun drawSingleLayer(
        canvas: Canvas,
        scene: EngineScene,
        layer: EngineLayer,
        timeMs: Double,
        alpha: Float,
        extraMatrix: Matrix?,
        cameraView: Boolean,
    ) {
        val m = SceneTransforms.siblingMatrix(scene.layers, layer, timeMs)
        if (extraMatrix != null) {
            m.preConcat(extraMatrix)
        }
        val t = layer.localTime(timeMs)
        canvas.save()
        canvas.concat(m)

        when (layer.kind) {
            "embedScene" -> drawEmbedScene(canvas, scene, layer, timeMs, alpha, cameraView)
            "text" -> drawTextLayer(canvas, layer, t, alpha)
            "drawing" -> drawFreehandLayer(canvas, layer, t, alpha)
            "model" -> drawModelLayer(canvas, layer, timeMs, alpha)
            else -> drawShapeLayer(canvas, scene, layer, t, alpha)
        }

        canvas.restore()
    }

    private fun drawEmbedScene(
        canvas: Canvas,
        parentScene: EngineScene,
        group: EngineLayer,
        timeMs: Double,
        alpha: Float,
        cameraView: Boolean,
    ) {
        val nestedMs = SceneTransforms.nestedTime(group, timeMs)
        if (nestedMs < 0.0) return
        val w = group.innerWidth
        val h = group.innerHeight
        if (w <= 0 || h <= 0) return

        val innerScene = EngineScene(
            width = w,
            height = h,
            fps = group.retiming.fps.roundToInt().coerceAtLeast(1),
            totalTime = group.retiming.length,
            bgColor = group.innerBackground,
            layers = group.children,
            mediaOrientation = parentScene.mediaOrientation,
        )

        val save = if (alpha < 0.999f) {
            val p = Paint().apply { this.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255) }
            canvas.saveLayer(-w * 0.5f, -h * 0.5f, w * 0.5f, h * 0.5f, p)
        } else {
            canvas.save()
        }
        canvas.translate(-w * 0.5f, -h * 0.5f)
        canvas.clipRect(0f, 0f, w.toFloat(), h.toFloat())
        drawScene(canvas, innerScene, nestedMs, cameraView = true, accurateBlur = false)
        canvas.restoreToCount(save)
    }

    private fun drawShapeLayer(
        canvas: Canvas,
        scene: EngineScene,
        layer: EngineLayer,
        t: Float,
        alpha: Float,
    ) {
        val path = SceneGeometry.shapePath(layer, t)
        val bounds = RectF()
        path.computeBounds(bounds, true)

        // Shadow first
        val shadow = layer.shadow
        if (shadow != null && shadow.enabled) {
            val sSize = shadow.size.get(0, t, 8f).coerceAtLeast(0f)
            val sOp = shadow.opacity.get(0, t, 0.5f).coerceIn(0f, 1f) * alpha
            val sColor = evalColor(shadow.color, t, Color.BLACK, sOp)
            val ox = shadow.offset.get(0, t, 0f)
            val oy = shadow.offset.get(1, t, 8f)
            if (((sColor ushr 24) and 0xFF) > 0) {
                val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = sColor
                    if (sSize > 0.5f) maskFilter = BlurMaskFilter(sSize, BlurMaskFilter.Blur.NORMAL)
                }
                canvas.save()
                canvas.translate(ox, oy)
                canvas.drawPath(path, sp)
                canvas.restore()
            }
        }

        // Fill
        when (layer.fillType) {
            "none" -> Unit
            "media" -> drawMediaFill(canvas, scene, layer, path, bounds, alpha)
            "gradient" -> {
                val gp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    this.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
                    shader = buildGradientShader(layer.gradient, bounds)
                }
                canvas.drawPath(path, gp)
            }
            else -> {
                val c = evalColor(layer.fillColor, t, 0xFFCCCCCC.toInt(), alpha)
                if (((c ushr 24) and 0xFF) > 0) {
                    val fp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.FILL
                        color = c
                    }
                    canvas.drawPath(path, fp)
                }
            }
        }

        // Borders
        for (border in layer.borders) {
            if (!border.enabled) continue
            val bw = border.size.get(0, t, 4f).coerceAtLeast(0f)
            if (bw <= 0f) continue
            val bop = border.opacity.get(0, t, 1f).coerceIn(0f, 1f) * alpha
            val bc = evalColor(border.color, t, Color.BLACK, bop)
            val bp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = bc
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
            }
            when (border.direction) {
                "inside" -> {
                    canvas.save()
                    canvas.clipPath(path)
                    bp.strokeWidth = bw * 2f
                    canvas.drawPath(path, bp)
                    canvas.restore()
                }
                "outside" -> {
                    val strokePath = Path()
                    bp.strokeWidth = bw * 2f
                    bp.getFillPath(path, strokePath)
                    val outOnly = Path()
                    outOnly.op(strokePath, path, Path.Op.DIFFERENCE)
                    val fp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.FILL
                        color = bc
                    }
                    canvas.drawPath(outOnly, fp)
                }
                else -> {
                    bp.strokeWidth = bw
                    canvas.drawPath(path, bp)
                }
            }
        }

        // Path stroke
        if (layer.stroke.present && layer.stroke.enabled) {
            val sw = layer.stroke.size.get(0, t, 8f).coerceAtLeast(0f)
            if (sw > 0f) {
                val sc = evalColor(layer.stroke.color, t, Color.WHITE, alpha)
                val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = sw
                    color = sc
                    strokeCap = when (layer.stroke.cap) {
                        "square" -> Paint.Cap.SQUARE
                        "butt" -> Paint.Cap.BUTT
                        else -> Paint.Cap.ROUND
                    }
                    strokeJoin = when (layer.stroke.join) {
                        "miter" -> Paint.Join.MITER
                        "round" -> Paint.Join.ROUND
                        else -> Paint.Join.BEVEL
                    }
                }
                canvas.drawPath(path, sp)
            }
        }
    }

    private fun drawMediaFill(
        canvas: Canvas,
        scene: EngineScene,
        layer: EngineLayer,
        path: Path,
        bounds: RectF,
        alpha: Float,
    ) {
        val bmp = media.getPicture(layer.mediaUri, layer.id)
        if (bmp == null || bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) return
        val bw = bounds.width()
        val bh = bounds.height()
        if (bw <= 0f || bh <= 0f) return

        val orientation = scene.mediaOrientation[layer.mediaUri] ?: 0
        val iw = if (orientation == 90 || orientation == 270) bmp.height.toFloat() else bmp.width.toFloat()
        val ih = if (orientation == 90 || orientation == 270) bmp.width.toFloat() else bmp.height.toFloat()
        val sx: Float
        val sy: Float
        when (layer.mediaFillMode) {
            "stretch" -> {
                sx = bw / iw
                sy = bh / ih
            }
            "fit" -> {
                val s = min(bw / iw, bh / ih)
                sx = s; sy = s
            }
            else -> {
                val s = max(bw / iw, bh / ih)
                sx = s; sy = s
            }
        }

        val m = Matrix()
        m.setTranslate(-bmp.width * 0.5f, -bmp.height * 0.5f)
        if (orientation != 0) m.postRotate(orientation.toFloat())
        m.postScale(sx, sy)
        m.postTranslate(bounds.centerX(), bounds.centerY())

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            this.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
        }
        canvas.save()
        canvas.clipPath(path)
        canvas.drawBitmap(bmp, m, paint)
        canvas.restore()
    }

    private fun buildGradientShader(g: EngineGradient, bounds: RectF): Shader {
        val x0 = bounds.left + g.startX * bounds.width()
        val y0 = bounds.top + g.startY * bounds.height()
        val x1 = bounds.left + g.endX * bounds.width()
        val y1 = bounds.top + g.endY * bounds.height()
        return when (g.type) {
            "radial" -> RadialGradient(x0, y0, hypot(x1 - x0, y1 - y0).coerceAtLeast(1f), g.startColor, g.endColor, Shader.TileMode.CLAMP)
            "sweep" -> SweepGradient(bounds.centerX(), bounds.centerY(), intArrayOf(g.startColor, g.endColor, g.startColor), null)
            else -> LinearGradient(x0, y0, x1, y1, g.startColor, g.endColor, Shader.TileMode.CLAMP)
        }
    }

    private fun drawTextLayer(canvas: Canvas, layer: EngineLayer, t: Float, alpha: Float) {
        val td = layer.text ?: return
        val content = td.content
        if (content.isEmpty()) return

        val tf = resolveTypeface(td)
        val color = evalColor(layer.fillColor, t, Color.WHITE, alpha)
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = td.size
            this.color = color
            typeface = tf
            letterSpacing = td.letterSpacing
        }
        val alignment = when (td.align) {
            "center" -> Layout.Alignment.ALIGN_CENTER
            "right" -> Layout.Alignment.ALIGN_OPPOSITE
            else -> Layout.Alignment.ALIGN_NORMAL
        }
        val wrap = td.wrapWidth.roundToInt().coerceAtLeast(1)
        val layout = StaticLayout.Builder.obtain(content, 0, content.length, tp, wrap)
            .setAlignment(alignment)
            .setLineSpacing(0f, td.lineSpacing.coerceAtLeast(0.5f))
            .setIncludePad(false)
            .build()

        canvas.save()
        canvas.translate(-wrap * 0.5f, -layout.height * 0.5f)
        // Optional shadow / border on text
        layer.shadow?.takeIf { it.enabled }?.let { sh ->
            val sColor = evalColor(sh.color, t, Color.BLACK, sh.opacity.get(0, t, 0.5f) * alpha)
            val sRad = sh.size.get(0, t, 6f).coerceAtLeast(0.5f)
            val ox = sh.offset.get(0, t, 0f)
            val oy = sh.offset.get(1, t, 6f)
            val sp = TextPaint(tp).apply {
                this.color = sColor
                maskFilter = BlurMaskFilter(sRad, BlurMaskFilter.Blur.NORMAL)
            }
            val shLayout = StaticLayout.Builder.obtain(content, 0, content.length, sp, wrap)
                .setAlignment(alignment)
                .setLineSpacing(0f, td.lineSpacing.coerceAtLeast(0.5f))
                .setIncludePad(false)
                .build()
            canvas.save()
            canvas.translate(ox, oy)
            shLayout.draw(canvas)
            canvas.restore()
        }
        for (border in layer.borders) {
            if (!border.enabled) continue
            val bw = border.size.get(0, t, 4f)
            if (bw <= 0f) continue
            val bc = evalColor(border.color, t, Color.BLACK, border.opacity.get(0, t, 1f) * alpha)
            val bp = TextPaint(tp).apply {
                style = Paint.Style.STROKE
                strokeWidth = bw * 2f
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
                this.color = bc
            }
            StaticLayout.Builder.obtain(content, 0, content.length, bp, wrap)
                .setAlignment(alignment)
                .setLineSpacing(0f, td.lineSpacing.coerceAtLeast(0.5f))
                .setIncludePad(false)
                .build()
                .draw(canvas)
        }
        layout.draw(canvas)
        canvas.restore()
    }

    private fun resolveTypeface(td: EngineTextData): Typeface {
        val key = "${td.fontPath ?: td.fontFamily}:${td.weight}:${td.italic}"
        return typefaceCache.getOrPut(key) {
            val base = td.fontPath?.let { path ->
                runCatching {
                    val f = File(path)
                    if (f.isFile) Typeface.createFromFile(f) else null
                }.getOrNull()
            } ?: Typeface.create(td.fontFamily, if (td.italic) Typeface.ITALIC else Typeface.NORMAL)
            Typeface.create(base, td.weight.coerceIn(100, 1000), td.italic)
        }
    }

    private fun drawFreehandLayer(canvas: Canvas, layer: EngineLayer, t: Float, alpha: Float) {
        if (layer.strokes.isEmpty()) return
        val progress = layer.effect("absent.drawingprogress")?.value("progress", t, 1f)?.coerceIn(0f, 1f) ?: 1f
        val sc = canvas.saveLayer(null, Paint().apply { this.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255) })
        for (s in layer.strokes) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                if (s.tool == 3) {
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
                    color = Color.BLACK
                } else {
                    color = s.color
                }
                if (s.filled) {
                    style = Paint.Style.FILL
                } else {
                    style = Paint.Style.STROKE
                    strokeWidth = s.width
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
            }
            if (progress < 0.999f && !s.filled) {
                val pm = PathMeasure(s.geometry, false)
                val seg = Path()
                pm.getSegment(0f, pm.length * progress, seg, true)
                canvas.drawPath(seg, paint)
            } else {
                canvas.drawPath(s.geometry, paint)
            }
        }
        canvas.restoreToCount(sc)
    }

    private fun drawModelLayer(canvas: Canvas, layer: EngineLayer, timeMs: Double, alpha: Float) {
        val m = media.models[layer.mediaUri] ?: return
        if (m.triangleCount <= 0) return
        val t = layer.localTime(timeMs)
        val size = layer.value("size", 0, t, 200f)
        val seconds = ((layer.steppedMs(timeMs) - layer.startTime) / 1000.0).toFloat()
        val spinDeg = layer.value("spin", 0, t, 0f) * seconds
        val spinRad = (spinDeg * PI / 180.0).toFloat()
        val cs = cos(spinRad)
        val sn = sin(spinRad)

        val lightAngle = layer.value("lightAngle", 0, t, 135f) * PI.toFloat() / 180f
        var lx = cos(lightAngle)
        var ly = -sin(lightAngle)
        var lz = -1.2f
        val lLen = sqrt(lx * lx + ly * ly + lz * lz).coerceAtLeast(1e-4f)
        lx /= lLen; ly /= lLen; lz /= lLen

        val ambient = layer.value("ambient", 0, t, 0.35f)
        val intensity = layer.value("intensity", 0, t, 1f)

        val vCount = m.vertexCount
        val projX = FloatArray(vCount)
        val projY = FloatArray(vCount)
        val projZ = FloatArray(vCount)
        val camDist = 600f
        for (v in 0 until vCount) {
            val x0 = m.positions[v * 3] * size
            val y0 = m.positions[v * 3 + 1] * size
            val z0 = m.positions[v * 3 + 2] * size
            val rx = x0 * cs + z0 * sn
            val rz = -x0 * sn + z0 * cs
            val persp = camDist / (camDist - rz).coerceAtLeast(10f)
            projX[v] = rx * persp
            projY[v] = y0 * persp
            projZ[v] = rz
        }

        data class Face(val depth: Float, val idx: Int, val back: Boolean)
        val faces = ArrayList<Face>(m.triangleCount)
        for (k in 0 until m.triangleCount) {
            val a = m.triangles[k * 3]
            val b = m.triangles[k * 3 + 1]
            val c = m.triangles[k * 3 + 2]
            val cross = (projX[b] - projX[a]) * (projY[c] - projY[a]) - (projY[b] - projY[a]) * (projX[c] - projX[a])
            val back = cross >= 0f
            if (back && !m.twoSided) continue
            faces += Face(projZ[a] + projZ[b] + projZ[c], k, back)
        }
        faces.sortBy { it.depth }

        val verts = FloatArray(faces.size * 6)
        val colors = IntArray(faces.size * 3)
        val aByte = (alpha * 255f).roundToInt().coerceIn(0, 255)
        for (fi in faces.indices) {
            val f = faces[fi]
            for (i in 0 until 3) {
                val v = m.triangles[f.idx * 3 + i]
                val outV = fi * 3 + i
                verts[outV * 2] = projX[v]
                verts[outV * 2 + 1] = projY[v]
                val nx0 = m.normals[v * 3]
                val ny0 = m.normals[v * 3 + 1]
                val nz0 = m.normals[v * 3 + 2]
                val rnx = nx0 * cs + nz0 * sn
                val rnz = -nx0 * sn + nz0 * cs
                val dot = (rnx * lx + ny0 * ly + rnz * lz) * (if (f.back) -1f else 1f)
                val k = (ambient + intensity * max(0f, dot)).coerceIn(0f, 2f)
                val col = m.colors[v]
                val r = (((col ushr 16) and 0xFF) * k).roundToInt().coerceIn(0, 255)
                val g = (((col ushr 8) and 0xFF) * k).roundToInt().coerceIn(0, 255)
                val bl = ((col and 0xFF) * k).roundToInt().coerceIn(0, 255)
                val va = ((((col ushr 24) and 0xFF) * aByte) / 255).coerceIn(0, 255)
                colors[outV] = (va shl 24) or (r shl 16) or (g shl 8) or bl
            }
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawVertices(
            Canvas.VertexMode.TRIANGLES,
            verts.size, verts, 0,
            null, 0,
            colors, 0,
            null, 0, 0,
            paint,
        )
    }

    private fun drawCheckerboard(canvas: Canvas, scene: EngineScene, scale: Float, dx: Float, dy: Float, px: Float) {
        val area = RectF(dx, dy, dx + scene.width * scale, dy + scene.height * scale)
        val cell = 25f * px
        if (cell <= 0f) return
        val dark = Paint().apply { color = Color.rgb(0xCC, 0xCC, 0xCC) }
        canvas.save()
        canvas.clipRect(area)
        canvas.drawColor(Color.rgb(0xE5, 0xE5, 0xE5))
        val cols = ceil(area.width() / cell).toInt()
        val rows = ceil(area.height() / cell).toInt()
        for (row in 0 until rows) {
            var col = (row + 1) and 1
            while (col < cols) {
                canvas.drawRect(
                    area.left + col * cell,
                    area.bottom - (row + 1) * cell,
                    area.left + (col + 1) * cell,
                    area.bottom - row * cell,
                    dark,
                )
                col += 2
            }
        }
        canvas.restore()
    }

    private fun drawGrid(canvas: Canvas, width: Int, height: Int, scene: EngineScene, scale: Float, dx: Float, dy: Float, spacing: Float) {
        val gap = spacing * scale
        val fade = ((gap - 6f) / 18f).coerceIn(0f, 1f)
        val view = RectF(0f, 0f, width.toFloat(), height.toFloat())
        val sc = RectF(dx, dy, dx + scene.width * scale, dy + scene.height * scale)
        if (!(fade > 0f) || !view.intersect(sc)) return
        val paint = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f
            color = Color.argb((120 * fade).roundToInt(), 0x80, 0x80, 0x80)
        }
        var k = ceil((view.left - dx) / gap)
        while (dx + k * gap <= view.right) {
            val x = floor(dx + k * gap) + 0.5f
            canvas.drawLine(x, view.top, x, view.bottom, paint)
            k++
        }
        k = ceil((view.top - dy) / gap)
        while (dy + k * gap <= view.bottom) {
            val y = floor(dy + k * gap) + 0.5f
            canvas.drawLine(view.left, y, view.right, y, paint)
            k++
        }
    }

    private fun drawCameraFrames(canvas: Canvas, scene: EngineScene, timeMs: Double, seenThrough: Boolean, scale: Float, dx: Float, dy: Float, px: Float) {
        val active = SceneTransforms.activeCamera(scene.layers, timeMs)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        for (l in scene.layers) {
            if (l.kind != "camera" || !l.activeAt(timeMs) || (seenThrough && l === active)) continue
            val t = l.localTime(timeMs)
            val reach = tan(l.camera.fov.get(0, t, 60f) * 0.5f * PI.toFloat() / 180f) * 2f * -l.location.get(2, t, 0f) / max(scene.width, scene.height)
            val w = scene.width * reach * 0.5f
            val h = scene.height * reach * 0.5f
            if (!(w > 0f && h > 0f)) continue
            val p = Path().apply {
                addRect(-w, -h, w, h, Path.Direction.CW)
                if (!l.camera.orthographic) {
                    moveTo(-w, h); lineTo(w, -h)
                    moveTo(-w, -h); lineTo(w, h)
                }
            }
            val m = Matrix().apply {
                setTranslate(dx, dy)
                preScale(scale, scale)
                preConcat(SceneTransforms.layerMatrix(l, t))
            }
            p.transform(m)
            paint.strokeWidth = 2.8125f * px
            paint.color = Color.argb(0xBF, 0x80, 0x80, 0x80)
            canvas.drawPath(p, paint)
            paint.strokeWidth = 1.40625f * px
            paint.color = Color.argb(0xBF, 0, 0, 0)
            canvas.drawPath(p, paint)
        }
    }

    private fun drawSelection(canvas: Canvas, q: Array<PointF>, handles: Int, px: Float) {
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f * px
            color = 0xFFFFFFFF.toInt()
        }
        val outline = Path().apply {
            moveTo(q[0].x, q[0].y)
            lineTo(q[1].x, q[1].y)
            lineTo(q[2].x, q[2].y)
            lineTo(q[3].x, q[3].y)
            close()
        }
        val shadowStroke = Paint(stroke).apply {
            strokeWidth = 4.5f * px
            color = 0x66000000
        }
        canvas.drawPath(outline, shadowStroke)
        canvas.drawPath(outline, stroke)

        if (handles <= 0) return
        val pts = ArrayList<PointF>()
        for (i in 0 until 4) {
            pts += q[i]
            if (handles >= 8) {
                val next = q[(i + 1) % 4]
                pts += PointF((q[i].x + next.x) * 0.5f, (q[i].y + next.y) * 0.5f)
            }
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xFFFFFFFF.toInt()
        }
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f * px
            color = 0xFF000000.toInt()
        }
        val r = 7f * px
        for (pt in pts) {
            canvas.drawCircle(pt.x, pt.y, r, fill)
            canvas.drawCircle(pt.x, pt.y, r, ring)
        }
    }

    private fun drawMotionPath(canvas: Canvas, layer: EngineLayer, timeMs: Double, fps: Int, scale: Float, dx: Float, dy: Float, px: Float) {
        val loc = layer.location
        if (loc.keys.size < 2) return
        val p = Path()
        val steps = 40
        for (s in 0..steps) {
            val u = s.toFloat() / steps
            val x = loc.get(0, u, 0f) * scale + dx
            val y = loc.get(1, u, 0f) * scale + dy
            if (s == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f * px
            color = 0xCCFF8F66.toInt()
        }
        canvas.drawPath(p, paint)
        paint.style = Paint.Style.FILL
        for (kf in loc.keys) {
            val kx = kf.v.getOrElse(0) { 0f } * scale + dx
            val ky = kf.v.getOrElse(1) { 0f } * scale + dy
            canvas.drawCircle(kx, ky, 5.5f * px, paint)
        }
    }

    private fun drawPointEdit(canvas: Canvas, layer: EngineLayer, toTarget: Matrix, px: Float, handles: Int, t: Float) {
        val p = Path(SceneGeometry.outlineAt(layer, t))
        p.transform(toTarget)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f * px
            color = 0xFFFF8F66.toInt()
        }
        canvas.drawPath(p, stroke)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0xFFFFFFFF.toInt() }
        val activeIdx = handles - 100
        var idx = 0
        for (c in layer.contours) {
            for (k in c.knots) {
                val pt = floatArrayOf(k.p.get(0, t, 0f), k.p.get(1, t, 0f))
                toTarget.mapPoints(pt)
                if (idx == activeIdx) {
                    fill.color = 0xFFFF8F66.toInt()
                    canvas.drawCircle(pt[0], pt[1], 8f * px, fill)
                } else {
                    fill.color = 0xFFFFFFFF.toInt()
                    canvas.drawCircle(pt[0], pt[1], 6f * px, fill)
                }
                idx++
            }
        }
    }

    private fun drawSnapGuides(canvas: Canvas, width: Int, height: Int, guides: List<SnapGuide>, scale: Float, dx: Float, dy: Float, px: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF3B30.toInt() }
        for (g in guides) {
            paint.strokeWidth = (if (g.wide) 3f else 1.5f) * px
            if (g.vertical) {
                val x = dx + g.at * scale
                canvas.drawLine(x, 0f, x, height.toFloat(), paint)
            } else {
                val y = dy + g.at * scale
                canvas.drawLine(0f, y, width.toFloat(), y, paint)
            }
        }
    }

    private fun evalColor(anim: Anim, t: Float, fallback: Int, alphaMul: Float): Int {
        val fa = ((fallback ushr 24) and 0xFF) / 255f
        val fr = ((fallback ushr 16) and 0xFF) / 255f
        val fg = ((fallback ushr 8) and 0xFF) / 255f
        val fb = (fallback and 0xFF) / 255f
        val a = (anim.get(0, t, fa) * alphaMul).coerceIn(0f, 1f)
        val r = anim.get(1, t, fr).coerceIn(0f, 1f)
        val g = anim.get(2, t, fg).coerceIn(0f, 1f)
        val b = anim.get(3, t, fb).coerceIn(0f, 1f)
        return Color.argb((a * 255f).roundToInt(), (r * 255f).roundToInt(), (g * 255f).roundToInt(), (b * 255f).roundToInt())
    }

    private fun isMotionOnlyEffect(id: String): Boolean = id in MOTION_EFFECT_IDS
    private fun isRepeatEffect(id: String): Boolean = id in REPEAT_EFFECT_IDS

    private fun toBlendMode(name: String): BlendMode? = when (name) {
        "multiply" -> BlendMode.MULTIPLY
        "screen" -> BlendMode.SCREEN
        "overlay" -> BlendMode.OVERLAY
        "darken" -> BlendMode.DARKEN
        "lighten" -> BlendMode.LIGHTEN
        "add", "plus" -> BlendMode.PLUS
        "difference" -> BlendMode.DIFFERENCE
        "hue" -> BlendMode.HUE
        "color" -> BlendMode.COLOR
        else -> null
    }

    companion object {
        private val MOTION_EFFECT_IDS = setOf(
            "absent.autoshake", "absent.randomdisplace", "absent.randomjitter",
            "absent.oscillate", "absent.swing", "absent.spin",
            "absent.pulsesize", "absent.pulseopacity", "absent.echo",
            "absent.timequant", "absent.shutterblur", "absent.movealongpath",
        )
        private val REPEAT_EFFECT_IDS = setOf(
            "absent.repeat", "absent.linearrepeat", "absent.radialrepeat",
            "absent.gridrepeat", "absent.repeatalongpath", "absent.scatterfield",
        )

        fun hardwareBufferToBitmap(buffer: HardwareBuffer, crop: Rect? = null): Bitmap? {
            return runCatching {
                val wrapped = Bitmap.wrapHardwareBuffer(buffer, null) ?: return null
                val soft = wrapped.copy(Bitmap.Config.ARGB_8888, false)
                wrapped.recycle()
                if (soft == null) return null
                if (crop != null && crop.width() > 0 && crop.height() > 0 &&
                    (crop.left > 0 || crop.top > 0 || crop.right < soft.width || crop.bottom < soft.height)
                ) {
                    val l = crop.left.coerceIn(0, soft.width - 1)
                    val t = crop.top.coerceIn(0, soft.height - 1)
                    val w = crop.width().coerceIn(1, soft.width - l)
                    val h = crop.height().coerceIn(1, soft.height - t)
                    Bitmap.createBitmap(soft, l, t, w, h).also { soft.recycle() }
                } else soft
            }.getOrNull()
        }

        fun bitmapToRgba(bitmap: Bitmap, unpremultiply: Boolean): ByteArray {
            val w = bitmap.width
            val h = bitmap.height
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            val out = ByteArray(w * h * 4)
            for (i in pixels.indices) {
                val argb = pixels[i]
                val a = (argb ushr 24) and 0xFF
                var r = (argb ushr 16) and 0xFF
                var g = (argb ushr 8) and 0xFF
                var b = argb and 0xFF
                if (unpremultiply && a in 1..254) {
                    r = min(255, (r * 255 + a / 2) / a)
                    g = min(255, (g * 255 + a / 2) / a)
                    b = min(255, (b * 255 + a / 2) / a)
                }
                val base = i * 4
                out[base] = r.toByte()
                out[base + 1] = g.toByte()
                out[base + 2] = b.toByte()
                out[base + 3] = a.toByte()
            }
            return out
        }
    }
}
