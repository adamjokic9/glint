@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.adamtv.tv.player

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer

/** One multiview screen: its own player, muted unless it's the one you're listening to. */
class TilePlayer(val url: String) {
    val player: ExoPlayer = PlayerHost.newPlayer(light = true)
    val error = mutableStateOf<String?>(null)
    val buffering = mutableStateOf(true)
    private var retries = 0
    private val main = Handler(Looper.getMainLooper())

    private val opener = Runnable { open() }
    private val steady = Runnable { retries = 0 }
    /** When the server hung up lately. Kept apart from [retries]: a cut-off screen still plays its buffer, which looks steady. */
    private val hangUps = ArrayDeque<Long>()
    /** Loading with nothing arriving and no error either: open the channel again. */
    private val stalled = Runnable {
        if (retries < 4) { retries++; start() }
        else { player.stop(); error.value = "This channel isn't sending any video right now." }
    }

    init {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                buffering.value = state == Player.STATE_BUFFERING || state == Player.STATE_IDLE
                main.removeCallbacks(stalled)
                if (state == Player.STATE_BUFFERING) main.postDelayed(stalled, STALL_MS)
                // Only a while of playing counts as working: a screen that failed right after each
                // start was tried again forever.
                main.removeCallbacks(steady)
                if (state == Player.STATE_READY) { error.value = null; main.postDelayed(steady, 20_000) }
                // The server hung up. Not forever: where only one stream is allowed, two screens would keep
                // cutting each other off and neither would play properly.
                if (state == Player.STATE_ENDED) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    hangUps.addLast(now)
                    while (now - hangUps.first() > HANG_UP_MS) hangUps.removeFirst()
                    if (hangUps.size < 4 && retries < 4) retry()
                    else { main.removeCallbacks(steady); player.stop(); error.value = "Your provider keeps ending this stream. Your account may not allow this many at once." }
                }
            }
            override fun onPlayerError(e: PlaybackException) {
                main.removeCallbacks(stalled)
                if (retries < 4) retry()
                else error.value = if (e.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)
                    "The server refused another stream. Your account may not allow this many at once, or it's in use on another device."
                else PlayerHost.describe(e, live = true)
            }
        })
        player.volume = 0f
        // Not at once: the single channel that was on before Multiview is only just closing its connection.
        main.postDelayed(opener, CLOSE_MS)
    }

    /**
     * Opens the channel again, closing the old connection first. Opening the new one while the old was
     * still there counted as one device more, and providers answer that by cutting a stream off.
     */
    private fun start() {
        player.stop()
        main.removeCallbacks(opener)
        main.postDelayed(opener, REOPEN_MS)
    }

    private fun open() {
        main.removeCallbacks(stalled)
        main.postDelayed(stalled, STALL_MS)
        player.setMediaItem(PlayerHost.item(url, true))
        player.prepare()
        player.playWhenReady = true
    }

    private var suspended = false

    /** App went to the background: free the decoder and the connection. */
    fun suspend() { suspended = true; main.removeCallbacksAndMessages(null); player.stop() }

    /** Back in the app: play again. */
    fun resume() { if (suspended) { suspended = false; retries = 0; hangUps.clear(); start() } }

    private fun retry() {
        retries++
        main.postDelayed({ start() }, 1500L * retries)
    }

    /**
     * The video view was made again, so the picture moved to a new surface while playing: open the
     * channel again, because many Fire TV decoders freeze otherwise. Does nothing while it's starting.
     */
    fun onNewSurface() { if (!suspended && player.playbackState == Player.STATE_READY) start() }

    fun setAudio(on: Boolean) { player.volume = if (on) 1f else 0f }

    /** Stops right away; the heavy release happens a moment later so leaving multiview never stalls. */
    fun release() {
        main.removeCallbacksAndMessages(null)
        runCatching { player.volume = 0f; player.stop(); player.clearVideoSurface() }
        main.postDelayed({ runCatching { player.release() } }, 300)
    }

    private companion object { const val STALL_MS = 15_000L; const val CLOSE_MS = 400L; const val REOPEN_MS = 800L; const val HANG_UP_MS = 90_000L }
}
