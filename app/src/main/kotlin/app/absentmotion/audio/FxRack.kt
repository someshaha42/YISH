package app.absentmotion.audio

import java.io.Closeable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal interface ClipFx : Closeable {
    val latency: Int get() = 0
    fun fits(spec: FxSpec): Boolean
    fun set(values: FloatArray)
    fun process(buf: FloatArray, frames: Int)
    fun reset()
}

internal typealias FxMaker = (FxSpec, Int) -> ClipFx?

internal object NativeFx {
    const val EQ = 0
    const val LOW_PASS = 1
    const val HIGH_PASS = 2
    const val REVERB = 3
    const val ECHO = 4
    const val COMPRESSOR = 5
    const val GATE = 6
    const val LIMITER = 7
    const val MAX_BLOCK = 1024

    val available: Boolean = true

    fun chain(spec: FxSpec, rate: Int): ClipFx? {
        if (spec.kinds.isEmpty() || spec.kinds.size > 16) return null
        val chain = KotlinChain(spec.kinds.copyOf(), rate, MAX_BLOCK)
        if (!chain.valid) return null
        return chain
    }

    fun limiter(rate: Int): ClipFx? {
        val spec = FxSpec(intArrayOf(LIMITER), floatArrayOf(1f, 0f, 3f, CEILING_DB, 100f))
        return chain(spec, rate)?.also { it.set(spec.values) }
    }
}

private object DspMath {
    fun bound(v: Double, lo: Double, hi: Double, fallback: Double): Double =
        if (v.isFinite()) v.coerceIn(lo, hi) else fallback

    fun rate(sr: Double): Double = bound(sr, 8000.0, 192000.0, 48000.0)
    fun clean(v: Double): Double = if (v.isFinite() && abs(v) >= 1.0e-24) v else 0.0
    fun out(v: Double): Float = clean(v).coerceIn(-1.0e12, 1.0e12).toFloat()
    fun dbGain(db: Double): Double = 10.0.pow(db * 0.05)
    fun timePole(ms: Double, sr: Double): Double = exp(-1.0 / (ms * 0.001 * sr))
    fun rampLength(sr: Double): Int = round(sr * 0.015).toInt()
}

private class Ramp(var value: Double = 0.0) {
    var target = value
    private var step = 0.0
    private var remaining = 0

    fun reset(nextValue: Double) {
        value = nextValue
        target = nextValue
        step = 0.0
        remaining = 0
    }

    fun set(nextValue: Double, samples: Int) {
        if (samples <= 0) reset(nextValue)
        else if (nextValue != target) {
            target = nextValue
            remaining = samples
            step = (target - value) / samples
        }
    }

    fun next(): Double {
        if (remaining > 0) {
            value += step
            if (--remaining == 0) value = target
        }
        return value
    }
}

private enum class BiquadShape { Peak, LowShelf, HighShelf, LowPass, HighPass }

private class Biquad {
    private val coeffs = Array(5) { Ramp() }
    private val history = Array(2) { DoubleArray(4) }
    private var configured = false
    private var key = DoubleArray(5)

