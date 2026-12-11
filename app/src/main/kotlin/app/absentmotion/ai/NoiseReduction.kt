package app.absentmotion.ai

import android.content.Context
import app.absentmotion.R
import app.absentmotion.audio.PcmDecoder
import app.absentmotion.audio.Resampler
import app.absentmotion.i18n.AppText
import kotlinx.coroutines.ensureActive
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

internal class KotlinDenoiser {
    // 100 Hz 1st-order high-pass + adaptive noise-floor soft spectral/envelope gate
    private val hpAlpha = exp(-2.0 * PI * 100.0 / 48000.0).toFloat()
    private var hpXPrev = 0f
    private var hpYPrev = 0f
    private var noiseFloor = 0.002f
    private var gain = 1f
    private var prevBlock: FloatArray? = null

    fun processFrame(block: FloatArray): FloatArray {
        val n = block.size
        val filtered = FloatArray(n)
        var energy = 0.0
        for (i in 0 until n) {
            val x = block[i]
            val hp = hpAlpha * (hpYPrev + x - hpXPrev)
            hpXPrev = x
            hpYPrev = hp
            filtered[i] = hp
            energy += hp * hp
        }
        val rms = sqrt(energy / max(1, n)).toFloat()
        if (rms < noiseFloor * 1.4f) {
            noiseFloor = noiseFloor * 0.92f + rms * 0.08f
        } else {
            noiseFloor = noiseFloor * 0.997f + rms * 0.003f
        }
        val floor = max(noiseFloor, 1e-4f)
        val snr = rms / floor
        val targetGain = ((snr - 1.2f) / 1.8f).coerceIn(0.06f, 1f)
        val out = prevBlock ?: FloatArray(n)
        for (i in out.indices) {
            val coeff = if (targetGain > gain) 0.05f else 0.015f
            gain += (targetGain - gain) * coeff
            out[i] *= gain
        }
        prevBlock = filtered
        return out
    }
}

internal object NoiseReduction {
    suspend fun run(context: Context, uri: String, progress: AiProgress): AiMedia {
        val token = UUID.randomUUID()
        val decoded = File(context.cacheDir, "ai-input-$token.pcm")
        val cleaned = File(context.cacheDir, "ai-clean-$token.pcm")
        val output = aiFile(context, "wav")
        var success = false
        try {
            var rate = 0
            var frames = 0L
            PcmDecoder(context, uri).use { decoder ->
                DataOutputStream(decoded.outputStream().buffered()).use { pcm ->
                    var reported = -1
                    while (true) {
                        coroutineContext.ensureActive()
                        val chunk = decoder.next() ?: break
                        if (rate == 0) rate = chunk.rate
                        check(rate > 0 && rate == chunk.rate) { AppText.get(R.string.ai_sample_rate_changed) }
                        for (i in 0 until chunk.frames) pcm.writeFloat((chunk.pcm[2 * i].toInt() + chunk.pcm[2 * i + 1].toInt()) / 65536f)
                        frames += chunk.frames
                        check(frames * 2 <= 0xFFFFFFFFL - 36) { AppText.get(R.string.ai_recording_too_large) }
                        val percent = if (decoder.durationUs > 0) ((chunk.ptsUs * 30 / decoder.durationUs).toInt()).coerceIn(0, 30) else 0
                        if (percent != reported) { progress(percent / 100f, AppText.get(R.string.ai_decoding_audio)); reported = percent }
                    }
                }
            }
            check(frames > 0 && rate > 0) { AppText.get(R.string.ai_no_samples_decoded) }
            val noiseFrames = (frames.toDouble() * 48000 / rate).roundToLong().coerceAtLeast(1)
            val denoiser = KotlinDenoiser()
            DataOutputStream(cleaned.outputStream().buffered()).use { pcm ->
                var first = true
                var written = 0L
                var reported = -1
                fun denoise(block: FloatArray) {
                    val samples = denoiser.processFrame(block)
                    if (first) { first = false; return }
                    val count = minOf(480L, noiseFrames - written).toInt()
                    for (i in 0 until count) pcm.writeFloat(samples[i])
                    written += count
                }
                resample(decoded, frames, rate, 48000, noiseFrames) { block, _, done ->
                    denoise(block)
                    val percent = (done * 60 / noiseFrames).toInt()
                    if (percent != reported) { progress(0.3f + percent / 100f, AppText.get(R.string.ai_reducing_noise)); reported = percent }
                }
                coroutineContext.ensureActive()
                denoise(FloatArray(480))
                check(written == noiseFrames)
            }
            output.outputStream().buffered().use { wav ->
                val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                header.put("RIFF".toByteArray()).putInt((36 + frames * 2).toInt()).put("WAVEfmt ".toByteArray())
                    .putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
                    .put("data".toByteArray()).putInt((frames * 2).toInt())
                wav.write(header.array())
                val bytes = ByteBuffer.allocate(960).order(ByteOrder.LITTLE_ENDIAN)
                var reported = -1
                resample(cleaned, noiseFrames, 48000, rate, frames) { block, count, done ->
                    bytes.clear()
                    for (i in 0 until count) bytes.putShort((block[i] * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
                    wav.write(bytes.array(), 0, count * 2)
                    val percent = (done * 10 / frames).toInt()
                    if (percent != reported) { progress(0.9f + percent / 100f, AppText.get(R.string.ai_saving_cleaned_audio)); reported = percent }
                }
            }
            coroutineContext.ensureActive()
            return aiMedia(context, output, "audio/wav", mapOf("duration" to "${frames * 1_000_000 / rate}"))
                .also { success = true }
        } finally {
            decoded.delete(); cleaned.delete()
            if (!success) output.delete()
        }
    }

    private suspend fun resample(file: File, frames: Long, sourceRate: Int, targetRate: Int, outputFrames: Long,
                                 consume: suspend (FloatArray, Int, Long) -> Unit) {
        RandomAccessFile(file, "r").use { input ->
            val taps = Resampler.TAPS
            val windowFrames = 4096 + taps * 2
            val window = FloatArray(windowFrames * 2)
            val bytes = ByteArray(windowFrames * 4)
            val pair = FloatArray(2)
            val scratch = FloatArray(taps * 2)
            val block = FloatArray(480)
            val step = sourceRate.toDouble() / targetRate
            var base = Long.MIN_VALUE
            var done = 0L
            while (done < outputFrames) {
                coroutineContext.ensureActive()
                block.fill(0f)
                val count = minOf(480L, outputFrames - done).toInt()
                for (i in 0 until count) {
                    val position = ((done + i) * step).coerceAtMost((frames - 1).toDouble())
                    val index = position.toLong()
                    val nextBase = index / 4096 * 4096 - taps
                    if (base != nextBase) {
                        base = nextBase
                        val first = base.coerceAtLeast(0)
                        val end = minOf(frames, base + windowFrames)
                        val valid = (end - first).toInt()
                        input.seek(first * 4)
                        input.readFully(bytes, 0, valid * 4)
                        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN).asFloatBuffer()
                        for (j in 0 until windowFrames) {
                            val sample = buffer.get(((base + j).coerceIn(0, frames - 1) - first).toInt())
                            window[2 * j] = sample; window[2 * j + 1] = sample
                        }
                    }
                    Resampler.sample(window, (index - base).toInt(), (position - index).toFloat(), Resampler.ULTRA, step, pair, scratch)
                    block[i] = pair[0]
                }
                done += count
                consume(block, count, done)
            }
        }
    }
}
