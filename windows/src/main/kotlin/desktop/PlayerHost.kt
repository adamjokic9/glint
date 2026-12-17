package app.adamtv.tv.player

import androidx.compose.runtime.mutableStateOf
import app.adamtv.tv.data.Prefs
import java.util.Locale
import java.util.Timer
import java.util.TimerTask
import javax.swing.SwingUtilities

private fun ui(block: () -> Unit) = SwingUtilities.invokeLater(block)

/**
 * A player built on mpv, with the few calls the shared screens make (the same names as ExoPlayer's).
 * State changes arrive on mpv's thread and are moved to the UI thread.
 */
class MpvPlayer(val light: Boolean) {
    val mpv: Mpv? = runCatching { Mpv(light, options(light)) }.getOrNull().also { if (it != null) PlayerHost.allPlayers.add(this) }
    val playing = mutableStateOf(false)
    val buffering = mutableStateOf(false)
    val error = mutableStateOf<String?>(if (mpv == null) "The video engine (libmpv) is missing. Reinstall ATV." else null)
    /** Height and frame rate once known. */
    val height = mutableStateOf(0)
    val fps = mutableStateOf(0.0)

    /** Called on the UI thread when a file ends: true = ended normally (EOF), false = failed. */
    var onEnded: (eof: Boolean, error: String?) -> Unit = { _, _ -> }
    var onReady: () -> Unit = {}
    /** Called on the UI thread after any state above changes. */
    var onChange: () -> Unit = {}

    @Volatile private var paused = false
    @Volatile private var coreIdle = true
    @Volatile private var cachePause = false
    @Volatile private var started = false
    @Volatile var url: String? = null
        private set

    init {
        mpv?.let { m ->
            m.observe("pause", MpvLib.FORMAT_FLAG)
            m.observe("core-idle", MpvLib.FORMAT_FLAG)
            m.observe("paused-for-cache", MpvLib.FORMAT_FLAG)
            m.onEvent = { id, _, data -> onEvent(id, data) }
        }
    }

    private fun onEvent(id: Int, data: com.sun.jna.Pointer?) {
        when (id) {
            MpvLib.EVENT_START_FILE -> { started = false; push() }
            MpvLib.EVENT_FILE_LOADED -> { mpv?.set("start", "none") }
            MpvLib.EVENT_PLAYBACK_RESTART -> { started = true; push(); ui { error.value = null; onReady() } }
            MpvLib.EVENT_VIDEO_RECONFIG -> readVideo()
            MpvLib.EVENT_PROPERTY_CHANGE -> {
                val name = data?.getPointer(0)?.getString(0) ?: return
                val fmt = data.getInt(8)
                val v = data.getPointer(16)
                if (fmt == MpvLib.FORMAT_FLAG && v != null) {
                    val on = v.getInt(0) != 0
                    when (name) { "pause" -> paused = on; "core-idle" -> coreIdle = on; "paused-for-cache" -> cachePause = on }
                    push()
                }
            }
            MpvLib.EVENT_END_FILE -> {
                val reason = data?.getInt(0) ?: -1
                val err = data?.getInt(4) ?: 0
                started = false; push()
                if (reason == MpvLib.END_EOF) ui { onEnded(true, null) }
                else if (reason == MpvLib.END_ERROR) {
                    val msg = describe(err)
                    ui { onEnded(false, msg) }
                }
            }
        }
    }

    private fun describe(err: Int): String {
        val s = mpv?.errorString(err).orEmpty()
        return when {
            s.contains("loading failed", true) || s.contains("unrecognized", true) ->
                "Couldn't open this stream. It may be offline, or your connection limit is reached."
            s.contains("no audio or video", true) -> "This stream has nothing playable in it."
            else -> "Playback failed ($s)."
        }
    }

    private fun push() {
        val p = started && !paused && !coreIdle
        val b = url != null && (!started || cachePause)
        ui { playing.value = p; buffering.value = b && error.value == null; onChange() }
    }

    private fun readVideo() {
        val m = mpv ?: return
        val h = m.get("height")?.toIntOrNull() ?: 0
        val f = m.double("container-fps")?.takeIf { it > 1 } ?: m.double("estimated-vf-fps") ?: 0.0
        ui { height.value = h; fps.value = f; onChange() }
    }