    fun set(shape: BiquadShape, sr: Double, freqIn: Double, gainIn: Double, qIn: Double, samples: Int) {
        val freq = DspMath.bound(freqIn, 20.0, min(20000.0, sr * 0.45), 1000.0)
        val gain = DspMath.bound(gainIn, -24.0, 24.0, 0.0)
        val q = DspMath.bound(qIn, 0.1, 10.0, 0.70710678)
        val nextKey = doubleArrayOf(shape.ordinal.toDouble(), sr, freq, gain, q)
        if (configured && key.contentEquals(nextKey) && samples != 0) return
        key = nextKey

        val angle = 2.0 * PI * freq / sr
        val cosine = cos(angle)
        val alpha = sin(angle) / (2.0 * q)
        val amp = 10.0.pow(gain / 40.0)
        val beta = 2.0 * sqrt(amp) * alpha

        var b0 = 1.0; var b1 = 0.0; var b2 = 0.0; var a0 = 1.0; var a1 = 0.0; var a2 = 0.0
        when (shape) {
            BiquadShape.Peak -> {
                b0 = 1.0 + alpha * amp; b1 = -2.0 * cosine; b2 = 1.0 - alpha * amp
                a0 = 1.0 + alpha / amp; a1 = b1; a2 = 1.0 - alpha / amp
            }
            BiquadShape.LowShelf -> {
                b0 = amp * ((amp + 1.0) - (amp - 1.0) * cosine + beta)
                b1 = 2.0 * amp * ((amp - 1.0) - (amp + 1.0) * cosine)
                b2 = amp * ((amp + 1.0) - (amp - 1.0) * cosine - beta)
                a0 = (amp + 1.0) + (amp - 1.0) * cosine + beta
                a1 = -2.0 * ((amp - 1.0) + (amp + 1.0) * cosine)
                a2 = (amp + 1.0) + (amp - 1.0) * cosine - beta
            }
            BiquadShape.HighShelf -> {
                b0 = amp * ((amp + 1.0) + (amp - 1.0) * cosine + beta)
                b1 = -2.0 * amp * ((amp - 1.0) + (amp + 1.0) * cosine)
                b2 = amp * ((amp + 1.0) + (amp - 1.0) * cosine - beta)
                a0 = (amp + 1.0) - (amp - 1.0) * cosine + beta
                a1 = 2.0 * ((amp - 1.0) - (amp + 1.0) * cosine)
                a2 = (amp + 1.0) - (amp - 1.0) * cosine - beta
            }
            BiquadShape.LowPass -> {
                b0 = (1.0 - cosine) * 0.5; b2 = b0; b1 = 1.0 - cosine
                a0 = 1.0 + alpha; a1 = -2.0 * cosine; a2 = 1.0 - alpha
            }
            BiquadShape.HighPass -> {
                b0 = (1.0 + cosine) * 0.5; b2 = b0; b1 = -(1.0 + cosine)
                a0 = 1.0 + alpha; a1 = -2.0 * cosine; a2 = 1.0 - alpha
            }
        }
        val values = doubleArrayOf(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        val ramp = if (configured) samples else 0
        for (i in 0 until 5) coeffs[i].set(values[i], ramp)
        configured = true
    }

    fun clear() {
        history[0].fill(0.0)
        history[1].fill(0.0)
    }

    fun tick() {
        for (c in coeffs) c.next()
    }

    fun run(input: Double, ch: Int): Double {
        val h = history[ch]
        val res = DspMath.clean(
            coeffs[0].value * input + coeffs[1].value * h[0] + coeffs[2].value * h[1] -
                coeffs[3].value * h[2] - coeffs[4].value * h[3],
        )
        h[1] = h[0]; h[0] = DspMath.clean(input)
        h[3] = h[2]; h[2] = res
        return res
    }
}

private class StereoRing {
    private var left = DoubleArray(2)
    private var right = DoubleArray(2)
    private var pos = 0

    fun prepare(frames: Int) {
        val n = max(frames, 2)
        left = DoubleArray(n)
        right = DoubleArray(n)
        pos = 0
    }

    fun clear() {
        left.fill(0.0)
        right.fill(0.0)
        pos = 0
    }

    fun write(l: Double, r: Double) {
        left[pos] = DspMath.clean(l)
        right[pos] = DspMath.clean(r)
    }

    fun read(delay: Double, ch: Int): Double {
        var idx = pos - delay
        if (idx < 0.0) idx += left.size
        val first = idx.toInt().coerceIn(0, left.size - 1)
        val second = if (first + 1 == left.size) 0 else first + 1
        val frac = idx - first
        val arr = if (ch == 0) left else right
        return arr[first] * (1.0 - frac) + arr[second] * frac
    }

    fun advance() {
        if (++pos == left.size) pos = 0
    }
}

private interface DspUnit {
    val latencyFrames: Int get() = 0
    fun prepare(sr: Double)
    fun reset()
    fun setParams(p: FloatArray, offset: Int)
    fun process(data: FloatArray, frames: Int)
}

private class EqualizerUnit : DspUnit {
    private var sr = 48000.0
    private var ramp = 0
    private val filters = Array(5) { Biquad() }
    private val p = DoubleArray(13)

    override fun prepare(sampleRate: Double) {
        sr = DspMath.rate(sampleRate)
        ramp = DspMath.rampLength(sr)
        reset()
    }

    override fun setParams(src: FloatArray, offset: Int) {
        for (i in 0 until 13) p[i] = src[offset + i].toDouble()
    }

    private fun configure(samples: Int) {
        filters[0].set(BiquadShape.LowShelf, sr, DspMath.bound(p[0], 20.0, 20000.0, 120.0), p[1], 0.70710678, samples)
        val defs = doubleArrayOf(400.0, 1500.0, 5000.0)
        for (i in 0 until 3) {
            filters[i + 1].set(
                BiquadShape.Peak, sr, DspMath.bound(p[2 + 3 * i], 20.0, 20000.0, defs[i]),
                p[3 + 3 * i], DspMath.bound(p[4 + 3 * i], 0.1, 10.0, 1.0), samples,
            )
        }
        filters[4].set(BiquadShape.HighShelf, sr, DspMath.bound(p[11], 20.0, 20000.0, 10000.0), p[12], 0.70710678, samples)
    }

