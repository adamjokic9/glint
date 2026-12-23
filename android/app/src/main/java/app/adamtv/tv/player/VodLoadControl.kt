@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.adamtv.tv.player

import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.common.C
import androidx.media3.datasource.HttpDataSource

/**
 * How far ahead the shared player loads. Live TV goes to [live] untouched; movies and episodes use
 * their own rules: keep downloading without a break until [bytes] of memory are full (or 5 minutes),
 * and after a stall save up more before carrying on, more again each time it happens. A file that
 * arrives slower than it plays then pauses rarely, instead of every few seconds.
 *
 * Both sides have their own memory pool, so neither affects the other.
 */
class VodLoadControl(
    private val live: LoadControl,
    bytes: Int = targetBytes(Runtime.getRuntime().maxMemory()),
    private val isLive: () -> Boolean,
) : LoadControl {
    private val vod = DefaultLoadControl.Builder()
        .setBufferDurationsMs(MAX_AHEAD_MS, MAX_AHEAD_MS, START_MS, STALL_MS[0])
        .setTargetBufferBytes(bytes)
        .setBackBuffer(BACK_MS, true)   // skipping back keeps everything that's loaded
        .build()
    private var stalls = 0
    private var inStall = false

    /** What has to be loaded before a stalled movie carries on; 0 when it isn't stalled. */
    @Volatile var waitMs = 0
        private set

    private val active: LoadControl get() = if (isLive()) live else vod

    override fun onPrepared(playerId: PlayerId) {
        live.onPrepared(playerId); vod.onPrepared(playerId)
        stalls = 0; endStall()
    }

    override fun onTracksSelected(parameters: LoadControl.Parameters, trackGroups: TrackGroupArray, trackSelections: Array<out ExoTrackSelection?>) =
        active.onTracksSelected(parameters, trackGroups, trackSelections)

    override fun onStopped(playerId: PlayerId) { live.onStopped(playerId); vod.onStopped(playerId); endStall() }
    override fun onReleased(playerId: PlayerId) { live.onReleased(playerId); vod.onReleased(playerId) }
    override fun getAllocator(): Allocator = active.allocator
    override fun getBackBufferDurationUs(playerId: PlayerId) = active.getBackBufferDurationUs(playerId)
    override fun retainBackBufferFromKeyframe(playerId: PlayerId) = active.retainBackBufferFromKeyframe(playerId)
    override fun shouldContinueLoading(parameters: LoadControl.Parameters) = active.shouldContinueLoading(parameters)

    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
        if (isLive()) return live.shouldStartPlayback(parameters)
        // Starting or seeking: begin quickly.
        if (!parameters.rebuffering) { endStall(); return vod.shouldStartPlayback(parameters) }
        if (!inStall) {
            inStall = true
            waitMs = STALL_MS[minOf(stalls++, STALL_MS.size - 1)]
        }
        // [vod] also says yes once memory is full, so a huge file can't wait forever.
        val ready = vod.shouldStartPlayback(parameters) &&
            (parameters.bufferedDurationUs >= waitMs * 1000L || !vod.shouldContinueLoading(parameters))
        if (ready) endStall()
        return ready
    }

    private fun endStall() { inStall = false; waitMs = 0 }

    companion object {
        const val MAX_AHEAD_MS = 300_000
        const val START_MS = 2_500
        const val BACK_MS = 35_000   // the longest "Skip back" setting, and a little
        /** Saved up after the first stall, the second, and every one after that. */
        val STALL_MS = intArrayOf(8_000, 15_000, 30_000)

        /** Two fifths of the memory Android gives the app: about 200 MB on a 512 MB limit. */
        fun targetBytes(maxMemory: Long): Int = (maxMemory * 2 / 5).coerceIn(64L shl 20, 200L shl 20).toInt()
    }
}

/**
 * Movies and episodes try longer to pick up a dropped download (Wi-Fi blip, provider hiccup), which
 * often passes unseen while there's video loaded ahead. Live TV keeps the player's normal rules, except
 * that a channel which was already playing and dropped is opened from scratch (PlayerHost.retry):
 * joined on by the player itself, the new connection's clock doesn't match and the picture can hang.
 */
class VodRetryPolicy(private val isLive: () -> Boolean, private val isPlaylist: () -> Boolean = { false }) : DefaultLoadErrorHandlingPolicy() {
    override fun getMinimumLoadableRetryCount(dataType: Int) =
        if (isLive()) super.getMinimumLoadableRetryCount(dataType) else 6

    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
        if (isLive() && !isPlaylist() && info.loadEventInfo.bytesLoaded > 0) C.TIME_UNSET
        // The server answered with an error: a few tries are enough to know.
        else if (!isLive() && info.exception is HttpDataSource.InvalidResponseCodeException && info.errorCount > DEFAULT_MIN_LOADABLE_RETRY_COUNT)
            C.TIME_UNSET
        else super.getRetryDelayMsFor(info)
}
