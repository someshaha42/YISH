package app.absentmotion.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.HardwareRenderer
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.media.Image
import android.view.Surface
import app.absentmotion.media.Mesh
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

class NativeEngine(private val backend: Backend) : AutoCloseable {
    enum class Backend { GRAPHITE, GANESH }

    private class Target(
        val surface: Surface,
        val forEncoder: Boolean,
        var width: Int,
        var height: Int,
        val renderer: HardwareRenderer,
        val rootNode: RenderNode,
        var lastRenderMs: Double = 0.0,
    )

    private val media = MediaStore()
    private val effectRegistry = ConcurrentHashMap<String, CompiledEffect>()
    private val renderer = SceneRenderer(media, effectRegistry)
    private val targets = HashMap<Long, Target>()
    private val nextTarget = AtomicLong(1L)

    private var scene: EngineScene? = null
    private var cameraView = true
    private var accurateBlur = false
    private var closed = false

    val failed: Boolean get() = closed

    val info: String
        get() = """{"backend":"kotlin-${backend.name.lowercase()}","displayTiming":false,"maxPictureSize":4096}"""

    fun attach(surface: Surface, forEncoder: Boolean, width: Int = 0, height: Int = 0): Long {
        check(!closed) { "engine closed" }
        check(surface.isValid) { "attach failed" }
        val id = nextTarget.getAndIncrement()
        val rootNode = RenderNode("am-target-$id")
        val hwRenderer = HardwareRenderer().apply {
            setSurface(surface)
            setContentRoot(rootNode)
        }
        targets[id] = Target(surface, forEncoder, width, height, hwRenderer, rootNode)
        return id
    }

    fun resizeTarget(target: Long, width: Int, height: Int) {
        val t = targets[target] ?: return
        if (width > 0 && height > 0) {
            t.width = width
            t.height = height
        }
    }

    fun detach(target: Long) {
        val t = targets.remove(target) ?: return
        runCatching { t.renderer.stop() }
        runCatching { t.renderer.setSurface(null) }
        runCatching { t.renderer.destroy() }
    }

    fun timing(target: Long): String {
        val t = targets[target] ?: return "{}"
        return """{"drawMs":${t.lastRenderMs}}"""
    }

    fun setScene(xml: String) {
        scene = SceneParser.parse(xml)
    }

    fun loadEffect(xml: String): String = renderer.loadEffect(xml)

    val maxPictureSize: Int get() = 4096