    override fun reset() {
        filters.forEach { it.clear() }
        configure(0)
    }

    override fun process(data: FloatArray, frames: Int) {
        configure(ramp)
        for (f in 0 until frames) {
            for (flt in filters) flt.tick()
            for (ch in 0 until 2) {
                var v = DspMath.clean(data[2 * f + ch].toDouble())
                for (flt in filters) v = flt.run(v, ch)
                data[2 * f + ch] = DspMath.out(v)
            }
        }
    }
}

private class FilterUnit(private val lowPass: Boolean) : DspUnit {
    private var sr = 48000.0
    private var ramp = 0
    private val low = Array(2) { Biquad() }
    private val high = Array(2) { Biquad() }
    private val lowMix = Ramp()
    private val highMix = Ramp()
    private val secondMix = Ramp()
    private var cutoff = if (lowPass) 5000.0 else 200.0
    private var q = 0.70710677
    private var slope = 12

    override fun prepare(sampleRate: Double) {
        sr = DspMath.rate(sampleRate)
        ramp = DspMath.rampLength(sr)
        reset()
    }

    override fun setParams(p: FloatArray, offset: Int) {
        cutoff = p[offset].toDouble()
        q = p[offset + 1].toDouble()
        slope = if (p[offset + 2] >= 18f) 24 else 12
    }

    private fun configure(samples: Int) {
        for (f in low) f.set(BiquadShape.LowPass, sr, DspMath.bound(cutoff, 20.0, 20000.0, 18000.0), 0.0, q, samples)
        for (f in high) f.set(BiquadShape.HighPass, sr, DspMath.bound(cutoff, 20.0, 20000.0, 20.0), 0.0, q, samples)
        lowMix.set(if (lowPass) 1.0 else 0.0, samples)
        highMix.set(if (!lowPass) 1.0 else 0.0, samples)
        secondMix.set(if (slope >= 24) 1.0 else 0.0, samples)
    }

    override fun reset() {
        low.forEach { it.clear() }
        high.forEach { it.clear() }
        configure(0)
    }

    override fun process(data: FloatArray, frames: Int) {
        configure(ramp)
        for (f in 0 until frames) {
            low.forEach { it.tick() }
            high.forEach { it.tick() }
            val lm = lowMix.next()
            val hm = highMix.next()
            val sec = secondMix.next()
            for (ch in 0 until 2) {
                var v = DspMath.clean(data[2 * f + ch].toDouble())
                val h1 = high[0].run(v, ch)
                val h2 = high[1].run(h1, ch)
                v += hm * (h1 + sec * (h2 - h1) - v)
                val l1 = low[0].run(v, ch)
                val l2 = low[1].run(l1, ch)
                v += lm * (l1 + sec * (l2 - l1) - v)
                data[2 * f + ch] = DspMath.out(v)
            }
        }
    }
}

private class ReverbUnit : DspUnit {
    private class Comb(size: Int) {
        val data = DoubleArray(max(1, size))
        var pos = 0
        var low = 0.0
        fun clear() { data.fill(0.0); pos = 0; low = 0.0 }
        fun run(input: Double, feedback: Double, damping: Double): Double {
            val delayed = data[pos]
            low = DspMath.clean(delayed * (1.0 - damping) + low * damping)
            data[pos] = DspMath.clean(input + low * feedback)
            if (++pos == data.size) pos = 0
            return delayed
        }
    }

    private class Allpass(size: Int) {
        val data = DoubleArray(max(1, size))
        var pos = 0
        fun clear() { data.fill(0.0); pos = 0 }
        fun run(input: Double): Double {
            val delayed = data[pos]
            val result = DspMath.clean(delayed - input)
            data[pos] = DspMath.clean(input + delayed * 0.5)
            if (++pos == data.size) pos = 0
            return result
        }
    }

    private var sr = 48000.0
    private var ramp = 0
    private var combs = emptyArray<Array<Comb>>()
    private var allpasses = emptyArray<Array<Allpass>>()
    private val preDelay = StereoRing()
    private val controls = Array(6) { Ramp() }
    private var room = 0.5; private var damping = 0.5; private var wet = 0.3
    private var dry = 1.0; private var width = 1.0; private var preMs = 0.0

    override fun prepare(sampleRate: Double) {
        sr = DspMath.rate(sampleRate)
        ramp = DspMath.rampLength(sr)
        val combLengths = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
        val apLengths = intArrayOf(556, 441, 341, 225)
        combs = Array(2) { ch -> Array(8) { i -> Comb(round((combLengths[i] + 23.0 * ch) * sr / 44100.0).toInt()) } }
        allpasses = Array(2) { ch -> Array(4) { i -> Allpass(round((apLengths[i] + 23.0 * ch) * sr / 44100.0).toInt()) } }
        preDelay.prepare(ceil(sr * 0.2).toInt() + 2)
        reset()
    }

