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

    init {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                buffering.value = state == Player.STATE_BUFFERING || state == Player.STATE_IDLE
                if (state == Player.STATE_READY) { error.value = null; retries = 0 }
                if (state == Player.STATE_ENDED) retry()
            }
            override fun onPlayerError(e: PlaybackException) {
                if (retries < 4) retry()
                else error.value = if (e.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)
                    "The server refused another stream. Your account may not allow this many at once."
                else PlayerHost.describe(e)
            }
        })
        player.volume = 0f
        start()
    }

    private fun start() {
        player.setMediaItem(PlayerHost.item(url, true))
        player.prepare()
        player.playWhenReady = true
    }

    private var suspended = false

    /** App went to the background: free the decoder and the connection. */
    fun suspend() { suspended = true; main.removeCallbacksAndMessages(null); player.stop() }

    /** Back in the app: play again. */
    fun resume() { if (suspended) { suspended = false; retries = 0; start() } }

    private fun retry() {
        retries++
        main.postDelayed({ start() }, 1500L * retries)
    }

    fun setAudio(on: Boolean) { player.volume = if (on) 1f else 0f }

    /** Stops right away; the heavy release happens a moment later so leaving multiview never stalls. */
    fun release() {
        main.removeCallbacksAndMessages(null)
        runCatching { player.volume = 0f; player.stop(); player.clearVideoSurface() }
        main.postDelayed({ runCatching { player.release() } }, 300)
    }
}