    fun load(url: String, startMs: Long = 0) {
        val m = mpv ?: return
        this.url = url
        started = false
        ui { error.value = null; height.value = 0; fps.value = 0.0 }
        m.set("start", if (startMs > 0) "+${startMs / 1000.0}" else "none")
        m.set("pause", "no")
        m.command("loadfile", url, "replace")
        push()
        // Live TS rarely states its frame rate at first; look again once frames are flowing.
        Timer(true).schedule(object : TimerTask() { override fun run() { if (this@MpvPlayer.url == url) readVideo() } }, 4000)
    }

    fun stop() {
        url = null
        mpv?.command("stop")
        mpv?.clearFrame()
        ui { playing.value = false; buffering.value = false; height.value = 0 }
    }

    // ExoPlayer-style calls used by the shared screens.
    val isPlaying get() = playing.value
    fun play() { mpv?.set("pause", "no") }
    fun pause() { mpv?.set("pause", "yes") }
    fun seekBack() { mpv?.command("seek", "-${Prefs.seekBack}", "relative") }
    fun seekForward() { mpv?.command("seek", "${Prefs.seekForward}", "relative") }
    var volume: Float
        get() = if (mpv?.get("mute") == "yes") 0f else 1f
        set(v) { mpv?.set("mute", if (v <= 0f) "yes" else "no") }

    val currentPosition: Long get() = ((mpv?.double("time-pos") ?: 0.0) * 1000).toLong()
    val duration: Long get() = ((mpv?.double("duration") ?: 0.0) * 1000).toLong()

    /** Next audio or subtitle track; returns a short label for the on-screen message. */
    fun cycle(type: String, label: String): String {
        val m = mpv ?: return "$label: nothing playing"
        val n = m.get("track-list/count")?.toIntOrNull() ?: 0
        data class T(val id: String, val name: String, val selected: Boolean)
        val tracks = (0 until n).mapNotNull { i ->
            if (m.get("track-list/$i/type") != type) return@mapNotNull null
            val lang = m.get("track-list/$i/lang")
            val title = m.get("track-list/$i/title")
            val name = title ?: lang?.let { Locale(it).displayLanguage.ifBlank { it } } ?: "Track ${i + 1}"
            T(m.get("track-list/$i/id") ?: return@mapNotNull null, name, m.get("track-list/$i/selected") == "yes")
        }
        if (tracks.isEmpty()) return "$label: none in this stream"
        val prop = if (type == "audio") "aid" else "sid"
        val cur = tracks.indexOfFirst { it.selected }
        val next = if (type == "sub") cur + 1 else (cur + 1) % tracks.size
        if (next >= tracks.size) { m.set(prop, "no"); return "$label: off" }
        m.set(prop, tracks[next].id)
        return "$label: ${tracks[next].name} (${next + 1}/${tracks.size})"
    }

    /** The subtitle track that's showing, e.g. "English (1/2)", "Off" or "None in this stream". */
    fun subtitleLabel(): String {
        val m = mpv ?: return "Nothing playing"
        val n = m.get("track-list/count")?.toIntOrNull() ?: 0
        val subs = (0 until n).filter { m.get("track-list/$it/type") == "sub" }
        if (subs.isEmpty()) return "None in this stream"
        val cur = subs.indexOfFirst { m.get("track-list/$it/selected") == "yes" }
        if (cur < 0) return "Off"
        val i = subs[cur]
        val name = m.get("track-list/$i/title") ?: m.get("track-list/$i/lang")?.let { Locale(it).displayLanguage.ifBlank { it } } ?: "Track ${cur + 1}"
        return "$name (${cur + 1}/${subs.size})"
    }

    fun setAspect(mode: String) {
        val m = mpv ?: return
        when (mode) {
            "fill" -> { m.set("keepaspect", "no"); m.set("panscan", "0") }
            "zoom" -> { m.set("keepaspect", "yes"); m.set("panscan", "1.0") }
            else -> { m.set("keepaspect", "yes"); m.set("panscan", "0") }
        }
    }

    fun release() { url = null; PlayerHost.allPlayers.remove(this); mpv?.destroy() }

    companion object {
        fun options(light: Boolean): Map<String, String> {
            val o = LinkedHashMap<String, String>()
            o["user-agent"] = Prefs.userAgent.ifBlank { "AdamTV/1.0" }
            o["cache-secs"] = if (light) "8" else Prefs.bufferSeconds.coerceIn(2, 60).toString()
            if (Prefs.audioLanguage.isNotBlank()) o["alang"] = Prefs.audioLanguage
            if (Prefs.subtitleLanguage.isNotBlank()) o["slang"] = Prefs.subtitleLanguage
            if (light || !Prefs.subtitlesOn) o["sid"] = "no"
            if (light) { o["vd-lavc-threads"] = "2"; o["mute"] = "yes" }
            SubtitleDelay.ms.takeIf { it != 0 }?.let { o["sub-delay"] = (it / 1000.0).toString() }
            return o
        }
    }
}

