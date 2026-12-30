package io.pocketosc.extension.wetype

import kotlin.math.*

/** Streaming 25 ms windows, 10 ms hop, 39 triangular bands plus log energy and a sliding mean. */
internal class MandarinFeatures : AutoCloseable {
    private val samples = DoubleArray(400)
    private var buffered = 0
    private val real = DoubleArray(512)
    private val imaginary = DoubleArray(512)
    private val mean = DoubleArray(40)
    private val history = Array(50) { DoubleArray(40) }
    private val data = FloatArray(1600 * 40)
    var frames = 0
        private set

    fun append(pcm: ByteArray) {
        require(pcm.size in 2..640 && pcm.size % 2 == 0)
        for (i in pcm.indices step 2) {
            samples[buffered++] = (pcm[i].toInt() and 255 or (pcm[i + 1].toInt() shl 8)).toDouble()
            if (buffered == samples.size) {
                analyze()
                samples.copyInto(samples, startIndex = 160)
                buffered -= 160
            }
        }
    }

    private fun analyze() {
        check(frames < 1600)
        val current = history[frames % history.size]
        for (i in current.indices) mean[i] -= current[i]
        current.fill(0.0)
        real.fill(0.0)
        imaginary.fill(0.0)
        var previous = samples.first()
        for ((i, sample) in samples.withIndex()) {
            current[39] += sample * sample
            real[permutation[i]] = (sample - 0.97 * previous) * window[i]
            previous = sample
        }
        var stride = 1
        while (stride < 512) {
            for (j in 0 until stride) {
                val angle = j * 256 / stride
                val c = cosine[angle]
                val s = sine[angle]
                for (a in j until 512 step 2 * stride) {
                    val b = a + stride
                    val re = c * real[b] - s * imaginary[b]
                    val im = c * imaginary[b] + s * real[b]
                    real[b] = real[a] - re
                    imaginary[b] = imaginary[a] - im
                    real[a] += re
                    imaginary[a] += im
                }
            }
            stride *= 2
        }
        for (bin in 1..256) {
            val power = real[bin] * real[bin] + imaginary[bin] * imaginary[bin]
            val center = mel[bin].toInt()
            val fraction = mel[bin] - center
            if (center in 1..39) current[center - 1] += power * (1 - fraction)
            if (center in 0..38) current[center] += power * fraction
        }
        val n = min(frames + 1, history.size)
        for (i in current.indices) {
            current[i] = ln(max(current[i], if (i == 39) 1e-10 else 1.0))
            mean[i] += current[i]
            data[40 * frames + i] = (current[i] - mean[i] / n).toFloat()
        }
        frames++
    }

    fun input(preview: Boolean): FloatArray {
        require(frames > 0)
        val tail = if (preview) 50 else 0
        val values = data.copyOf((frames + tail) * 40)
        // Normalized digital silence helps the CTC decoder settle the last unfinished word.
        for (frame in frames until frames + tail) for (i in 0 until 40) {
            val silence = if (i == 39) ln(1e-10) else 0.0
            values[frame * 40 + i] = (silence - mean[i] / min(frames, history.size)).toFloat()
        }
        return values
    }

    override fun close() {
        samples.fill(0.0)
        real.fill(0.0)
        imaginary.fill(0.0)
        mean.fill(0.0)
        history.forEach { it.fill(0.0) }
        data.fill(0f)
    }

    private companion object {
        val permutation = IntArray(400) { Integer.reverse(it) ushr 23 }
        val window = DoubleArray(400) { 0.54 - 0.46 * cos(2 * PI * it / 399) }
        val cosine = DoubleArray(256) { cos(-2 * PI * it / 512) }
        val sine = DoubleArray(256) { sin(-2 * PI * it / 512) }
        val mel = DoubleArray(257) { 40 * ln1p(it * 31.25 / 700) / ln1p(8000.0 / 700) }
    }
}
