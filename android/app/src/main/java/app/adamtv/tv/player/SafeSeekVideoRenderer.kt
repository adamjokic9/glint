@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.adamtv.tv.player

import android.content.Context
import android.os.Handler
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener

/**
 * The normal video renderer, except that skipping in a 4K (HEVC) movie with tunneled playback opens
 * a new decoder instead of emptying the running one. On the Fire TV Stick 4K, emptying it crashed
 * Fire OS's media service and stopped the movie. Live TV is left alone.
 */
class SafeSeekVideoRenderer(
    context: Context, adapters: MediaCodecAdapter.Factory, selector: MediaCodecSelector, joiningMs: Long,
    decoderFallback: Boolean, handler: Handler?, listener: VideoRendererEventListener?, maxDropped: Int,
    private val isLive: () -> Boolean,
) : MediaCodecVideoRenderer(context, adapters, selector, joiningMs, decoderFallback, handler, listener, maxDropped) {
    override fun flushOrReleaseCodec(): Boolean {
        if (isLive() || codec == null || !configuration.tunneling || codecInfo?.mimeType != MimeTypes.VIDEO_H265)
            return super.flushOrReleaseCodec()
        releaseCodec()
        return true
    }
}
