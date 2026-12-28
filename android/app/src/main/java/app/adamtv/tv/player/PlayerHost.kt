@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.adamtv.tv.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import app.adamtv.tv.data.Prefs
import app.adamtv.tv.data.XtreamApi

/**
 * One ExoPlayer for the whole app (Fire Sticks have little memory). Live TV preview, full screen
 * and movies all play through it. FFmpeg handles audio formats the device can't (AC3, DTS, MP2).
 */
object PlayerHost {
    private lateinit var appContext: Context
    private var _player: ExoPlayer? = null
    private val main = Handler(Looper.getMainLooper())

    val playing = mutableStateOf(false)
    val buffering = mutableStateOf(false)
    /** Paused by the viewer, as opposed to waiting for data. */
    val paused = mutableStateOf(false)
    val error = mutableStateOf<String?>(null)
    val videoSize = mutableStateOf(VideoSize.UNKNOWN)
    val currentUrl = mutableStateOf<String?>(null)
    /** "1080p · 50fps" once known. */
    val quality = mutableStateOf<String?>(null)

    /** Also read on the playback thread, by the loading rules. */
    @Volatile private var isLive = false
    private var retries = 0
    private var decoderRestarts = 0
    private var lastDecoderRestart = 0L
    private var vodLoad: VodLoadControl? = null

    /** Frame rate measured from frame timestamps, for streams that don't declare one (most live TS). */
    private var measuredFps = 0f
    private val frameTimes = LongArray(48)
    @Volatile private var frameCount = 0
    private val frameListener = androidx.media3.exoplayer.video.VideoFrameMetadataListener { presentationTimeUs, _, _, _ ->
        // Runs on the playback thread, once per rendered frame: only collects a few, then stops.
        if (frameCount < frameTimes.size) {
            frameTimes[frameCount++] = presentationTimeUs
            if (frameCount == frameTimes.size) {
                val rate = rateFrom(frameTimes.copyOf())
                main.post { if (rate > 0) { measuredFps = rate; updateQuality() } }
            }
        }
    }

    /** Median frame spacing, then the mean of the spacings near it (ignores jumps and drops). */
    private fun rateFrom(t: LongArray): Float {
        val d = (1 until t.size).map { t[it] - t[it - 1] }.filter { it in 4_000..100_000 }.sorted()
        if (d.size < 10) return 0f
        val med = d[d.size / 2].toDouble()
        val near = d.filter { kotlin.math.abs(it - med) < med * 0.15 }
        return (1_000_000.0 / near.average()).toFloat()
    }

    private fun resetFrameRate() { frameCount = 0; measuredFps = 0f; RefreshRate.onFrameRate(0f) }

    fun init(ctx: Context) {
        appContext = ctx.applicationContext
        kotlin.concurrent.thread(isDaemon = true) { tape.deleteLeftovers() }
    }

    val player: ExoPlayer get() = _player ?: build().also { _player = it }

    /** Its own request queue: OkHttp runs 5 at a time per server, so a stream could wait behind channel logos. */
    private val streamHttp by lazy { XtreamApi.http.newBuilder().dispatcher(okhttp3.Dispatcher()).build() }

