package app.absentmotion.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

internal enum class EasingType {
    Linear,
    CubicBezier,
    Bounce,
    Elastic,
    Cyclic,
    Random,
    Step,
    ElasticStep,
}

internal data class EasingSpec(
    val type: EasingType = EasingType.Linear,
    val reversals: Int = 0,
    val params: FloatArray = FloatArray(8),
    val count: Int = 0,
)

internal object EasingEngine {
    private val kTable = intArrayOf(
        151, 160, 137, 91, 90, 15, 131, 13, 201, 95, 96, 53, 194, 233, 7, 225,
        140, 36, 103, 30, 69, 142, 8, 99, 37, 240, 21, 10, 23, 190, 6, 148,
        247, 120, 234, 75, 0, 26, 197, 62, 94, 252, 219, 203, 117, 35, 11, 32,
        57, 177, 33, 88, 237, 149, 56, 87, 174, 20, 125, 136, 171, 168, 68, 175,
        74, 165, 71, 134, 139, 48, 27, 166, 77, 146, 158, 231, 83, 111, 229, 122,
        60, 211, 133, 230, 220, 105, 92, 41, 55, 46, 245, 40, 244, 102, 143, 54,
        65, 25, 63, 161, 1, 216, 80, 73, 209, 76, 132, 187, 208, 89, 18, 169,
        200, 196, 135, 130, 116, 188, 159, 86, 164, 100, 109, 198, 173, 186, 3, 64,
        52, 217, 226, 250, 124, 123, 5, 202, 38, 147, 118, 126, 255, 82, 85, 212,
        207, 206, 59, 227, 47, 16, 58, 17, 182, 189, 28, 42, 223, 183, 170, 213,
        119, 248, 152, 2, 44, 154, 163, 70, 221, 153, 101, 155, 167, 43, 172, 9,
        129, 22, 39, 253, 19, 98, 108, 110, 79, 113, 224, 232, 178, 185, 112, 104,
        218, 246, 97, 228, 251, 34, 242, 193, 238, 210, 144, 12, 191, 179, 162, 241,
        81, 51, 145, 235, 249, 14, 239, 107, 49, 192, 214, 31, 181, 199, 106, 157,
        184, 84, 204, 176, 115, 121, 50, 45, 127, 4, 150, 254, 138, 236, 205, 93,
        222, 114, 67, 29, 24, 72, 243, 141, 128, 195, 78, 66, 215, 61, 156, 180,
    )

    private val kGrad = arrayOf(
        intArrayOf(1, 1), intArrayOf(-1, 1), intArrayOf(1, -1), intArrayOf(-1, -1),
        intArrayOf(1, 0), intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(-1, 0),
        intArrayOf(0, 1), intArrayOf(0, -1), intArrayOf(0, 1), intArrayOf(0, -1),
    )

    fun parseEasing(text: String?): EasingSpec {
        if (text.isNullOrBlank()) return EasingSpec()
        val tokens = text.trim().split(Regex("\\s+"))
        var reversals = 0
        var idx = 0
        var word = ""
        while (idx < tokens.size) {
            val w = tokens[idx++]
            if (w == "reverse") {
                if (reversals < Int.MAX_VALUE) reversals++
            } else if (w != "local") {
                word = w
                break
            }
        }
        val type = when (word) {
            "cubicBezier" -> EasingType.CubicBezier
            "bounce" -> EasingType.Bounce
            "elastic" -> EasingType.Elastic
            "cyclic" -> EasingType.Cyclic
            "random" -> EasingType.Random
            "step" -> EasingType.Step
            "elasticStep" -> EasingType.ElasticStep
            else -> EasingType.Linear
        }
        if (type == EasingType.Linear) return EasingSpec(type, reversals)
        val params = FloatArray(8)
        var count = 0
        while (count < 8 && idx < tokens.size) {
            val v = tokens[idx++].toFloatOrNull() ?: break
            params[count++] = v
        }
        return EasingSpec(type, reversals, params, count)
    }

    fun ease(text: String, us: FloatArray): FloatArray {
        val spec = parseEasing(text)
        return FloatArray(us.size) { i -> ease(spec, us[i]) }
    }

