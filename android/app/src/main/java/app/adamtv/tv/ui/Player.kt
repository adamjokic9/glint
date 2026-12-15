@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.adamtv.tv.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.History
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.adamtv.tv.data.Channel
import app.adamtv.tv.data.Library
import app.adamtv.tv.data.LiveStore
import app.adamtv.tv.data.Prefs
import app.adamtv.tv.player.PlayerHost
import kotlinx.coroutines.delay

/** Shows whatever PlayerHost is playing. */
@Composable
fun PlayerSurface(modifier: Modifier = Modifier, player: androidx.media3.common.Player? = null) {
    val target = player ?: PlayerHost.player
    val resize = when (Prefs.aspect) {
        "fill" -> AspectRatioFrameLayout.RESIZE_MODE_FILL
        "zoom" -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
    }
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                useController = false
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                setKeepContentOnPlayerReset(true)
                isFocusable = false
                isFocusableInTouchMode = false
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                this.player = target
            }
        },
        update = { it.resizeMode = resize; if (it.player !== target) it.player = target },
        onRelease = { it.player = null },
        modifier = modifier.background(Color.Black),
    )
}

/** Hands a stream to another installed player app (VLC, MX Player...). */
fun openExternal(ctx: Context, url: String, title: String): Boolean {
    if (Prefs.externalPlayer != "ask") return false
    val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), "video/*").putExtra("title", title)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try { ctx.startActivity(Intent.createChooser(i, "Play with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (e: Exception) { false }
}

@Composable
private fun StatusOverlay() {
    val err by PlayerHost.error
    val buf by PlayerHost.buffering
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            err != null -> T(err!!, Modifier.clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.7f)).padding(16.dp), size = 15.sp, maxLines = 3)
            buf -> T("Loading…", color = C.dim)
        }
    }
}

/**
 * Full-screen live TV. Up/Down zap, Left last channel, OK or Right shows the controls
 * (Multiview, Favorite), Menu toggles favorite, Back returns to the guide.
 */
@Composable
fun LiveFullscreen(store: LiveStore, list: List<Channel>, onMultiview: () -> Unit, onExit: () -> Unit) {
    // Drawn over video: white text whatever the theme.
    androidx.compose.runtime.CompositionLocalProvider(LocalFg provides Color.White) { LiveFullscreenBody(store, list, onMultiview, onExit) }
}

@Composable
private fun LiveFullscreenBody(store: LiveStore, list: List<Channel>, onMultiview: () -> Unit, onExit: () -> Unit) {
    val fr = remember { FocusRequester() }
    val multiFr = remember { FocusRequester() }
    var showInfo by remember { mutableStateOf(true) }
    var controls by remember { mutableStateOf(false) }
    var poke by remember { mutableLongStateOf(0L) }
    val ch = store.current.value
    // Back closes the controls if they're open, otherwise leaves full screen right away.
    BackHandler {
        if (controls) { controls = false; runCatching { fr.requestFocus() } } else onExit()
    }
    LaunchedEffect(poke, ch?.id, controls) { showInfo = true; delay(if (controls) 8000 else 4500); showInfo = false; if (controls) { controls = false; runCatching { fr.requestFocus() } } }
    LaunchedEffect(controls) { if (controls) { delay(50); runCatching { multiFr.requestFocus() } } }
    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                // Back must not count as activity, or it would keep re-showing the info bar.
                if (e.key != Key.Back && e.key != Key.Escape) poke = System.nanoTime()
                when (e.key) {
                    Key.DirectionUp, Key.ChannelUp -> { store.step(-1, list); true }
                    Key.DirectionDown, Key.ChannelDown -> { store.step(1, list); true }
                    Key.Menu -> { ch?.let { Library.toggleFavorite(it.id) }; true }
                    Key.DirectionLeft -> if (!controls) { store.lastChannel(); true } else false
                    Key.DirectionCenter, Key.Enter, Key.DirectionRight -> if (!controls) { controls = true; true } else false
                    else -> false
                }
            }
            .focusRequester(fr).focusable()
    ) {
        PlayerSurface(Modifier.fillMaxSize())
        StatusOverlay()
        if ((showInfo || controls) && ch != null) LiveInfoBar(store, ch, controls, multiFr, onMultiview)
    }
    LaunchedEffect(Unit) { delay(50); runCatching { fr.requestFocus() } }
}

