package com.wildktv.app.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.wildktv.app.data.VocalMode
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.exp

/**
 * Fallback real-time DSP vocal attenuator used ONLY when a song does not yet have
 * an AI-separated pure instrumental track (e.g., streaming online or while AI separation runs).
 * When an AI pure backing track IS available, this processor stays in ORIGINAL pass-through
 * and Media3 switches directly between the true dual audio tracks!
 */
@OptIn(UnstableApi::class)
class KtvAudioProcessor : BaseAudioProcessor() {

    @Volatile
    var vocalMode: VocalMode = VocalMode.ORIGINAL

    private var lowPassAlpha = 0.02f
    private var bassState = 0f

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount != 2) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        val sr = inputAudioFormat.sampleRate.coerceAtLeast(8000).toDouble()
        lowPassAlpha = (1.0 - exp(-2.0 * PI * 155.0 / sr)).toFloat()
        bassState = 0f
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val pos = inputBuffer.position()
        val limit = inputBuffer.limit()
        val size = limit - pos
        if (size <= 0) return

        val outputBuffer = replaceOutputBuffer(size)
        if (vocalMode == VocalMode.ORIGINAL) {
            outputBuffer.put(inputBuffer)
            outputBuffer.flip()
            return
        }

        val alpha = lowPassAlpha
        var lp = bassState
        var i = pos
        while (i + 3 < limit) {
            val left = inputBuffer.getShort(i).toFloat()
            val right = inputBuffer.getShort(i + 2).toFloat()
            val mid = (left + right) * 0.5f
            val side = (left - right) * 0.5f
            lp += alpha * (mid - lp)
            val sideBoost = side * 1.45f
            val outL = lp * 0.95f + sideBoost
            val outR = lp * 0.95f - sideBoost

            outputBuffer.putShort(outL.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
            outputBuffer.putShort(outR.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
            i += 4
        }

        bassState = lp
        inputBuffer.position(limit)
        outputBuffer.flip()
    }

    override fun onFlush() {
        bassState = 0f
    }

    override fun onReset() {
        bassState = 0f
    }
}