    override fun setParams(p: FloatArray, offset: Int) {
        room = p[offset].toDouble(); damping = p[offset + 1].toDouble(); wet = p[offset + 2].toDouble()
        dry = p[offset + 3].toDouble(); width = p[offset + 4].toDouble(); preMs = p[offset + 5].toDouble()
    }

    private fun configure(samples: Int) {
        controls[0].set(0.7 + 0.28 * DspMath.bound(room, 0.0, 1.0, 0.5), samples)
        controls[1].set(0.4 * DspMath.bound(damping, 0.0, 1.0, 0.5), samples)
        controls[2].set(DspMath.bound(wet, 0.0, 1.0, 0.3), samples)
        controls[3].set(DspMath.bound(dry, 0.0, 1.0, 1.0), samples)
        controls[4].set(DspMath.bound(width, 0.0, 1.0, 1.0), samples)
        controls[5].set(DspMath.bound(preMs, 0.0, 200.0, 0.0) * sr * 0.001, samples)
    }

    override fun reset() {
        combs.forEach { ch -> ch.forEach { it.clear() } }
        allpasses.forEach { ch -> ch.forEach { it.clear() } }
        preDelay.clear()
        configure(0)
    }

    override fun process(data: FloatArray, frames: Int) {
        configure(ramp)
        for (f in 0 until frames) {
            controls.forEach { it.next() }
            val l = DspMath.clean(data[2 * f].toDouble())
            val r = DspMath.clean(data[2 * f + 1].toDouble())
            preDelay.write((l + r) * 0.015, 0.0)
            val input = preDelay.read(controls[5].value, 0)
            preDelay.advance()
            var w0 = 0.0
            var w1 = 0.0
            for (c in combs[0]) w0 += c.run(input, controls[0].value, controls[1].value)
            for (c in combs[1]) w1 += c.run(input, controls[0].value, controls[1].value)
            for (a in allpasses[0]) w0 = a.run(w0)
            for (a in allpasses[1]) w1 = a.run(w1)
            val same = controls[2].value * (0.5 + 0.5 * controls[4].value)
            val cross = controls[2].value * (0.5 - 0.5 * controls[4].value)
            data[2 * f] = DspMath.out(l * controls[3].value + same * w0 + cross * w1)
            data[2 * f + 1] = DspMath.out(r * controls[3].value + same * w1 + cross * w0)
        }
    }
}

private class DelayUnit : DspUnit {
    private var sr = 48000.0
    private var ramp = 0
    private val buffer = StereoRing()
    private val controls = Array(6) { Ramp() }
    private val low = DoubleArray(2)
    private var cutoffKey = -1.0
    private var timeMs = 250.0; private var fb = 0.35; private var mix = 0.3
    private var pingPong = false; private var lowCut = 80.0

    override fun prepare(sampleRate: Double) {
        sr = DspMath.rate(sampleRate)
        ramp = DspMath.rampLength(sr)
        buffer.prepare(ceil(sr * 2.0).toInt() + 2)
        reset()
    }

    override fun setParams(p: FloatArray, offset: Int) {
        timeMs = p[offset].toDouble(); fb = p[offset + 1].toDouble(); mix = p[offset + 2].toDouble()
        pingPong = p[offset + 3] >= 0.5f; lowCut = p[offset + 4].toDouble()
    }

    private fun configure(samples: Int) {
        controls[0].set(DspMath.bound(timeMs, 1.0, 2000.0, 250.0) * sr * 0.001, samples)
        controls[1].set(DspMath.bound(fb, 0.0, 0.95, 0.35), samples)
        controls[2].set(DspMath.bound(mix, 0.0, 1.0, 0.3), samples)
        controls[3].set(if (pingPong) 1.0 else 0.0, samples)
        val cutoff = DspMath.bound(lowCut, 0.0, 2000.0, 80.0)
        controls[5].set(if (cutoff > 0.0) 1.0 else 0.0, samples)
        if (cutoff != cutoffKey || samples == 0) {
            cutoffKey = cutoff
            controls[4].set(1.0 - exp(-2.0 * PI * cutoff / sr), samples)
        }
    }

    override fun reset() {
        buffer.clear()
        low.fill(0.0)
        configure(0)
    }