/** The app's main player: live preview, full screen and movies all play through it. */
object PlayerHost {
    private var _player: MpvPlayer? = null

    val playing = mutableStateOf(false)
    val buffering = mutableStateOf(false)
    val error = mutableStateOf<String?>(null)
    val currentUrl = mutableStateOf<String?>(null)
    /** "1080p · 50fps" once known. */
    val quality = mutableStateOf<String?>(null)

    private var isLive = false
    private var retries = 0
    private var retryTimer: Timer? = null

    fun init(@Suppress("UNUSED_PARAMETER") ctx: Any?) {}

    val player: MpvPlayer get() = _player ?: build().also { _player = it }

    private fun build(): MpvPlayer {
        val p = MpvPlayer(light = false)
        // Mirror the player's state into the app-wide state the screens read.
        p.onChange = { sync(p) }
        p.onReady = { retries = 0; sync(p) }
        p.onEnded = { eof, err ->
            if (isLive && currentUrl.value != null && retries < 5) retry()
            else if (!eof && err != null) error.value = err
        }
        return p
    }

    private fun sync(p: MpvPlayer) {
        if (_player !== p) return
        if (playing.value != p.playing.value) playing.value = p.playing.value
        if (buffering.value != p.buffering.value) buffering.value = p.buffering.value
        if (p.error.value != null && error.value == null) error.value = p.error.value
        val h = p.height.value
        val q = if (h > 0) "${h}p" + (if (p.fps.value > 0) " · ${Math.round(p.fps.value)}fps" else "") else null
        if (q != null && quality.value != q) quality.value = q
    }

    private fun retry() {
        retries++
        retryTimer?.cancel()
        retryTimer = Timer(true).apply {
            schedule(object : TimerTask() {
                override fun run() = ui {
                    val url = currentUrl.value ?: return@ui
                    if (isLive) player.load(url)
                }
            }, 1500L * retries)
        }
    }

    fun play(url: String, live: Boolean, startMs: Long = 0) {
        if (url == currentUrl.value && playing.value) return
        isLive = live; retries = 0
        retryTimer?.cancel()
        error.value = null; quality.value = null
        currentUrl.value = url
        player.load(url, startMs)
        player.error.value?.let { error.value = it }
    }

    /** ExoPlayer needed this on Fire TV; mpv carries on drawing into whichever view shows it. */
    fun restartLiveOnNewSurface() {}

    fun stop() {
        currentUrl.value = null
        retryTimer?.cancel()
        _player?.stop()
        playing.value = false
        quality.value = null
    }

    /** Settings changed (buffer, languages, user agent): rebuild on next play. */
    fun reset() {
        stop()
        _player?.release()
        _player = null
    }

    fun cycleAudio(): String = _player?.cycle("audio", "Audio") ?: "Audio: nothing playing"
    fun cycleSubtitles(): String = _player?.cycle("sub", "Subtitles") ?: "Subtitles: nothing playing"
    fun subtitleLabel(): String = _player?.subtitleLabel() ?: "Nothing playing"

    /** Every mpv playing right now (main player and multiview tiles), for settings that apply live. */
    internal val allPlayers = java.util.Collections.newSetFromMap(java.util.WeakHashMap<MpvPlayer, Boolean>())

    fun position() = _player?.currentPosition ?: 0L
    fun duration() = _player?.duration?.takeIf { it > 0 } ?: 0L
}

/** One multiview screen: its own player, muted unless it's the one you're listening to. */
class TilePlayer(val url: String) {
    val player = MpvPlayer(light = true)
    val error get() = player.error
    val buffering get() = player.buffering
    private var retries = 0
    private var timer: Timer? = null

    init {
        player.onReady = { retries = 0 }
        player.onEnded = { _, err ->
            if (retries < 4) {
                retries++
                timer = Timer(true).apply {
                    schedule(object : TimerTask() { override fun run() = ui { player.load(url) } }, 1500L * retries)
                }
            } else player.error.value = err ?: "The server refused another stream. Your account may not allow this many at once."
        }
        player.load(url)
    }

    fun setAudio(on: Boolean) { player.volume = if (on) 1f else 0f }

    fun release() { timer?.cancel(); player.release() }
}