    fun ease(spec: EasingSpec, time: Float): Float {
        var u = if (time.isFinite()) time.toDouble() else if (time > 0f) 1.0 else 0.0
        val reversed = (spec.reversals and 1) != 0
        if (reversed) u = 1.0 - u
        var v = curve(spec, u)
        if (!v.isFinite()) v = u
        if (reversed) v = 1.0 - v
        return v.coerceIn(-Float.MAX_VALUE.toDouble(), Float.MAX_VALUE.toDouble()).toFloat()
    }

    private fun curve(e: EasingSpec, u: Double): Double {
        val p = e.params
        return when (e.type) {
            EasingType.CubicBezier -> cubicBezier(p[0].toDouble(), p[1].toDouble(), p[2].toDouble(), p[3].toDouble(), u)
            EasingType.Bounce -> bounce(p[0].toDouble(), p[1].toDouble(), u)
            EasingType.Elastic -> elastic(p[0].toDouble(), p[2].toDouble(), p[3].toDouble(), u)
            EasingType.Cyclic -> cyclic(p[0].toDouble(), p[1].toDouble(), p[2].toDouble(), p[3].toDouble(), u)
            EasingType.Random -> random(e, u)
            EasingType.Step -> step(p[0].toDouble(), p[1].toDouble(), u)
            EasingType.ElasticStep -> elasticStep(p[0].toDouble(), p[1].toDouble(), u)
            EasingType.Linear -> u
        }
    }

    private fun bezierAt(a: Double, b: Double, s: Double): Double {
        val c1 = 3.0 * a
        val c2 = 3.0 * (b - a) - c1
        val c3 = 1.0 - c1 - c2
        return ((c3 * s + c2) * s + c1) * s
    }

    private fun bezierSlope(a: Double, b: Double, s: Double): Double {
        val c1 = 3.0 * a
        val c2 = 3.0 * (b - a) - c1
        val c3 = 1.0 - c1 - c2
        return (3.0 * c3 * s + 2.0 * c2) * s + c1
    }

    private fun cubicBezier(x1In: Double, y1: Double, x2In: Double, y2: Double, u: Double): Double {
        val x1 = x1In.coerceIn(0.0, 1.0)
        val x2 = x2In.coerceIn(0.0, 1.0)
        if (u <= 0.0) return u * (if (x1 > 0.0) y1 / x1 else if (y1 == 0.0 && x2 > 0.0) y2 / x2 else 0.0)
        if (u >= 1.0) return 1.0 + (u - 1.0) * (if (x2 < 1.0) (y2 - 1.0) / (x2 - 1.0) else if (y2 == 1.0 && x1 < 1.0) (y1 - 1.0) / (x1 - 1.0) else 0.0)
        var s = u
        var found = false
        for (i in 0 until 8) {
            val miss = bezierAt(x1, x2, s) - u
            if (abs(miss) < 1e-5) {
                found = s in 0.0..1.0
                break
            }
            val slope = bezierSlope(x1, x2, s)
            if (abs(slope) < 1e-6) break
            s -= miss / slope
        }
        if (!found) {
            var lo = 0.0
            var hi = 1.0
            for (i in 0 until 60) {
                s = (lo + hi) * 0.5
                if (bezierAt(x1, x2, s) < u) lo = s else hi = s
            }
        }
        return bezierAt(y1, y2, s)
    }

    private fun bounce(L: Double, b: Double, u: Double): Double {
        if (!(L > 0.0)) return u
        val drop = L * 0.5
        if (u < drop) return (u / drop) * (u / drop)
        var start = drop
        var length = L * b
        var height = b
        for (i in 0 until 10000) {
            if (height < 0.0055 || start + length > 1.0) break
            if (u < start + length) return 1.0 - 4.0 * height * (u - start) * (start + length - u) / (length * length)
            start += length
            length *= b
            height *= b
        }
        return 1.0
    }

    private fun elastic(a: Double, c: Double, d: Double, u: Double): Double {
        if (!(a > 0.0)) return u
        val power = 1.0 + 15.0 * c * c
        fun ring(t: Double): Double = 1.0 - d * abs(1.0 - t).pow(power) * cos(PI * t / a)
        val x = u / a
        if (x >= 1.0) return ring(u)
        val fade = x * x * x
        return fade * ring(u) + (1.0 - fade) * ring(a) * (1.0 - cos(PI * x)) * 0.5
    }