    override fun process(data: FloatArray, frames: Int) {
        configure(ramp)
        for (f in 0 until frames) {
            controls.forEach { it.next() }
            val l = DspMath.clean(data[2 * f].toDouble())
            val r = DspMath.clean(data[2 * f + 1].toDouble())
            val dl = buffer.read(controls[0].value, 0)
            val dr = buffer.read(controls[0].value, 1)
            low[0] = DspMath.clean(low[0] + controls[4].value * (dl - low[0]))
            low[1] = DspMath.clean(low[1] + controls[4].value * (dr - low[1]))
            val fbl = dl - controls[5].value * low[0]
            val fbr = dr - controls[5].value * low[1]
            val ping = controls[3].value
            val feedback = controls[1].value
            val mx = controls[2].value
            buffer.write(
                l + ping * ((l + r) * 0.5 - l) + feedback * (fbl + ping * (fbr - fbl)),
                r * (1.0 - ping) + feedback * (fbr + ping * (fbl - fbr)),
            )
            buffer.advance()
            data[2 * f] = DspMath.out(l + mx * (dl - l))
            data[2 * f + 1] = DspMath.out(r + mx * (dr - r))
        }
    }
}

private class CompressorUnit : DspUnit {
    private var sr = 48000.0
    private var ramp = 0
    private val controls = Array(6) { Ramp() }
    private var env = 0.0
    private var thresh = -18.0; private var ratio = 4.0; private var attack = 10.0
    private var release = 100.0; private var knee = 6.0; private var makeup = 0.0
    private var attKey = -1.0; private var relKey = -1.0

    override fun prepare(sampleRate: Double) {
        sr = DspMath.rate(sampleRate)
        ramp = DspMath.rampLength(sr)
        reset()
    }

    override fun setParams(p: FloatArray, offset: Int) {
        thresh = p[offset].toDouble(); ratio = p[offset + 1].toDouble()
        attack = p[offset + 2].toDouble(); release = p[offset + 3].toDouble()
        knee = p[offset + 4].toDouble(); makeup = p[offset + 5].toDouble()
    }

    private fun configure(samples: Int) {
        controls[0].set(DspMath.bound(thresh, -80.0, 0.0, -18.0), samples)
        controls[1].set(DspMath.bound(ratio, 1.0, 20.0, 4.0), samples)
        val a = DspMath.bound(attack, 0.1, 200.0, 10.0)
        if (a != attKey || samples == 0) { attKey = a; controls[2].set(DspMath.timePole(a, sr), samples) }
        val r = DspMath.bound(release, 5.0, 2000.0, 100.0)
        if (r != relKey || samples == 0) { relKey = r; controls[3].set(DspMath.timePole(r, sr), samples) }
        controls[4].set(DspMath.bound(knee, 0.0, 24.0, 6.0), samples)
        controls[5].set(DspMath.bound(makeup, -24.0, 24.0, 0.0), samples)
    }

    override fun reset() { env = 0.0; configure(0) }

    override fun process(data: FloatArray, frames: Int) {
        configure(ramp)
        for (f in 0 until frames) {
            controls.forEach { it.next() }
            val l = DspMath.clean(data[2 * f].toDouble())
            val r = DspMath.clean(data[2 * f + 1].toDouble())
            val peak = max(abs(l), abs(r))
            val pole = if (peak > env) controls[2].value else controls[3].value
            env = DspMath.clean(peak + pole * (env - peak))
            val level = 20.0 * kotlin.math.log10(max(env, 1.0e-20))
            val over = level - controls[0].value
            val kn = controls[4].value
            val slope = 1.0 / controls[1].value - 1.0
            val reduction = when {
                over >= kn * 0.5 -> slope * over
                kn > 0.0 && over > -kn * 0.5 -> slope * (over + kn * 0.5) * (over + kn * 0.5) / (2.0 * kn)
                else -> 0.0
            }
            val gain = DspMath.dbGain(reduction + controls[5].value)
            data[2 * f] = DspMath.out(l * gain)
            data[2 * f + 1] = DspMath.out(r * gain)
        }
    }
}

private class GateUnit : DspUnit {
    private var sr = 48000.0
    private var ramp = 0
    private val controls = Array(5) { Ramp() }
    private var gain = 1.0
    private var holdLeft = 0
    private var thresh = -50.0; private var attack = 5.0; private var hold = 50.0
    private var release = 100.0; private var range = 80.0
    private var attKey = -1.0; private var relKey = -1.0

    override fun prepare(sampleRate: Double) {
        sr = DspMath.rate(sampleRate)
        ramp = DspMath.rampLength(sr)
        reset()
    }

    override fun setParams(p: FloatArray, offset: Int) {
        thresh = p[offset].toDouble(); attack = p[offset + 1].toDouble()
        hold = p[offset + 2].toDouble(); release = p[offset + 3].toDouble()
        range = p[offset + 4].toDouble()
    }