@Composable
private fun LiveInfoBar(store: LiveStore, ch: Channel, controls: Boolean, multiFr: FocusRequester, onMultiview: () -> Unit) {
    val h24 = Fmt.is24()
    val epg = store.nowNext[ch.id].orEmpty()
    val q by PlayerHost.quality
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Row(
            Modifier.fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.92f))))
                .padding(start = 40.dp, end = 40.dp, top = 50.dp, bottom = 28.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(84.dp).card(radius = 14.dp), contentAlignment = Alignment.Center) {
                RemoteImage(ch.logo, Modifier.size(64.dp), sizePx = 160)
            }
            SpacerW(20.dp)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (ch.num.isNotBlank()) { T(ch.num, size = 22.sp, color = C.label, weight = FontWeight.Bold); SpacerW(10.dp) }
                    T(ch.name, size = 22.sp, weight = FontWeight.Bold)
                    if (Library.isFavorite(ch.id)) { SpacerW(8.dp); Icon(Icons.Filled.Star, tint = C.warn, size = 18.dp) }
                    if (q != null) { SpacerW(10.dp); Badge(q!!, C.cyan) }
                }
                val now = epg.firstOrNull { it.isNow() }
                val next = epg.firstOrNull { it.start >= (now?.end ?: System.currentTimeMillis()) }
                if (now != null) {
                    SpacerH(6.dp)
                    T("${Fmt.time(now.start, h24)} – ${Fmt.time(now.end, h24)}  ${now.title}", size = 16.sp)
                    SpacerH(6.dp)
                    GradientBar(now.progress(), Modifier.width(420.dp))
                }
                if (next != null) { SpacerH(6.dp); T("Next  ${Fmt.time(next.start, h24)}  ${next.title}", size = 14.sp, color = C.dim) }
                SpacerH(10.dp)
                if (controls) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Pill("Multiview", onMultiview, Modifier.focusRequester(multiFr), icon = Icons.Filled.GridView, primary = true)
                        Pill(if (Library.isFavorite(ch.id)) "Unfavorite" else "Favorite", { Library.toggleFavorite(ch.id) }, icon = Icons.Filled.Star)
                        Pill("Last channel", { store.lastChannel() }, icon = Icons.Filled.History)
                    }
                } else {
                    T("▲▼ change channel   ◀ last channel   OK or ▶ multiview and more   ☰ favorite", size = 12.sp, color = C.dim)
                }
            }
        }
    }
}

data class VodRequest(val url: String, val title: String, val resumeKey: String, val startMs: Long)

/** Movies and episodes. OK play/pause, ◀ ▶ seek, Back closes (position is saved). */
@Composable
fun VodPlayer(req: VodRequest, onClose: () -> Unit) {
    // Drawn over video: white text whatever the theme.
    androidx.compose.runtime.CompositionLocalProvider(LocalFg provides Color.White) { VodPlayerBody(req, onClose) }
}

@Composable
private fun VodPlayerBody(req: VodRequest, onClose: () -> Unit) {
    val fr = remember { FocusRequester() }
    var showUi by remember { mutableStateOf(true) }
    var poke by remember { mutableLongStateOf(0L) }
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    val playing by PlayerHost.playing
    val p = PlayerHost.player

    fun save() {
        val d = PlayerHost.duration()
        if (d > 0) Library.saveResume(req.resumeKey, PlayerHost.position(), d)
    }

    LaunchedEffect(req) { PlayerHost.play(req.url, live = false, startMs = req.startMs) }
    LaunchedEffect(Unit) {
        var n = 0
        while (true) {
            pos = PlayerHost.position(); dur = PlayerHost.duration()
            if (++n % 10 == 0) save()
            delay(500)
        }
    }
    LaunchedEffect(poke) { showUi = true; delay(4000); if (playing) showUi = false }
    DisposableEffect(Unit) { onDispose { save(); PlayerHost.stop() } }
    BackHandler { if (showUi && playing) showUi = false else { save(); onClose() } }

    Box(
        Modifier.fillMaxSize().background(Color.Black).focusRequester(fr).focusable()
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (e.key) {
                    Key.DirectionCenter, Key.Enter, Key.MediaPlayPause, Key.Spacebar -> {
                        if (p.isPlaying) p.pause() else p.play(); poke = System.nanoTime(); true
                    }
                    Key.MediaPlay -> { p.play(); poke = System.nanoTime(); true }
                    Key.MediaPause -> { p.pause(); poke = System.nanoTime(); true }
                    Key.DirectionLeft, Key.MediaRewind -> { p.seekBack(); poke = System.nanoTime(); true }
                    Key.DirectionRight, Key.MediaFastForward -> { p.seekForward(); poke = System.nanoTime(); true }
                    Key.DirectionUp, Key.DirectionDown -> { poke = System.nanoTime(); true }
                    else -> false
                }
            }
    ) {
        PlayerSurface(Modifier.fillMaxSize())
        StatusOverlay()
        if (showUi || !playing) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                Column(
                    Modifier.fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f))))
                        .padding(start = 48.dp, end = 48.dp, top = 60.dp, bottom = 30.dp)
                ) {
                    T(req.title, size = 22.sp, weight = FontWeight.Bold)
                    SpacerH(12.dp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, size = 28.dp)
                        SpacerW(14.dp)
                        T(clock(pos), size = 14.sp)
                        SpacerW(12.dp)
                        GradientBar(if (dur > 0) pos.toFloat() / dur else 0f, Modifier.weight(1f), height = 5.dp)
                        SpacerW(12.dp)
                        T(clock(dur), size = 14.sp, color = C.dim)
                    }
                    SpacerH(8.dp)
                    T("OK play/pause   ◀ ${Prefs.seekBack}s   ${Prefs.seekForward}s ▶", size = 12.sp, color = C.dim)
                }
            }
        }
    }
    LaunchedEffect(Unit) { delay(50); runCatching { fr.requestFocus() } }
}

fun clock(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}