    private fun cyclic(a: Double, b: Double, c: Double, d: Double, u: Double): Double {
        if (!(a > 0.0)) return u
        var phase = u / a
        phase -= floor(phase)
        val s = if (phase < c) phase / c else (1.0 - phase) / (1.0 - c)
        val wave = (1.0 - b) * (1.0 - cos(PI * s)) * 0.5 + b * s
        return d * u + (1.0 - d * u) * wave
    }

    private fun random(e: EasingSpec, uIn: Double): Double {
        val u = uIn.coerceIn(0.0, 1.0)
        val p = e.params
        val frequency = p[0].toDouble()
        val magnitude = p[1].toDouble()
        val seed = p[2].toDouble()
        val attenuation = if (e.count > 3) p[3].toDouble() else 0.5
        val warp = if (e.count > 4) p[4].toDouble() else 0.5
        val tilt = if (e.count > 5) p[5].toDouble() else 0.0
        val k = 1.0 + 10.0 * abs(warp - 0.5)
        val line = if (warp < 0.5) u.pow(k) else 1.0 - (1.0 - u).pow(k)
        val trend = line + tilt * (1.0 - 2.0 * line)
        val ends = 1.0 - abs(1.0 - 2.0 * u).pow(3.0)
        val envelope = min(1.0, 2.0 - 2.0 * attenuation) * u + min(1.0, 2.0 * attenuation) * (1.0 - u)
        val noise = simplexNoise2(frequency * 30.0 * u, seed * 10.0) +
            0.5 * simplexNoise2(frequency * 60.0 * u, seed * 10.0 + 23453.234534)
        return trend + magnitude * ends * envelope * envelope * noise
    }

    private fun step(L: Double, smoothing: Double, u: Double): Double {
        if (!(L > 0.0)) return u
        val stair = floor(u / L)
        val rise = smoothing * L
        val into = u - stair * L - (L - rise)
        var up = 0.0
        if (rise > 0.0 && into > 0.0) {
            val x = into / rise
            up = x * x * (3.0 - 2.0 * x)
        }
        return L * (stair + up)
    }

    private fun elasticStep(L: Double, magnitude: Double, u: Double): Double {
        if (!(L > 0.0)) return u
        val stair = floor(u / L)
        if (stair < 1.0) return 0.0
        val spring = 1.0 - magnitude * 0.5
        return L * (stair - 1.0 + elastic(0.5 - 0.45 * magnitude, spring, spring, u / L - stair))
    }

    fun simplexNoise2(x: Double, y: Double): Double {
        if (!(abs(x) < 1e9 && abs(y) < 1e9)) return 0.0
        fun perm(i: Int) = kTable[Math.floorMod(i, 255)]
        val f2 = 0.36602540378443864676
        val g2 = 0.21132486540518711775
        val skew = (x + y) * f2
        val i = floor(x + skew)
        val j = floor(y + skew)
        val unskew = (i + j) * g2
        val x0 = x - (i - unskew)
        val y0 = y - (j - unskew)
        val i1 = if (x0 > y0) 1 else 0
        val j1 = 1 - i1
        val dx = doubleArrayOf(x0, x0 - i1 + g2, x0 - 1.0 + 2.0 * g2)
        val dy = doubleArrayOf(y0, y0 - j1 + g2, y0 - 1.0 + 2.0 * g2)
        val ii = i.toInt() and 255
        val jj = j.toInt() and 255
        val grad = intArrayOf(
            perm(ii + perm(jj)) % 12,
            perm(ii + i1 + perm(jj + j1)) % 12,
            perm(ii + 1 + perm(jj + 1)) % 12,
        )
        var sum = 0.0
        for (c in 0 until 3) {
            var w = 0.5 - dx[c] * dx[c] - dy[c] * dy[c]
            if (w > 0.0) {
                w *= w
                sum += w * w * (kGrad[grad[c]][0] * dx[c] + kGrad[grad[c]][1] * dy[c])
            }
        }
        return 70.0 * sum
    }
}