    private fun configure(samples: Int) {
        controls[0].set(DspMath.dbGain(DspMath.bound(thresh, -100.0, 0.0, -50.0)), samples)
        val a = DspMath.bound(attack, 0.1, 200.0, 5.0)
        if (a != attKey || samples == 0) { attKey = a; controls[1].set(DspMath.timePole(a, sr), samples) }
        controls[2].set(DspMath.bound(hold, 0.0, 1000.0, 50.0) * sr * 0.001, samples)
        val r = DspMath.bound(release, 5.0, 2000.0, 100.0)
        if (r != relKey || samples == 0) { relKey = r; controls[3].set(DspMath.timePole(r, sr), samples) }
        controls[4].set(DspMath.dbGain(-DspMath.bound(range, 0.0, 100.0, 80.0)), samples)
    }

    override fun reset() {
        holdLeft = 0
        configure(0)
        gain = controls[4].value
    }

    override fun process(data: FloatArray, frames: Int) {
        configure(ramp)
        for (f in 0 until frames) {
            controls.forEach { it.next() }
            val l = DspMath.clean(data[2 * f].toDouble())
            val r = DspMath.clean(data[2 * f + 1].toDouble())
            val above = max(abs(l), abs(r)) >= controls[0].value
            if (above) holdLeft = ceil(controls[2].value).toInt()
            val open = above || holdLeft > 0
            if (!above && holdLeft > 0) --holdLeft
            val target = if (open) 1.0 else controls[4].value
            val pole = if (open) controls[1].value else controls[3].value
            gain = DspMath.clean(target + pole * (gain - target))
            data[2 * f] = DspMath.out(l * gain)
            data[2 * f + 1] = DspMath.out(r * gain)
        }
    }
}

private class LimiterUnit : DspUnit {
    private var sr = 48000.0
    private var ramp = 0
    private val buffer = StereoRing()
    private val history = Array(2) { DoubleArray(4) }
    private var gains = DoubleArray(1)
    private var gainPos = 0
    private var gain = 1.0
    private var holdLeft = 0
    private var boxWidth = 1
    private var gainSum = 1.0
    private var sinceExact = 0
    private val controls = Array(3) { Ramp() }
    private var lookMs = 3.0; private var ceilingDb = -1.0; private var releaseMs = 100.0
    private var relKey = -1.0

    override val latencyFrames: Int
        get() = round(DspMath.bound(lookMs, 1.0, 5.0, 3.0) * sr * 0.001).toInt()

    override fun prepare(sampleRate: Double) {
        sr = DspMath.rate(sampleRate)
        ramp = DspMath.rampLength(sr)
        val n = ceil(sr * 0.005).toInt() + 3
        buffer.prepare(n)
        gains = DoubleArray(n) { 1.0 }
        reset()
    }

    override fun setParams(p: FloatArray, offset: Int) {
        lookMs = p[offset].toDouble()
        ceilingDb = p[offset + 1].toDouble()
        releaseMs = p[offset + 2].toDouble()
    }

    private fun configure(samples: Int) {
        controls[0].set(latencyFrames.toDouble(), samples)
        controls[1].set(DspMath.dbGain(DspMath.bound(ceilingDb, -24.0, 0.0, -1.0)), samples)
        val r = DspMath.bound(releaseMs, 5.0, 2000.0, 100.0)
        if (r != relKey || samples == 0) { relKey = r; controls[2].set(DspMath.timePole(r, sr), samples) }
    }

    override fun reset() {
        buffer.clear()
        history[0].fill(0.0); history[1].fill(0.0)
        gain = 1.0; holdLeft = 0; gains.fill(1.0); gainPos = 0
        configure(0)
        boxWidth = controls[0].value.toInt() + 1
        gainSum = boxWidth.toDouble()
        sinceExact = 0
    }