    /** A configured ExoPlayer. [light] = small buffer, used for extra multiview screens. */
    fun newPlayer(light: Boolean = false): ExoPlayer {
        // Text renderer follows the subtitle timing setting (SubtitleDelay).
        val renderers = SubtitleDelay.renderersFactory(appContext, plainSound = light, onSoundSkipped = { if (!light) soundSkipped() }) { light || isLive }
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)
        val extractors = DefaultExtractorsFactory()
            .setTsExtractorFlags(
                DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS
            )
            .setConstantBitrateSeekingEnabled(true)
        val http = OkHttpDataSource.Factory(streamHttp)
            .setUserAgent(Prefs.userAgent.ifBlank { "AdamTV/1.0" })
        val buffer = if (light) 3_000 else Prefs.bufferSeconds.coerceIn(2, 60) * 1000
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(buffer, if (light) 8_000 else maxOf(buffer, 30_000), 1_000, 2_000)
            .build()
            // The shared player also shows movies and episodes, which load much further ahead.
            .let { if (light) it else VodLoadControl(it) { isLive }.also { v -> vodLoad = v } }
        // Multiview screens (light) can't be rewound, so they load straight from the server.
        val sources = DefaultMediaSourceFactory(
            if (light) http
            else androidx.media3.datasource.DataSource.Factory { TapeSource(http, tape, { keepsTape(it.toString()) }) { reader = it } },
            extractors)
        if (!light) sources.setLoadErrorHandlingPolicy(VodRetryPolicy({ isLive }) { currentUrl.value?.endsWith(".m3u8") == true })
        val selector = DefaultTrackSelector(appContext).apply {
            setParameters(
                buildUponParameters()
                    .setPreferredAudioLanguage(Prefs.audioLanguage.ifBlank { null })
                    .setPreferredTextLanguage(Prefs.subtitleLanguage.ifBlank { null })
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, light || !Prefs.subtitlesOn)
                    .setTunnelingEnabled(Prefs.tunneling && !light)
            )
        }
        return ExoPlayer.Builder(appContext, renderers)
            .setMediaSourceFactory(sources)
            .setLoadControl(load)
            .setTrackSelector(selector)
            .setSeekBackIncrementMs(Prefs.seekBack * 1000L)
            .setSeekForwardIncrementMs(Prefs.seekForward * 1000L)
            .build()
    }

    private fun build(): ExoPlayer {
        val p = newPlayer()
        p.setVideoFrameMetadataListener(frameListener)
        p.addAnalyticsListener(object : AnalyticsListener {
            // Some channels' feeds start over every few minutes: the clock inside the stream jumps by
            // minutes while the connection stays open. Sound and picture then no longer line up and the
            // picture hangs, so open the channel again right away.
            override fun onAudioSinkError(eventTime: AnalyticsListener.EventTime, audioSinkError: Exception) {
                val e = audioSinkError as? AudioSink.UnexpectedDiscontinuityException ?: return
                if (LiveWatch.isRestart(e.actualPresentationTimeUs - e.expectedPresentationTimeUs)) feedJumped()
            }
        })
        p.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing.value = isPlaying; if (isPlaying) retries = 0 }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { paused.value = !playWhenReady }
            override fun onPlaybackStateChanged(state: Int) {
                buffering.value = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) { error.value = null; updateQuality() }
                if (state == Player.STATE_ENDED && isLive) ended()
            }
            override fun onVideoSizeChanged(size: VideoSize) { videoSize.value = size; updateQuality() }
            override fun onPlayerError(e: PlaybackException) {
                if (isLive && retries < 5) retry()
                else if (!isLive && isDecoderFailure(e) && restartDecoder()) return
                else error.value = describe(e)
            }
        })
        return p
    }

    private fun isDecoderFailure(e: PlaybackException) =
        e.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
            e.errorCode == PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED ||
            e.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED

    /** The TV's decoder gave up mid-movie: carry on from the same place, twice a minute at most. */
    private fun restartDecoder(): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastDecoderRestart > 60_000) decoderRestarts = 0
        if (decoderRestarts >= 2) return false
        decoderRestarts++; lastDecoderRestart = now
        buffering.value = true
        main.postDelayed({ if (!isLive && currentUrl.value != null) player.prepare() }, 700)   // Fire OS restarts its media service first
        return true
    }

    fun describe(e: PlaybackException, live: Boolean = isLive) = when (e.errorCode) {
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
            // 458: the provider's code for too many devices at once.
            if ((e.cause as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)?.responseCode == 458)
                "Your account is already in use on another device. Stop it there, then try again."
            else "The server refused this stream. It may be offline, or your connection limit is reached."
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Couldn't connect to the stream."
        // An offline channel often sends a web page or nothing at all instead of video.
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ->
            if (live) "This channel isn't sending any video right now. It may be offline."
            else "This stream's format isn't supported on this device."
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> "This stream's format isn't supported on this device."
        else -> "Playback failed (${e.errorCodeName})."
    }

    private fun retry() {
        retries++
        main.postDelayed({
            val url = currentUrl.value ?: return@postDelayed
            if (!isLive) return@postDelayed
            // While behind live, a hiccup only skips a little; the channel itself is still being kept.
            if (tape.detached && !tape.failed) openTape(playMs() + 2_000) else reopenLive(url)
        }, 1500L * retries)
    }

    /**
     * Opens the live channel from scratch. The stop() matters: without it the new connection went on
     * in the old decoder and sound session, whose clocks no longer matched, and the picture hung.
     */
    private fun reopenLive(url: String) {
        backToServer()
        val p = player
        p.stop()
        p.setMediaItem(item(url, true))
        p.prepare()
        p.playWhenReady = true
        liveWatch.reopened(android.os.SystemClock.elapsedRealtime())
    }

    private fun feedJumped() {
        val url = currentUrl.value ?: return
        // From the tape, playback already stops at such places and goes on right after them.
        if (onTape) return
        if (!isLive || !liveWatch.mayReopenAfterJump(android.os.SystemClock.elapsedRealtime())) return
        android.util.Log.w("ATV", "Live feed started over, opening the channel again")
        main.removeCallbacksAndMessages(null)
        if (tape.detached && !tape.failed) openTape(tape.cutAfter(playMs()) ?: return) else reopenLive(url)
        main.postDelayed(checkLive, 2_000)
    }

    @Volatile private var skippedAt = 0L
    /**
     * A feed that jumps to before the point where the channel was opened isn't reported as a jump:
     * the player throws its sound away as too old. Playback thread, for every piece thrown away.
     */
    private fun soundSkipped() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (!isLive || now - skippedAt < 1_000) return
        skippedAt = now
        main.post { if (liveWatch.showing) feedJumped() }
    }

    private val liveWatch = LiveWatch()
    /** Looks every 2 seconds whether a live channel still shows new pictures, and opens it again if not. */
    private val checkLive = object : Runnable {
        override fun run() {
            val url = currentUrl.value ?: return
            val p = _player ?: return
            if (!isLive) return
            val frames = p.videoDecoderCounters?.let { it.ensureUpdated(); it.renderedOutputBufferCount } ?: 0
            val wanted = p.playWhenReady && error.value == null
            when (liveWatch.check(android.os.SystemClock.elapsedRealtime(), frames, wanted)) {
                LiveWatch.Action.Reopen -> {
                    android.util.Log.w("ATV", "Live picture hung, opening the channel again")
                    main.removeCallbacksAndMessages(null)
                    if (tape.detached && !tape.failed) openTape(playMs()) else reopenLive(url)
                }
                LiveWatch.Action.GiveUp -> { p.stop(); error.value = "This channel stopped sending video." }
                LiveWatch.Action.None -> {}
            }
            main.postDelayed(this, 2_000)
        }
    }

    private fun updateQuality() {
        val f = _player?.videoFormat ?: return
        if (f.height <= 0) return
        val rate = if (f.frameRate > 0) f.frameRate else measuredFps
        val fps = if (rate > 0) " · ${Math.round(rate)}fps" else ""
        quality.value = "${f.height}p$fps"
        RefreshRate.onFrameRate(rate)
    }

    fun item(url: String, live: Boolean): MediaItem {
        val b = MediaItem.Builder().setUri(url)
        if (url.endsWith(".m3u8")) b.setMimeType(MimeTypes.APPLICATION_M3U8)
        if (live) b.setLiveConfiguration(MediaItem.LiveConfiguration.Builder().setTargetOffsetMs(3000).build())
        return b.build()
    }

    fun play(url: String, live: Boolean, startMs: Long = 0) {
        if (url == currentUrl.value && _player?.isPlaying == true) return
        isLive = live; retries = 0; decoderRestarts = 0
        backToServer()
        if (url != currentUrl.value) tape.clear()
        // A retry still pending for the previous stream would restart this one a moment later.
        main.removeCallbacksAndMessages(null)
        error.value = null; quality.value = null
        resetFrameRate()
        currentUrl.value = url
        val p = player
        p.setMediaItem(item(url, live), startMs)
        p.prepare()
        p.playWhenReady = true
        liveWatch.reset(android.os.SystemClock.elapsedRealtime())
        if (live) main.postDelayed(checkLive, 2_000)
    }

    /**
     * A live stream that was already playing on another view has just moved to a new one. Restart it
     * so the decoder is rebuilt on the new surface; many Fire TV decoders freeze the picture otherwise.
     * Does nothing while a stream is still starting (that one already opens on the current surface).
     */
    fun restartLiveOnNewSurface() {
        val p = _player ?: return
        val url = currentUrl.value ?: return
        if (!isLive || p.playbackState != Player.STATE_READY) return
        if (tape.detached && !tape.failed) openTape(playMs()) else reopenLive(url)
    }

    // MARK: Pause and rewind live TV

    /** The last part of the live channel being watched. */
    private val tape by lazy {
        LiveTape(java.io.File(appContext.cacheDir, "rewind"), keepMs = { Prefs.rewindMinutes * 60_000L })
    }
    /** What the player is reading now; set on the loading thread. */
    @Volatile private var reader: LiveTape.Reader? = null
    /** Playing from the tape, not straight from the server. Still true after going back to live. */
    private var onTape = false
    /** Tape time where the current playback from the tape began. */
    private var tapeFrom = 0L
    /** How far playback normally runs behind the newest picture received: that much still counts as live. */
    private var liveLag = 0L
    /** Paused or rewound: showing something older than live. */
    val behindLive = mutableStateOf(false)
    /** Where skipping will land. Presses in quick succession add up, and then it opens once. */
    private var skipTo: Long? = null
    private val skips = Handler(Looper.getMainLooper())

    private fun keepsTape(url: String) = isLive && url == currentUrl.value && Prefs.rewindMinutes > 0 && !url.endsWith(".m3u8")

    /** The tape time on screen. */
    private fun playMs(): Long {
        val from = if (onTape) tapeFrom else reader?.fromMs ?: tape.endMs
        return (from + (_player?.currentPosition ?: 0L)).coerceIn(tape.startMs, maxOf(tape.startMs, tape.endMs))
    }

    /** Where the picture is, for the screen. All in ms of tape time. */
    data class Rewind(val start: Long, val at: Long, val live: Long) { val behind get() = maxOf(0L, live - at) }
    fun rewind(): Rewind? {
        if (!isLive || !tape.ready) return null
        val live = maxOf(tape.startMs, tape.endMs - liveLag)
        return Rewind(tape.startMs, if (behindLive.value) (skipTo ?: playMs()).coerceAtMost(live) else live, live)
    }

    /** Why this channel can't be paused or rewound right now, or null when it can. */
    private fun leaveLive(): String? {
        if (behindLive.value && tape.detached) return null
        if (!isLive || currentUrl.value == null) return "Nothing playing"
        if (Prefs.rewindMinutes <= 0) return "Live rewind is off. Turn it on in Settings, Player"
        if (currentUrl.value!!.endsWith(".m3u8")) return "Rewind needs the MPEG-TS stream format (Settings, Live TV)"
        if (error.value != null || !tape.ready || _player?.playbackState == Player.STATE_IDLE) return "Nothing to rewind yet"
        if (!onTape) liveLag = (tape.endMs - playMs()).coerceIn(0, 120_000)   // as much as the "Live TV buffer" setting and the server's head start can add up to
        if (!tape.detach()) return "Can't rewind: not enough free storage"
        behindLive.value = true
        return null
    }

    /** Pauses live TV, or carries on from there. Returns a message when it can't. */
    fun pauseLive(): String? {
        val p = _player ?: return "Nothing playing"
        if (!p.playWhenReady) { p.play(); return null }
        leaveLive()?.let { return it }
        p.pause()
        return null
    }

    /** Carries on after a pause, from where it was. */
    fun resumeLive() { if (isLive && behindLive.value) _player?.play() }

    /** Skips back (negative) or forward. Reaching the newest picture goes back to live. */
    fun skipLive(ms: Long): String? {
        if (ms > 0 && !behindLive.value) return null
        leaveLive()?.let { return it }
        val r = rewind() ?: return "Nothing to rewind yet"
        val to = r.at + ms
        skips.removeCallbacksAndMessages(null)
        if (ms > 0 && to >= r.live - 1_000) { goLive(); return null }
        skipTo = maxOf(to, r.start)
        skips.postDelayed({ skipTo?.let { openTape(it) } }, 450)
        return if (to < r.start) "That's as far back as it goes" else null
    }

    /** Back to the newest picture. */
    fun goLive() {
        val url = currentUrl.value ?: return
        if (!isLive || !behindLive.value) return
        if (tape.detached && !tape.failed) openTape(tape.endMs - maxOf(liveLag, 3_000)) else reopenLive(url)
        behindLive.value = false
        player.playWhenReady = true
    }

    private fun openTape(ms: Long) { tape.markAt(ms)?.let { openTape(it) } }
    private fun openTape(m: LiveTape.Mark) {
        skips.removeCallbacksAndMessages(null); skipTo = null
        val p = player
        onTape = true; tapeFrom = m.ms
        // As in reopenLive: a new decoder and sound session, or the clocks don't match. Stays paused if it was.
        p.stop()
        p.setMediaItem(MediaItem.fromUri(TapeSource.uri(m)))
        p.prepare()
        liveWatch.reopened(android.os.SystemClock.elapsedRealtime())
    }

    /** The next thing opened comes from the server again. */
    private fun backToServer() {
        skips.removeCallbacksAndMessages(null); skipTo = null
        tape.halt()
        reader = null; onTape = false; behindLive.value = false; liveLag = 0
    }

    /** The stream ended: a break in the tape (the feed started over, or was connected again), or the channel dropped. */
    private fun ended() {
        val next = reader?.next
        if (tape.detached && next != null) openTape(next) else retry()
    }

    fun stop() {
        currentUrl.value = null
        backToServer()
        tape.clear()
        main.removeCallbacksAndMessages(null)
        _player?.stop()
        _player?.clearMediaItems()
        playing.value = false
        quality.value = null
        frameCount = 0; measuredFps = 0f
        RefreshRate.onStopped()
    }

    /** Settings changed (buffer, languages, user agent): rebuild on next play. */
    fun reset() {
        stop()
        _player?.release()
        _player = null
    }

    /** Next audio track. Returns a short label for a toast, e.g. "Audio: English (2/3)". */
    fun cycleAudio(): String = cycle(C.TRACK_TYPE_AUDIO, "Audio")
    /** Next subtitle track, then off. Returns a short label for a toast. */
    fun cycleSubtitles(): String = cycle(C.TRACK_TYPE_TEXT, "Subtitles")

    /** The subtitle track that's showing, e.g. "English (1/2)", "Off" or "None in this stream". */
    fun subtitleLabel(): String {
        val p = _player ?: return "Nothing playing"
        val groups = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT && it.isSupported }
        if (groups.isEmpty()) return "None in this stream"
        val cur = groups.indexOfFirst { it.isSelected }
        if (cur < 0) return "Off"
        val f = groups[cur].getTrackFormat(0)
        val name = f.label ?: f.language?.let { java.util.Locale(it).displayLanguage.ifBlank { it } } ?: "Track ${cur + 1}"
        return "$name (${cur + 1}/${groups.size})"
    }

    private fun cycle(type: Int, label: String): String {
        val p = _player ?: return "$label: nothing playing"
        val groups = p.currentTracks.groups.filter { it.type == type && it.isSupported }
        if (groups.isEmpty()) return "$label: none in this stream"
        val cur = groups.indexOfFirst { it.isSelected }
        val b = p.trackSelectionParameters.buildUpon()
        val next = if (type == C.TRACK_TYPE_TEXT) cur + 1 else (cur + 1) % groups.size
        if (next >= groups.size) {
            p.trackSelectionParameters = b.setTrackTypeDisabled(type, true).build()
            return "$label: off"
        }
        val g = groups[next]
        p.trackSelectionParameters = b.setTrackTypeDisabled(type, false)
            .setOverrideForType(androidx.media3.common.TrackSelectionOverride(g.mediaTrackGroup, 0)).build()
        val f = g.getTrackFormat(0)
        val name = f.label ?: f.language?.let { java.util.Locale(it).displayLanguage.ifBlank { it } } ?: "Track ${next + 1}"
        return "$label: $name (${next + 1}/${groups.size})"
    }

    fun position() = _player?.currentPosition ?: 0L
    /** How far the movie or episode has loaded, as a position in it. */
    fun loadedTo() = _player?.bufferedPosition ?: 0L

    /** While a movie is stalled: how much of what it's waiting for has loaded, 0-99. Null otherwise. */
    fun stallPercent(): Int? {
        val wait = vodLoad?.waitMs ?: 0
        val p = _player ?: return null
        if (isLive || wait <= 0) return null
        return (p.totalBufferedDuration * 100 / wait).toInt().coerceIn(0, 99)
    }

    fun duration() = _player?.duration?.takeIf { it > 0 } ?: 0L
}
