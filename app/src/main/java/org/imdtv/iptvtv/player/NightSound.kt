package org.imdtv.iptvtv.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Night Mode: quiet voices louder, loud bangs softer. A slow level for all the sound at once, with a loud moment caught at its first sample.
 * No Android in here, so it can be tested as it is. [channels] samples make one moment.
 */
internal class NightLevel(rate: Int, private val channels: Int) {
    private val rise = coefficient(rate, 0.008); private val fall = coefficient(rate, 0.2)
    private val turn = coefficient(rate / STEP, 0.02)
    private var power = 0.0; private var gain = 1.0; private var wanted = 1.0; private var n = 0

    /** Changes [count] samples of [s] in place. */
    fun work(s: ShortArray, count: Int) {
        var i = 0
        while (i + channels <= count) {
            var sum = 0.0; var peak = 0
            for (c in 0 until channels) { val v = s[i + c].toInt(); sum += v.toDouble() * v; peak = max(peak, abs(v)) }
            val now = sum / channels
            power += (now - power) * if (now > power) rise else fall
            if (++n == STEP) { n = 0; wanted = gainFor(power); gain += (wanted - gain) * turn }
            // Never past the loudest a sample can be: that would crackle.
            val g = if (peak * gain > TOP) { gain = min(gain, TOP / peak); TOP / peak } else gain
            for (c in 0 until channels) s[i + c] = (s[i + c] * g).toInt().toShort()
            i += channels
        }
    }
    fun reset() { power = 0.0; gain = 1.0; wanted = 1.0; n = 0 }

    companion object {
        private const val STEP = 32
        private const val TOP = 32_000.0
        private const val MIDDLE = -20.0 // dB: what is this loud stays as it is
        private const val MOST = 12.0
        private const val SILENCE = -62.0
        private fun coefficient(rate: Int, seconds: Double) = 1 - exp(-1 / (rate * seconds))

        /** How much louder a [power] (a sample's square, on average) gets: two thirds of the way to the middle, and nothing for what is nearly silence. */
        fun gainFor(power: Double): Double {
            if (power < 1) return 1.0
            val db = 10 * ln(power / (32768.0 * 32768.0)) / ln(10.0)
            val up = ((MIDDLE - db) * 2 / 3).coerceIn(-14.0, MOST) * ((db - SILENCE) / 10).coerceIn(0.0, 1.0)
            return 10.0.pow(up / 20)
        }
    }
}

/** [NightLevel] in ExoPlayer's sound. Off, it hands the sound on untouched; switching takes effect with the next bit of sound. */
@OptIn(UnstableApi::class)
internal class NightSound(private val on: () -> Boolean) : BaseAudioProcessor() {
    private var level: NightLevel? = null
    private var was = false
    private var buffer = ShortArray(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) inputAudioFormat else AudioProcessor.AudioFormat.NOT_SET // as it is

    override fun queueInput(input: ByteBuffer) {
        val size = input.remaining(); if (size == 0) return
        val out = replaceOutputBuffer(size)
        val night = on()
        if (night) {
            if (!was) level?.reset()
            val n = size / 2
            if (buffer.size < n) buffer = ShortArray(n)
            input.asShortBuffer().get(buffer, 0, n); input.position(input.limit())
            level?.work(buffer, n)
            out.asShortBuffer().put(buffer, 0, n); out.position(size)
        } else out.put(input)
        was = night
        out.flip()
    }
    override fun onFlush() { level = NightLevel(inputAudioFormat.sampleRate, inputAudioFormat.channelCount); was = false }
    override fun onReset() { level = null; buffer = ShortArray(0) }
}