    fun setPicture(uri: String, bitmap: Bitmap?, layerId: Long = 0): Boolean {
        if (bitmap == null) {
            media.setPicture(uri, layerId, null)
            return true
        }
        val copy = if (bitmap.config == Bitmap.Config.HARDWARE) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        } else bitmap
        media.setPicture(uri, layerId, copy)
        return copy != null
    }

    fun setPicture(
        uri: String,
        buffer: HardwareBuffer,
        layerId: Long = 0,
        opaque: Boolean = true,
        standard: Int = 0,
        range: Int = 0,
        crop: Rect? = null,
    ): Boolean {
        val bmp = SceneRenderer.hardwareBufferToBitmap(buffer, crop) ?: return false
        media.setPicture(uri, layerId, bmp)
        return true
    }

    fun setVideoFrame(
        uri: String,
        layerId: Long,
        pts: Long,
        buffer: HardwareBuffer,
        standard: Int = 0,
        range: Int = 0,
        crop: Rect? = null,
    ): Boolean {
        val bmp = SceneRenderer.hardwareBufferToBitmap(buffer, crop) ?: return false
        media.setVideoFrame(uri, layerId, pts, bmp)
        media.setPicture(uri, layerId, bmp)
        return true
    }

    fun interpolateVideo(
        uri: String,
        layerId: Long,
        a: Long,
        b: Long,
        t: Float,
        flow: Boolean,
        params: FloatArray,
    ): Boolean {
        val frames = media.videoFrames[media.key(uri, layerId)] ?: return false
        val fa = frames.firstOrNull { it.pts == a }?.bitmap
        val fb = frames.firstOrNull { it.pts == b }?.bitmap
        val u = t.coerceIn(0f, 1f)
        val out = when {
            fa != null && fb != null && fa !== fb -> {
                if (u <= 0.02f) fa
                else if (u >= 0.98f) fb
                else {
                    val bmp = Bitmap.createBitmap(fa.width, fa.height, Bitmap.Config.ARGB_8888)
                    val c = Canvas(bmp)
                    c.drawBitmap(fa, 0f, 0f, null)
                    val p = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = (u * 255f).roundToInt().coerceIn(0, 255) }
                    c.drawBitmap(fb, 0f, 0f, p)
                    bmp
                }
            }
            fa != null -> fa
            fb != null -> fb
            else -> return false
        }
        media.setPicture(uri, layerId, out)
        return true
    }

    fun moshStart(uri: String, layerId: Long, pts: LongArray, mosh: FloatArray, flow: FloatArray): Int {
        media.moshSessions[media.key(uri, layerId)] = MoshConfig(pts.copyOf(), mosh.copyOf(), flow.copyOf())
        return pts.size
    }

    fun moshFrame(
        uri: String,
        layerId: Long,
        step: Int,
        buffer: HardwareBuffer,
        standard: Int = 0,
        range: Int = 0,
        crop: Rect? = null,
    ): Boolean {
        val bmp = SceneRenderer.hardwareBufferToBitmap(buffer, crop) ?: return false
        val k = media.key(uri, layerId)
        val cfg = media.moshSessions[k]
        if (cfg != null) {
            cfg.frames[step] = bmp
            val amount = cfg.mosh.getOrElse(step) { 0f }.coerceIn(0f, 1f)
            val prev = cfg.frames[step - 1]
            if (prev != null && amount > 0.05f) {
                val out = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
                val c = Canvas(out)
                c.drawBitmap(bmp, 0f, 0f, null)
                val p = Paint().apply { alpha = (amount * 200f).roundToInt().coerceIn(0, 255) }
                c.drawBitmap(prev, 0f, 0f, p)
                media.setPicture(uri, layerId, out)
                return true
            }
        }
        media.setPicture(uri, layerId, bmp)
        return true
    }

    fun renderScene(
        target: Long,
        timeMs: Double,
        scale: Float,
        dx: Float,
        dy: Float,
        background: Int,
        selectedId: Long,
        handles: Int,
        view: PreviewView,
    ): Int {
        val s = scene ?: return 0
        val t = targets[target] ?: return -1
        if (!t.surface.isValid) return -1
        val w = if (t.width > 0) t.width else s.width.coerceAtLeast(1)
        val h = if (t.height > 0) t.height else s.height.coerceAtLeast(1)
        val startNs = System.nanoTime()
        t.rootNode.setPosition(0, 0, w, h)
        val canvas = t.rootNode.beginRecording(w, h)
        try {
            renderer.renderPreview(
                canvas, w, h, s, timeMs, scale, dx, dy,
                background, selectedId, handles, view, cameraView, accurateBlur,
            )
        } finally {
            t.rootNode.endRecording()
        }
        val sync = t.renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
        t.lastRenderMs = (System.nanoTime() - startNs) / 1e6
        return if (sync == HardwareRenderer.SYNC_LOST_SURFACE_REWARD_IF_FOUND || sync == HardwareRenderer.SYNC_CONTEXT_IS_STOPPED) -1 else 0
    }

    fun setCameraView(on: Boolean) {
        cameraView = on
    }

    fun setAccurateBlur(on: Boolean) {
        accurateBlur = on
    }

    fun renderFrame(target: Long, timeMs: Double, background: Int, presentTimeNs: Long): Int {
        val s = scene ?: return -1
        val t = targets[target] ?: return -1
        if (!t.surface.isValid) return -1
        val w = if (t.width > 0) t.width else s.width.coerceAtLeast(1)
        val h = if (t.height > 0) t.height else s.height.coerceAtLeast(1)
        t.rootNode.setPosition(0, 0, w, h)
        val canvas = t.rootNode.beginRecording(w, h)
        try {
            renderer.renderFrame(canvas, w, h, s, timeMs, background, cameraView, accurateBlur)
        } finally {
            t.rootNode.endRecording()
        }
        val sync = t.renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
        return if (sync == HardwareRenderer.SYNC_LOST_SURFACE_REWARD_IF_FOUND || sync == HardwareRenderer.SYNC_CONTEXT_IS_STOPPED) -1 else 0
    }

    fun renderBuffer(buffer: HardwareBuffer, timeMs: Double, background: Int): Int = -1

    fun renderImage(image: Image, timeMs: Double, background: Int): Int {
        val s = scene ?: return -1
        val w = image.width
        val h = image.height
        if (w <= 0 || h <= 0) return -1
        val bmp = renderer.renderStillBitmap(s, timeMs, w, h, background, cameraView, accurateBlur)
        return try {
            val plane = image.planes[0]
            val dst = plane.buffer
            val rowStride = plane.rowStride
            val pixelStride = plane.pixelStride.coerceAtLeast(4)
            if (bmp.config == Bitmap.Config.ARGB_8888 && pixelStride == 4 && rowStride == w * 4) {
                dst.rewind()
                bmp.copyPixelsToBuffer(dst)
            } else if (bmp.config == Bitmap.Config.ARGB_8888 && pixelStride == 4) {
                val packed = ByteBuffer.allocateDirect(w * h * 4)
                bmp.copyPixelsToBuffer(packed)
                packed.rewind()
                val row = ByteArray(w * 4)
                for (y in 0 until h) {
                    packed.get(row)
                    dst.position(y * rowStride)
                    dst.put(row)
                }
            } else {
                val rgba = SceneRenderer.bitmapToRgba(bmp, unpremultiply = false)
                if (pixelStride == 4 && rowStride == w * 4) {
                    dst.rewind()
                    dst.put(rgba)
                } else {
                    for (y in 0 until h) {
                        val srcOffset = y * w * 4
                        dst.position(y * rowStride)
                        if (pixelStride == 4) {
                            dst.put(rgba, srcOffset, w * 4)
                        } else {
                            for (x in 0 until w) {
                                val p = srcOffset + x * 4
                                val outPos = y * rowStride + x * pixelStride
                                dst.put(outPos, rgba[p])
                                dst.put(outPos + 1, rgba[p + 1])
                                dst.put(outPos + 2, rgba[p + 2])
                                dst.put(outPos + 3, rgba[p + 3])
                            }
                        }
                    }
                }
            }
            0
        } finally {
            bmp.recycle()
        }
    }

    fun releaseBuffers() {
        media.videoFrames.clear()
        media.moshSessions.clear()
    }

    val displayTiming: Boolean get() = false

    fun layerQuad(layerId: Long, timeMs: Double): FloatArray? =
        scene?.let { SceneTransforms.layerQuad(it, layerId, timeMs, cameraView) }

    fun layerBounds(layerId: Long, timeMs: Double): FloatArray? =
        scene?.let { SceneTransforms.layerBounds(it, layerId, timeMs, cameraView) }

    fun layerOutline(layerId: Long, timeMs: Double): String? {
        val s = scene ?: return null
        val l = s.layer(layerId) ?: return null
        val t = l.localTime(timeMs)
        return SceneGeometry.outlineToSvg(SceneGeometry.shapePath(l, t))
    }

    fun hitTest(x: Float, y: Float, timeMs: Double): Long =
        scene?.let { SceneTransforms.topLayerAt(it, timeMs, x, y, cameraView) } ?: 0L

    fun still(timeMs: Double, width: Int, height: Int): ByteArray? {
        val s = scene ?: return null
        if (width <= 0 || height <= 0) return null
        val bmp = renderer.renderStillBitmap(s, timeMs, width, height, 0, cameraView, accurateBlur)
        return try {
            SceneRenderer.bitmapToRgba(bmp, unpremultiply = true)
        } finally {
            bmp.recycle()
        }
    }

    fun shapeIcon(xml: String, size: Int, color: Int): ByteArray? {
        if (size <= 0) return null
        val parsed = runCatching { SceneParser.parse(xml) }.getOrNull() ?: return null
        val layer = parsed.layers.firstOrNull() ?: return null
        val bmp = renderer.renderShapeIconBitmap(layer, size, color)
        return try {
            SceneRenderer.bitmapToRgba(bmp, unpremultiply = false)
        } finally {
            bmp.recycle()
        }
    }

    fun setModel(uri: String, mesh: Mesh?): Boolean {
        if (mesh == null) media.models.remove(uri)
        else media.models[uri] = mesh
        return true
    }

    override fun close() {
        if (closed) return
        closed = true
        targets.keys.toList().forEach(::detach)
        targets.clear()
        media.clear()
        renderer.close()
    }

    companion object {
        fun ease(easing: String, us: FloatArray): FloatArray {
            val spec = EasingEngine.parseEasing(easing)
            return FloatArray(us.size) { i -> EasingEngine.ease(spec, us[i]) }
        }

        fun ease(easing: String, u: Float): Float {
            if (easing.isEmpty()) return u
            return EasingEngine.ease(EasingEngine.parseEasing(easing), u)
        }

        fun fastCaptionCpu(): Boolean {
            val cpuinfo = runCatching { File("/proc/cpuinfo").readText() }.getOrDefault("")
            val cores = cpuinfo.lineSequence()
                .filter { it.startsWith("Features") }
                .map { it.substringAfter(':').trim().split(Regex("\\s+")).toSet() }
                .toList()
            return cores.isNotEmpty() && cores.all {
                it.containsAll(listOf("asimddp", "asimdhp", "fphp", "atomics", "asimdrdm", "crc32"))
            }
        }
    }
}