    override fun process(data: FloatArray, frames: Int) {
        configure(ramp)
        for (f in 0 until frames) {
            controls.forEach { it.next() }
            val l = DspMath.clean(data[2 * f].toDouble())
            val r = DspMath.clean(data[2 * f + 1].toDouble())
            var peak = max(abs(l), abs(r))
            for (ch in 0 until 2) {
                val h = history[ch]
                h[0] = h[1]; h[1] = h[2]; h[2] = h[3]; h[3] = if (ch == 0) l else r
                for (phase in 1 until 4) {
                    val t = phase * 0.25
                    val interp = h[1] + 0.5 * t * (h[2] - h[0] + t * (2.0 * h[0] - 5.0 * h[1] + 4.0 * h[2] - h[3] + t * (3.0 * (h[1] - h[2]) + h[3] - h[0])))
                    peak = max(peak, abs(interp))
                }
            }
            val ceil = controls[1].value
            val desired = if (peak > ceil) ceil / peak else 1.0
            if (desired <= gain) {
                gain = desired
                holdLeft = ceil(sr * 0.005).toInt() + 3
            } else if (holdLeft > 0) {
                --holdLeft
            } else {
                gain = desired + controls[2].value * (gain - desired)
            }
            val size = gains.size
            gains[gainPos] = gain
            val width = min(controls[0].value.toInt(), size - 2) + 1
            if (width != boxWidth || ++sinceExact >= width) {
                boxWidth = width; sinceExact = 0; gainSum = 0.0
                for (i in 0 until width) gainSum += gains[(gainPos + size - i) % size]
            } else {
                gainSum += gain - gains[(gainPos + size - width) % size]
            }
            if (++gainPos == size) gainPos = 0
            val smoothed = min(1.0, gainSum / width)
            buffer.write(l, r)
            val dl = buffer.read(controls[0].value, 0)
            val dr = buffer.read(controls[0].value, 1)
            buffer.advance()
            val safeCeil = ceil.toFloat().toDouble()
            data[2 * f] = DspMath.out((dl * smoothed).coerceIn(-safeCeil, safeCeil))
            data[2 * f + 1] = DspMath.out((dr * smoothed).coerceIn(-safeCeil, safeCeil))
        }
    }
}

private class KotlinChain(
    private val kinds: IntArray,
    rate: Int,
    maxBlock: Int,
) : ClipFx {
    private class Slot(val unit: DspUnit, val paramCount: Int) {
        var mix = 1.0
        var bypass = false
        val amount = Ramp(1.0)
    }

    private val sr = DspMath.rate(rate.toDouble())
    private val rampSamples = DspMath.rampLength(sr)
    private val blockLimit = maxBlock.coerceIn(1, 4096)
    private var dry = FloatArray(2 * blockLimit)
    private val slots: List<Slot>
    private var expectedValues = 0
    private var fresh = true
    val valid: Boolean

    init {
        val list = ArrayList<Slot>(kinds.size)
        var ok = true
        for (kind in kinds) {
            val count = paramCount(kind)
            val unit = when (kind) {
                NativeFx.EQ -> EqualizerUnit()
                NativeFx.LOW_PASS -> FilterUnit(true)
                NativeFx.HIGH_PASS -> FilterUnit(false)
                NativeFx.REVERB -> ReverbUnit()
                NativeFx.ECHO -> DelayUnit()
                NativeFx.COMPRESSOR -> CompressorUnit()
                NativeFx.GATE -> GateUnit()
                NativeFx.LIMITER -> LimiterUnit()
                else -> null
            }
            if (count < 0 || unit == null) {
                ok = false; break
            }
            unit.prepare(sr)
            list += Slot(unit, count)
            expectedValues += 2 + count
        }
        slots = list
        valid = ok
        if (ok) reset()
    }

    override val latency: Int get() = slots.sumOf { it.unit.latencyFrames }

    override fun fits(spec: FxSpec): Boolean = spec.kinds contentEquals kinds

    override fun set(values: FloatArray) {
        if (!valid || values.size != expectedValues) return
        var at = 0
        for (s in slots) {
            s.mix = values[at].toDouble()
            s.bypass = values[at + 1] >= 0.5f
            s.unit.setParams(values, at + 2)
            at += 2 + s.paramCount
        }
        if (fresh) reset()
    }

    override fun process(buf: FloatArray, frames: Int) {
        if (!valid || frames <= 0) return
        for (s in slots) {
            s.amount.set(if (s.bypass) 0.0 else DspMath.bound(s.mix, 0.0, 1.0, 1.0), rampSamples)
            var offset = 0
            while (offset < frames) {
                val block = min(blockLimit, frames - offset)
                val base = 2 * offset
                System.arraycopy(buf, base, dry, 0, 2 * block)
                if (offset == 0) {
                    s.unit.process(buf, frames)
                }
                for (f in 0 until block) {
                    val amount = s.amount.next()
                    val i0 = 2 * f
                    val i1 = i0 + 1
                    buf[base + i0] = DspMath.out(dry[i0] + amount * (buf[base + i0].toDouble() - dry[i0]))
                    buf[base + i1] = DspMath.out(dry[i1] + amount * (buf[base + i1].toDouble() - dry[i1]))
                }
                offset += block
            }
        }
        fresh = false
    }

    override fun reset() {
        for (s in slots) {
            s.unit.reset()
            s.amount.reset(if (s.bypass) 0.0 else DspMath.bound(s.mix, 0.0, 1.0, 1.0))
        }
        fresh = true
    }

    override fun close() {}

    companion object {
        private fun paramCount(kind: Int): Int = when (kind) {
            NativeFx.EQ -> 13
            NativeFx.LOW_PASS, NativeFx.HIGH_PASS -> 3
            NativeFx.REVERB -> 6
            NativeFx.ECHO -> 5
            NativeFx.COMPRESSOR -> 6
            NativeFx.GATE -> 5
            NativeFx.LIMITER -> 3
            else -> -1
        }
    }
}

internal const val CEILING_DB = -1f

internal class SafeLimiter(rate: Int, releaseMs: Double = 100.0) : ClipFx {
    private val ceiling = 10.0.pow(CEILING_DB / 20.0).toFloat()
    private val release = exp(-1.0 / (releaseMs * 0.001 * rate)).toFloat()
    private var gain = 1f

