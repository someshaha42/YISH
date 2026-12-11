package app.absentmotion.media

import app.absentmotion.model.Pt
import java.io.Closeable
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal class TrackResult(val points: List<Pt>, val lost: Boolean)

internal interface PointTracker : Closeable {
    fun track(luma: LumaFrame): TrackResult
}

internal class MotionTracker(start: List<Pt>) : PointTracker {
    private class TrackState(var x: Float, var y: Float) {
        var patch: FloatArray? = null
        var patchMean = 0f
        var patchNorm = 0f
    }

    init {
        require(start.size in 1..4) { "The tracker needs one to four points" }
    }

    private val states = start.map { TrackState(it.x, it.y) }
    private var closed = false
    private var frameIndex = 0

    override fun track(luma: LumaFrame): TrackResult {
        check(!closed) { "The tracker is closed" }
        val w = luma.width
        val h = luma.height
        val pixels = luma.pixels
        require(w >= 1 && h >= 1 && pixels.size >= w * h) { "Invalid luma frame" }

        var anyLost = false
        for (st in states) {
            val prev = st.patch
            if (prev == null) {
                capturePatch(st, pixels, w, h, st.x, st.y)
                continue
            }

            val cx = st.x.roundToInt()
            val cy = st.y.roundToInt()
            val minX = max(PATCH_RADIUS, cx - SEARCH_RADIUS)
            val maxX = min(w - 1 - PATCH_RADIUS, cx + SEARCH_RADIUS)
            val minY = max(PATCH_RADIUS, cy - SEARCH_RADIUS)
            val maxY = min(h - 1 - PATCH_RADIUS, cy + SEARCH_RADIUS)
            if (minX > maxX || minY > maxY) {
                anyLost = true
                continue
            }

            // Coarse search (step 2) then fine search (step 1) around best coarse match
            var bestX = cx.coerceIn(minX, maxX)
            var bestY = cy.coerceIn(minY, maxY)
            var bestScore = -1f

            for (sy in minY..maxY step 2) {
                for (sx in minX..maxX step 2) {
                    val s = ncc(st, pixels, w, sx, sy)
                    if (s > bestScore) {
                        bestScore = s
                        bestX = sx
                        bestY = sy
                    }
                }
            }

            val fMinX = max(minX, bestX - 2)
            val fMaxX = min(maxX, bestX + 2)
            val fMinY = max(minY, bestY - 2)
            val fMaxY = min(maxY, bestY + 2)
            var fx = bestX
            var fy = bestY
            var fBest = -1f
            for (sy in fMinY..fMaxY) {
                for (sx in fMinX..fMaxX) {
                    val s = ncc(st, pixels, w, sx, sy)
                    if (s > fBest) {
                        fBest = s
                        fx = sx
                        fy = sy
                    }
                }
            }

            if (fBest < MIN_CONFIDENCE) {
                anyLost = true
            } else {
                // Subpixel parabolic refinement along x and y
                var subX = fx.toFloat()
                var subY = fy.toFloat()
                if (fx in (minX + 1) until maxX) {
                    val sl = ncc(st, pixels, w, fx - 1, fy)
                    val sr = ncc(st, pixels, w, fx + 1, fy)
                    val denom = 2f * (sl - 2f * fBest + sr)
                    if (denom < -1e-5f) subX += ((sl - sr) / denom).coerceIn(-0.5f, 0.5f)
                }
                if (fy in (minY + 1) until maxY) {
                    val su = ncc(st, pixels, w, fx, fy - 1)
                    val sd = ncc(st, pixels, w, fx, fy + 1)
                    val denom = 2f * (su - 2f * fBest + sd)
                    if (denom < -1e-5f) subY += ((su - sd) / denom).coerceIn(-0.5f, 0.5f)
                }
                st.x = subX.coerceIn(0f, (w - 1).toFloat())
                st.y = subY.coerceIn(0f, (h - 1).toFloat())
                if (frameIndex % 15 == 0 && fBest > 0.8f) {
                    capturePatch(st, pixels, w, h, st.x, st.y)
                }
            }
        }
        frameIndex++
        return TrackResult(states.map { Pt(it.x, it.y) }, anyLost)
    }

    private fun capturePatch(st: TrackState, pixels: ByteArray, w: Int, h: Int, px: Float, py: Float) {
        val cx = px.roundToInt().coerceIn(PATCH_RADIUS, max(PATCH_RADIUS, w - 1 - PATCH_RADIUS))
        val cy = py.roundToInt().coerceIn(PATCH_RADIUS, max(PATCH_RADIUS, h - 1 - PATCH_RADIUS))
        val side = 2 * PATCH_RADIUS + 1
        val arr = FloatArray(side * side)
        var sum = 0f
        var idx = 0
        for (dy in -PATCH_RADIUS..PATCH_RADIUS) {
            val y = (cy + dy).coerceIn(0, h - 1)
            for (dx in -PATCH_RADIUS..PATCH_RADIUS) {
                val x = (cx + dx).coerceIn(0, w - 1)
                val v = (pixels[y * w + x].toInt() and 0xFF).toFloat()
                arr[idx++] = v
                sum += v
            }
        }
        val mean = sum / arr.size
        var sq = 0f
        for (v in arr) {
            val d = v - mean
            sq += d * d
        }
        st.patch = arr
        st.patchMean = mean
        st.patchNorm = sqrt(sq)
    }

    private fun ncc(st: TrackState, pixels: ByteArray, w: Int, cx: Int, cy: Int): Float {
        val patch = st.patch ?: return 0f
        val pNorm = st.patchNorm
        val pMean = st.patchMean
        var sum = 0f
        var idx = 0
        // Stride 2 sampling inside the 33x33 patch for fast tracking
        val side = 2 * PATCH_RADIUS + 1
        var count = 0
        for (dy in -PATCH_RADIUS..PATCH_RADIUS step 2) {
            val row = (cy + dy) * w
            val pRow = (dy + PATCH_RADIUS) * side
            for (dx in -PATCH_RADIUS..PATCH_RADIUS step 2) {
                val v = (pixels[row + cx + dx].toInt() and 0xFF).toFloat()
                sum += v
                count++
            }
        }
        if (count == 0) return 0f
        val candMean = sum / count
        var num = 0f
        var candSq = 0f
        var pSq = 0f
        for (dy in -PATCH_RADIUS..PATCH_RADIUS step 2) {
            val row = (cy + dy) * w
            val pRow = (dy + PATCH_RADIUS) * side
            for (dx in -PATCH_RADIUS..PATCH_RADIUS step 2) {
                val v = (pixels[row + cx + dx].toInt() and 0xFF).toFloat() - candMean
                val pv = patch[pRow + dx + PATCH_RADIUS] - pMean
                num += v * pv
                candSq += v * v
                pSq += pv * pv
            }
        }
        val denom = sqrt(candSq * pSq)
        if (denom < 1e-3f) return if (pNorm < 1e-3f && candSq < 1e-3f) 1f else 0f
        return (num / denom).coerceIn(-1f, 1f)
    }

    override fun close() {
        closed = true
    }

    companion object {
        const val PATCH_RADIUS = 16
        const val SEARCH_RADIUS = 64
        private const val MIN_CONFIDENCE = 0.55f
    }
}
