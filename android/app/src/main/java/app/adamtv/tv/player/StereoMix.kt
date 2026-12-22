@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.adamtv.tv.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/**
 * Mixes surround sound down to stereo for Multiview. The Fire Stick has one direct output for
 * Dolby or more than two channels; a second screen asking for it failed. Any number of stereo
 * outputs can play at once.
 */
class StereoMix : BaseAudioProcessor() {
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT && inputAudioFormat.channelCount in 3..8)
            AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, 2, C.ENCODING_PCM_16BIT)
        else AudioProcessor.AudioFormat.NOT_SET   // already stereo or mono: pass through

    override fun queueInput(inputBuffer: ByteBuffer) {
        val n = inputAudioFormat.channelCount
        val frames = inputBuffer.remaining() / (2 * n)
        val out = replaceOutputBuffer(frames * 4)
        val left = LEFT[n]
        val right = RIGHT[n]
        repeat(frames) {
            var l = 0f
            var r = 0f
            for (c in 0 until n) {
                val s = inputBuffer.short
                l += s * left[c]
                r += s * right[c]
            }
            out.putShort(clip(l)).putShort(clip(r))
        }
        inputBuffer.position(inputBuffer.limit())
        out.flip()
    }

    private fun clip(v: Float) = (v * GAIN).roundToInt().coerceIn(-32768, 32767).toShort()

    private companion object {
        const val GAIN = 0.7f   // room for the centre and surrounds
        const val M = 0.707f

        // Android's channel order. The bass-only channel is left out, as usual in a stereo mix.
        val LEFT = arrayOf(
            floatArrayOf(), floatArrayOf(), floatArrayOf(),
            floatArrayOf(1f, 0f, M),                      // front L, front R, centre
            floatArrayOf(1f, 0f, M, 0f),                  // front L, front R, back L, back R
            floatArrayOf(1f, 0f, M, M, 0f),               // front L, front R, centre, back L, back R
            floatArrayOf(1f, 0f, M, 0f, M, 0f),           // 5.1
            floatArrayOf(1f, 0f, M, 0f, M, 0f, 0.5f),     // 6.1: back centre last
            floatArrayOf(1f, 0f, M, 0f, M, 0f, M, 0f),    // 7.1
        )
        val RIGHT = arrayOf(
            floatArrayOf(), floatArrayOf(), floatArrayOf(),
            floatArrayOf(0f, 1f, M),
            floatArrayOf(0f, 1f, 0f, M),
            floatArrayOf(0f, 1f, M, 0f, M),
            floatArrayOf(0f, 1f, M, 0f, 0f, M),
            floatArrayOf(0f, 1f, M, 0f, 0f, M, 0.5f),
            floatArrayOf(0f, 1f, M, 0f, 0f, M, 0f, M),
        )
    }
}