    var peak = 0f
        private set

    override fun fits(spec: FxSpec) = false
    override fun set(values: FloatArray) {}

    override fun process(buf: FloatArray, frames: Int) {
        var top = 0f
        for (k in 0 until frames) {
            val l = buf[2 * k]
            val r = buf[2 * k + 1]
            val p = maxOf(abs(l), abs(r))
            if (p > top) top = p
            val want = if (p > ceiling) ceiling / p else 1f
            gain = if (want < gain) want else want + (gain - want) * release
            buf[2 * k] = (l * gain).coerceIn(-ceiling, ceiling)
            buf[2 * k + 1] = (r * gain).coerceIn(-ceiling, ceiling)
        }
        peak = top
    }

    override fun reset() { gain = 1f }
    override fun close() {}
}

internal class FxRack(private val rate: Int, private val make: FxMaker = NativeFx::chain) : Closeable {
    private class Slot(val fx: ClipFx?) {
        var values: FloatArray? = null
        var tail = 0
        var quiet = 0
        var seen = 0
    }

    private val slots = HashMap<Long, Slot>()
    private var scratch = FloatArray(2 * NativeFx.MAX_BLOCK)
    private var generation = 0
    private val tailFrames = rate * TAIL_S
    private val fadeFrames = rate * FADE_S
    private val quietFrames = rate * QUIET_S

    fun target(clip: AudioClip, out: FloatArray, frames: Int): FloatArray {
        if (clip.fx == null) return out
        if (scratch.size < 2 * frames) scratch = FloatArray(2 * frames)
        java.util.Arrays.fill(scratch, 0, 2 * frames, 0f)
        return scratch
    }

    fun finish(clip: AudioClip, out: FloatArray, frames: Int, rendered: Boolean) {
        val spec = clip.fx
        var slot = slots[clip.id]
        if (slot != null && (spec == null || slot.fx?.fits(spec) == false)) {
            slot.fx?.close()
            slots.remove(clip.id)
            slot = null
        }
        if (spec == null) return
        if (slot == null) {
            if (!rendered) return
            slot = Slot(make(spec, rate)).also { slots[clip.id] = it }
        } else if (slot.tail <= 0) {
            if (!rendered) { slot.seen = generation; return }
            slot.fx?.reset()
        }
        slot.seen = generation
        val fx = slot.fx
        if (fx != null) {
            if (slot.values !== spec.values) { fx.set(spec.values); slot.values = spec.values }
            fx.process(scratch, frames)
        }
        if (rendered) {
            slot.tail = tailFrames
            slot.quiet = 0
        } else {
            val left = slot.tail
            var peak = 0f
            for (k in 0 until frames) {
                val fade = if (left - k >= fadeFrames) 1f else ((left - k).toFloat() / fadeFrames).coerceAtLeast(0f)
                scratch[2 * k] *= fade
                scratch[2 * k + 1] *= fade
                peak = maxOf(peak, abs(scratch[2 * k]), abs(scratch[2 * k + 1]))
            }
            slot.tail = left - frames
            slot.quiet = if (peak < QUIET_LEVEL) slot.quiet + frames else 0
            if (slot.quiet >= quietFrames) slot.tail = 0
        }
        for (i in 0 until 2 * frames) out[i] += scratch[i]
    }

    fun sweep() {
        val it = slots.values.iterator()
        while (it.hasNext()) {
            val slot = it.next()
            if (slot.seen != generation) { slot.fx?.close(); it.remove() }
        }
        generation++
    }

    fun reset() {
        for (slot in slots.values) {
            slot.fx?.reset()
            slot.tail = 0
            slot.quiet = 0
        }
    }

    override fun close() {
        slots.values.forEach { it.fx?.close() }
        slots.clear()
    }

    private companion object {
        const val TAIL_S = 10
        const val FADE_S = 1
        const val QUIET_S = 3
        const val QUIET_LEVEL = 1e-5f
    }
}
