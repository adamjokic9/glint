@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.adamtv.tv.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import app.adamtv.tv.data.Prefs

/**
 * Subtitle and closed caption timing.
 *
 * Media3 has no delay setting for subtitles that come inside the stream (closed captions in live
 * TV, subtitle tracks in movies), so the text renderer is wrapped: it is told the playback position
 * shifted by the delay. A positive delay shows captions later, a negative one earlier. Showing them
 * earlier works because the stream is buffered ahead, and captions are read from that buffer.
 */
object SubtitleDelay {
    /** Steps the player's timing control moves by, in milliseconds. */
    const val STEP_MS = 250
    const val MAX_MS = 10_000

    @Volatile var delayUs: Long = Prefs.subtitleDelayMs * 1000L
        private set

    val ms: Int get() = (delayUs / 1000).toInt()

    /** Sets the delay and remembers it. Returns a short label for a toast. */
    fun set(ms: Int): String {
        val v = ms.coerceIn(-MAX_MS, MAX_MS)
        Prefs.subtitleDelayMs = v
        delayUs = v * 1000L
        return "Subtitle timing: ${label(v)}"
    }

    fun adjust(stepMs: Int) = set(ms + stepMs)

    /** "0.0 s", "+0.5 s (later)", "−1.25 s (earlier)". */
    fun label(ms: Int = this.ms): String {
        if (ms == 0) return "0.0 s"
        val s = Math.abs(ms) / 1000.0
        val num = if (ms % 100 == 0) "%.1f".format(s) else "%.2f".format(s)
        return if (ms > 0) "+$num s (later)" else "\u2212$num s (earlier)"
    }

    /** Renderers whose text renderer follows the delay, and whose video renderer skips safely in 4K movies. */
    fun renderersFactory(ctx: Context, plainSound: Boolean, onSoundSkipped: () -> Unit = {}, isLive: () -> Boolean): DefaultRenderersFactory = object : DefaultRenderersFactory(ctx) {
        /** [plainSound]: decode Dolby here and mix it to stereo instead of passing it to the TV. The stick has one
         *  output for Dolby and surround, so a Multiview screen could fail ("audio track init failed") even while muted. */
        @Suppress("DEPRECATION")
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink? =
            if (!plainSound) super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)?.let { sink ->
                object : ForwardingAudioSink(sink) {
                    // Called when sound is thrown away for being older than where playback started.
                    override fun handleDiscontinuity() { onSoundSkipped(); super.handleDiscontinuity() }
                }
            }
            else DefaultAudioSink.Builder()   // without a context: plain PCM only
                .setAudioCapabilities(AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES)
                .setAudioProcessors(arrayOf(StereoMix()))
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .build()

        override fun buildVideoRenderers(
            context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector, enableDecoderFallback: Boolean,
            eventHandler: Handler, eventListener: VideoRendererEventListener, allowedVideoJoiningTimeMs: Long, out: ArrayList<Renderer>,
        ) {
            val start = out.size
            super.buildVideoRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback, eventHandler, eventListener, allowedVideoJoiningTimeMs, out)
            for (i in start until out.size) if (out[i].javaClass == MediaCodecVideoRenderer::class.java)
                out[i] = SafeSeekVideoRenderer(context, codecAdapterFactory, mediaCodecSelector, allowedVideoJoiningTimeMs,
                    enableDecoderFallback, eventHandler, eventListener, MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY, isLive)
        }

        override fun buildTextRenderers(
            context: Context, output: TextOutput, outputLooper: Looper,
            extensionRendererMode: Int, out: ArrayList<Renderer>,
        ) {
            val start = out.size
            super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, out)
            for (i in start until out.size) out[i] = Delayed(out[i])
        }
    }

    /** Passes everything to [r], but renders at the position shifted by the delay. */
    private class Delayed(private val r: Renderer) : Renderer by r {
        override fun render(positionUs: Long, elapsedRealtimeUs: Long) =
            r.render(maxOf(0L, positionUs - delayUs), elapsedRealtimeUs)

        // Kotlin's delegation skips Java default methods, so pass these on explicitly.
        override fun getDurationToProgressUs(positionUs: Long, elapsedRealtimeUs: Long) =
            r.getDurationToProgressUs(positionUs, elapsedRealtimeUs)
        override fun setPlaybackSpeed(currentPlaybackSpeed: Float, targetPlaybackSpeed: Float) =
            r.setPlaybackSpeed(currentPlaybackSpeed, targetPlaybackSpeed)
        override fun enableMayRenderStartOfStream() = r.enableMayRenderStartOfStream()
        override fun release() = r.release()
    }
}

