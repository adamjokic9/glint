@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.adamtv.tv.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.AvTimer
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyEvent
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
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
import app.adamtv.tv.data.HistoryItem
import app.adamtv.tv.data.Library
import app.adamtv.tv.data.LiveStore
import app.adamtv.tv.data.Prefs
import app.adamtv.tv.player.PlayerHost
import kotlinx.coroutines.delay
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

/**
 * Shows whatever PlayerHost is playing. [handoff]: this view takes over a live stream that was
 * already showing on another view (preview <-> full screen). Fire TV decoders often can't move to a
 * new surface mid-stream (picture freezes, sound carries on), so the stream restarts on this one.
 */
@Composable
fun PlayerSurface(
    modifier: Modifier = Modifier,
    player: androidx.media3.common.Player? = null,
    handoff: Boolean = false,
    /** Drawn over the other videos on screen. Fixed for the life of the view. */
    overlay: Boolean = false,
) {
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
                val sv = videoSurfaceView as? android.view.SurfaceView
                if (overlay) sv?.setZOrderMediaOverlay(true)
                if (handoff) sv?.holder?.addCallback(object : android.view.SurfaceHolder.Callback {
                    override fun surfaceCreated(h: android.view.SurfaceHolder) { postDelayed({ PlayerHost.restartLiveOnNewSurface() }, 120) }
                    override fun surfaceChanged(h: android.view.SurfaceHolder, f: Int, w: Int, ht: Int) {}
                    override fun surfaceDestroyed(h: android.view.SurfaceHolder) {}
                })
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
private fun StatusOverlay(percent: Int? = null) {
    val err by PlayerHost.error
    val buf by PlayerHost.buffering
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            err != null -> T(err!!, Modifier.clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.7f)).padding(16.dp), size = 15.sp, maxLines = 3)
            buf -> T(if (percent != null) "Loading… $percent%" else "Loading…", color = C.dim)
        }
    }
}

/**
 * Full-screen live TV. ▲▼ zap, ◀ last channel, ▶ opens the channel list on the left (▲▼ browse,
 * ◀▶ switch group, OK watch), OK shows the round buttons (Channels, Audio, Subtitles, Multiview,
 * Favourite, Last channel), Menu toggles favourite, Back closes whatever is open, then leaves.
 *
 * Play/pause, rewind and fast forward on the remote pause and rewind the channel; so do the first
 * round buttons. While behind live, ◀▶ skip as in a movie.
 */
@Composable
fun LiveFullscreen(store: LiveStore, list: List<Channel>, onMultiview: () -> Unit, onExit: () -> Unit) {
    // Drawn over video: white text whatever the theme.
    FullScreenRefresh()
    androidx.compose.runtime.CompositionLocalProvider(LocalFg provides Color.White) { LiveFullscreenBody(store, list, onMultiview, onExit) }
}

private data class Group(val id: String, val name: String)

@Composable
private fun LiveFullscreenBody(store: LiveStore, list: List<Channel>, onMultiview: () -> Unit, onExit: () -> Unit) {
    val fr = remember { FocusRequester() }
    // Channels button. Focus lands here, not on Multiview, so OK never jumps straight into it. (On Pause while behind live.)
    val firstFr = remember { FocusRequester() }
    // Which end of the round buttons has focus: -1 first, 1 last, 0 neither.
    var edge by remember { mutableIntStateOf(0) }
    // The OK press that opened the buttons is still held: its repeats and release must not click the focused button.
    var swallowOk by remember { mutableStateOf(false) }
    var showInfo by remember { mutableStateOf(true) }
    var controls by remember { mutableStateOf(false) }
    var listOpen by remember { mutableStateOf(false) }
    var poke by remember { mutableLongStateOf(0L) }
    var zapList by remember { mutableStateOf(list) }
    var groupIdx by remember { mutableIntStateOf(-1) }   // -1 = the list full screen was opened from
    var cursor by remember { mutableIntStateOf(0) }
    var toast by remember { mutableStateOf<String?>(null) }
    val subs = remember { SubtitlePanelState() }
    val behind by PlayerHost.behindLive
    val paused by PlayerHost.paused
    val ch = store.current.value
    // The preview has no pause button, so nothing stays paused there.
    DisposableEffect(Unit) { onDispose { PlayerHost.resumeLive() } }
    // A playlist update can leave fewer groups than before, so never index this list directly.
    val groups = remember(store.categories.value) {
        listOf(Group(LiveStore.FAV, "Favourites"), Group(LiveStore.ALL, "All channels")) +
            store.visibleCategories().filter { !store.isLocked(it) }.map { Group(it.id, it.name) }
    }
    // Kept between key presses: working out a group goes through the whole playlist.
    val panelList = remember(groupIdx, list, groups, store.channels.value, Library.favorites.value) {
        groups.getOrNull(groupIdx)?.let { store.list(it.id, "") } ?: list
    }
    val panelName = groups.getOrNull(groupIdx)?.name ?: "Channels"

    fun openList() {
        cursor = panelList.indexOfFirst { it.id == ch?.id }.coerceAtLeast(0)
        controls = false; listOpen = true
        runCatching { fr.requestFocus() }
    }
    fun switchGroup(d: Int) {
        val n = groups.size
        groupIdx = if (groupIdx !in 0 until n) (if (d > 0) 0 else n - 1) else (groupIdx + d + n) % n
        val l = store.list(groups[groupIdx].id, "")
        cursor = l.indexOfFirst { it.id == ch?.id }.coerceAtLeast(0)
    }

    BackHandler {
        when {
            listOpen -> listOpen = false
            subs.open -> subs.close()
            controls -> { controls = false; runCatching { fr.requestFocus() } }
            else -> onExit()
        }
    }
    LaunchedEffect(poke, ch?.id, controls, listOpen, subs.open, paused) {
        showInfo = true
        if (listOpen || subs.open) return@LaunchedEffect
        delay(if (controls) 8000 else 4500); if (!paused) showInfo = false
        if (controls) { controls = false; runCatching { fr.requestFocus() } }
    }
    LaunchedEffect(controls) { if (controls) { delay(50); runCatching { firstFr.requestFocus() } } else swallowOk = false }
    LaunchedEffect(toast) { if (toast != null) { delay(2200); toast = null } }
    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .onPreviewKeyEvent { e ->
                // Back with the buttons or the channel list open closes them, handled here before
                // anything else sees the key: left to the back dispatcher it sometimes closed full
                // screen instead (Back pressed on a focused round button).
                if ((e.key == Key.Back || e.key == Key.Escape) && (controls || listOpen || subs.open)) {
                    if (e.type == KeyEventType.KeyUp) {
                        if (listOpen) listOpen = false else if (subs.open) subs.close() else controls = false
                        runCatching { fr.requestFocus() }
                    }
                    return@onPreviewKeyEvent true
                }
                val ok = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                if (!ok || !swallowOk) return@onPreviewKeyEvent false
                if (e.type == KeyEventType.KeyUp) swallowOk = false
                true
            }
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                // Back must not count as activity, or it would keep re-showing the info bar.
                if (e.key != Key.Back && e.key != Key.Escape) poke = System.nanoTime()
                when (e.key) {
                    Key.MediaPlayPause, Key.Spacebar -> { PlayerHost.pauseLive()?.let { toast = it }; return@onKeyEvent true }
                    Key.MediaPause -> { if (!paused) PlayerHost.pauseLive()?.let { toast = it }; return@onKeyEvent true }
                    Key.MediaPlay -> { PlayerHost.resumeLive(); return@onKeyEvent true }
                    Key.MediaRewind -> { PlayerHost.skipLive(-Prefs.seekBack * 1000L)?.let { toast = it }; return@onKeyEvent true }
                    Key.MediaFastForward -> { PlayerHost.skipLive(Prefs.seekForward * 1000L)?.let { toast = it }; return@onKeyEvent true }
                }
                if (subs.open) return@onKeyEvent subs.key(e.key)
                if (listOpen) return@onKeyEvent when (e.key) {
                    Key.DirectionUp -> { cursor = (cursor - 1).coerceAtLeast(0); true }
                    Key.DirectionDown -> { cursor = (cursor + 1).coerceAtMost((panelList.size - 1).coerceAtLeast(0)); true }
                    Key.DirectionLeft -> { switchGroup(-1); true }
                    Key.DirectionRight -> { switchGroup(1); true }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        panelList.getOrNull(cursor)?.let { store.play(it); zapList = panelList }
                        listOpen = false; true
                    }
                    else -> false
                }
                when (e.key) {
                    Key.DirectionUp, Key.ChannelUp -> { store.step(-1, zapList); true }
                    Key.DirectionDown, Key.ChannelDown -> { store.step(1, zapList); true }
                    Key.Menu -> { ch?.let { Library.toggleFavorite(it.id) }; true }
                    // Stop at both ends of the buttons: focus went on to the guide hidden behind the
                    // picture, and OK then changed things there.
                    Key.DirectionLeft -> when {
                        controls -> edge < 0
                        behind -> { PlayerHost.skipLive(-Prefs.seekBack * 1000L)?.let { toast = it }; true }
                        else -> { store.lastChannel(); true }
                    }
                    Key.DirectionRight -> when {
                        controls -> edge > 0
                        behind -> { PlayerHost.skipLive(Prefs.seekForward * 1000L); true }
                        else -> { openList(); true }
                    }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> if (!controls) { controls = true; swallowOk = true; true } else false
                    else -> false
                }
            }
            .focusRequester(fr).focusable()
    ) {
        PlayerSurface(Modifier.fillMaxSize(), handoff = true)
        StatusOverlay()
        if (listOpen) ChannelPanel(store, panelList, panelName, cursor)
        else if (subs.open) SubtitlePanel(subs)
        else if ((showInfo || controls) && ch != null) LiveInfoBar(store, ch, controls, firstFr, onMultiview, onEdge = { edge = it },
            onChannels = { openList() }, onToast = { toast = it },
            onSubtitleTiming = { controls = false; subs.show(atRow = 1); runCatching { fr.requestFocus() } })
        toast?.let {
            Box(Modifier.fillMaxSize().padding(top = 24.dp), contentAlignment = Alignment.TopCenter) {
                T(it, Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.7f)).padding(horizontal = 16.dp, vertical = 8.dp),
                    size = 14.sp, weight = FontWeight.SemiBold)
            }
        }
    }
    LaunchedEffect(Unit) { delay(50); runCatching { fr.requestFocus() } }
}

/** Channel list sliding in from the left over a dark fade. Moved with the remote, no focus needed. */
@Composable
private fun ChannelPanel(store: LiveStore, list: List<Channel>, name: String, cursor: Int) {
    val h24 = Fmt.is24()
    val state = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(cursor, list.size) { if (list.isNotEmpty()) state.animateScrollToItem((cursor - 3).coerceAtLeast(0)) }
    Box(
        Modifier.fillMaxSize().background(Brush.horizontalGradient(
            0f to Color(0xF2050816), 0.3f to Color(0xD9050816), 0.55f to Color.Transparent))
    ) {
        Column(Modifier.width(340.dp).fillMaxSize().padding(start = 24.dp, top = 18.dp, bottom = 14.dp)) {
            T("‹  ${name.uppercase()} · ${list.size} CHANNELS  ›", Modifier.padding(start = 8.dp), size = 10.sp,
                weight = FontWeight.Bold, color = Color.White.copy(alpha = 0.65f))
            SpacerH(8.dp)
            androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f), state = state, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                itemsIndexed(list, key = { _, c -> c.id }) { i, c ->
                    LaunchedEffect(c.id) { store.loadEpg(c) }
                    val now = nowNext(store, c.id).firstOrNull { it.isNow() }
                    val sel = i == cursor
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .then(if (sel) Modifier.background(Color(0xD90D1B3D)).border(2.dp, Color.White, RoundedCornerShape(10.dp)) else Modifier)
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(34.dp, 28.dp).clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.08f)).padding(3.dp)) {
                            RemoteImage(c.logo, Modifier.fillMaxSize(), sizePx = 100)
                        }
                        SpacerW(10.dp)
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                T(listOf(c.num, c.name).filter { it.isNotBlank() && it != "0" }.joinToString("  "), Modifier.weight(1f, fill = false), size = 13.sp, weight = FontWeight.Bold)
                                if (Library.isFavorite(c.id)) { SpacerW(5.dp); Icon(Icons.Filled.Star, tint = C.warn, size = 11.dp) }
                            }
                            if (now != null) {
                                T(now.title, size = 11.sp, color = Color.White.copy(alpha = 0.68f))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (c.id == store.current.value?.id) { T("● LIVE ", size = 9.sp, weight = FontWeight.Bold, color = Color(0xFFFF4D63)) }
                                    T("${Fmt.time(now.start, h24)} – ${Fmt.time(now.end, h24)}", size = 9.sp, color = Color.White.copy(alpha = 0.45f))
                                }
                                SpacerH(2.dp)
                                GradientBar(now.progress(), Modifier.width(150.dp), height = 2.dp)
                            }
                        }
                    }
                }
            }
            SpacerH(6.dp)
            T("▲▼ browse   ◀▶ group   OK watch   Back close", Modifier.padding(start = 8.dp), size = 10.sp, color = Color.White.copy(alpha = 0.45f))
        }
    }
}

@Composable
private fun LiveInfoBar(
    store: LiveStore, ch: Channel, controls: Boolean, firstFr: FocusRequester, onMultiview: () -> Unit,
    onEdge: (Int) -> Unit, onChannels: () -> Unit, onToast: (String) -> Unit, onSubtitleTiming: () -> Unit,
) {
    val h24 = Fmt.is24()
    val epg = nowNext(store, ch.id)
    val q by PlayerHost.quality
    val behind by PlayerHost.behindLive
    val paused by PlayerHost.paused
    var rw by remember { mutableStateOf(PlayerHost.rewind()) }
    LaunchedEffect(ch.id) { while (true) { rw = PlayerHost.rewind(); delay(250) } }
    val back = if (behind) rw?.behind ?: 0 else 0
    // What was on at the moment being watched.
    val watched = System.currentTimeMillis() - back
    val now = epg.firstOrNull { it.isNow(watched) }
    val next = epg.firstOrNull { it.start >= (now?.end ?: watched) }
    Box(Modifier.fillMaxSize()) {
        // Top right: stream quality, ping, clock.
        Row(Modifier.align(Alignment.TopEnd).padding(top = 14.dp, end = 22.dp), verticalAlignment = Alignment.CenterVertically) {
            q?.let { T(it, Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 10.dp, vertical = 4.dp), size = 11.sp) }
            store.probe(ch.id)?.let { ms ->
                SpacerW(8.dp)
                T("● ${if (ms < 0) "no reply" else "$ms ms"}", Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 8.dp, vertical = 4.dp),
                    size = 11.sp, color = pingColor(ms))
            }
            SpacerW(10.dp)
            T(Fmt.time(System.currentTimeMillis(), h24), size = 14.sp, weight = FontWeight.Bold)
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.88f))))
                .padding(start = 28.dp, end = 28.dp, top = 40.dp, bottom = 22.dp)
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                // Now playing card.
                Row(
                    Modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xB80A1026))
                        .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(14.dp))
                        .padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 8.dp).width(300.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(44.dp, 36.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.1f)).padding(4.dp)) {
                        RemoteImage(ch.logo, Modifier.fillMaxSize(), sizePx = 120)
                    }
                    SpacerW(10.dp)
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            T(listOf(ch.num, ch.name).filter { it.isNotBlank() && it != "0" }.joinToString("  "), Modifier.weight(1f, fill = false), size = 14.sp, weight = FontWeight.Bold)
                            if (Library.isFavorite(ch.id)) { SpacerW(6.dp); Icon(Icons.Filled.Star, tint = C.warn, size = 12.dp) }
                        }
                        T(now?.title ?: "Live", size = 12.sp, color = Color.White.copy(alpha = 0.75f))
                        Row {
                            LiveOrBehind(behind, paused, back, 9.sp)
                            SpacerW(6.dp)
                            T(listOfNotNull(now?.let { "${Fmt.time(it.start, h24)} – ${Fmt.time(it.end, h24)}" }, next?.let { "Next: ${it.title}" }).joinToString("  ·  "),
                                size = 9.sp, color = Color.White.copy(alpha = 0.5f))
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                if (controls) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                        // Always all there: a button that disappeared under the cursor would send it to the guide behind.
                        val startOnPause = remember { behind }
                        RoundButton("Back ${Prefs.seekBack}s", Icons.Filled.FastRewind, Modifier.onFocusChanged { onEdge(if (it.isFocused) -1 else 0) }) {
                            PlayerHost.skipLive(-Prefs.seekBack * 1000L)?.let(onToast) }
                        RoundButton(if (paused) "Play" else "Pause", if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                            if (startOnPause) Modifier.focusRequester(firstFr) else Modifier) { PlayerHost.pauseLive()?.let(onToast) }
                        RoundButton("Forward ${Prefs.seekForward}s", Icons.Filled.FastForward) {
                            if (behind) PlayerHost.skipLive(Prefs.seekForward * 1000L) else onToast("Already live") }
                        RoundButton("Go to live", Icons.Filled.LiveTv) { if (behind) PlayerHost.goLive() else onToast("Already live") }
                        SpacerW(4.dp)
                        RoundButton("Channels", Icons.AutoMirrored.Filled.List, if (startOnPause) Modifier else Modifier.focusRequester(firstFr)) { onChannels() }
                        RoundButton("Audio", Icons.Filled.Headphones) { onToast(PlayerHost.cycleAudio()) }
                        RoundButton("Subtitles", Icons.Filled.ClosedCaption) { onToast(PlayerHost.cycleSubtitles()) }
                        RoundButton("Subtitle timing", Icons.Filled.AvTimer) { onSubtitleTiming() }
                        RoundButton("Multiview", Icons.Filled.GridView, onClick = onMultiview)
                        RoundButton(if (Library.isFavorite(ch.id)) "Unfavourite" else "Favourite", Icons.Filled.Star) { Library.toggleFavorite(ch.id) }
                        RoundButton("Last channel", Icons.Filled.History, Modifier.onFocusChanged { onEdge(if (it.isFocused) 1 else 0) }) { store.lastChannel() }
                    }
                } else {
                    T(if (behind) "◀ ${Prefs.seekBack}s   ${Prefs.seekForward}s ▶   OK buttons   ▲▼ zap" else "OK buttons   ▶ channel list   ▲▼ zap   ◀ last", size = 11.sp, color = Color.White.copy(alpha = 0.5f))
                }
            }
            SpacerH(12.dp)
            val r = rw
            if (behind && r != null) Row(verticalAlignment = Alignment.CenterVertically) {
                // How far back there is to go, and where the picture is in it.
                T("−${clock(r.live - r.start)}", size = 11.sp, color = Color.White.copy(alpha = 0.6f))
                SpacerW(10.dp)
                GradientBar(if (r.live > r.start) (r.at - r.start).toFloat() / (r.live - r.start) else 1f, Modifier.weight(1f), height = 4.dp, loaded = 1f)
                SpacerW(10.dp)
                LiveOrBehind(true, paused, back, 11.sp)
            } else Row(verticalAlignment = Alignment.CenterVertically) {
                T(now?.let { Fmt.time(it.start, h24) } ?: "", size = 11.sp, color = Color.White.copy(alpha = 0.6f))
                SpacerW(10.dp)
                GradientBar(now?.progress() ?: 1f, Modifier.weight(1f), height = 3.dp)
                SpacerW(10.dp)
                now?.let { T(Fmt.time(it.end, h24), size = 11.sp, color = Color.White.copy(alpha = 0.6f)); SpacerW(6.dp) }
                T("● LIVE", size = 11.sp, weight = FontWeight.Bold, color = Color(0xFFFF4D63))
            }
        }
    }
}

/** "● LIVE", or how far behind live the picture is. */
@Composable
private fun LiveOrBehind(behind: Boolean, paused: Boolean, back: Long, size: androidx.compose.ui.unit.TextUnit) {
    if (behind) T("${if (paused) "❚❚ PAUSED " else ""}−${clock(back)}", size = size, weight = FontWeight.Bold, color = C.cyan)
    else T("● LIVE", size = size, weight = FontWeight.Bold, color = Color(0xFFFF4D63))
}

/** Round control with its name shown above it while focused. */
@Composable
private fun RoundButton(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        T(if (focused) label else " ", size = 10.sp, weight = FontWeight.SemiBold)
        SpacerH(4.dp)
        Focusable(onClick, modifier.size(36.dp), shape = androidx.compose.foundation.shape.CircleShape, focusScale = 1.1f,
            onFocus = { focused = it }) { f ->
            Box(
                Modifier.fillMaxSize().background(if (f) C.gradient else Brush.linearGradient(listOf(Color(0xB30A1026), Color(0xB30A1026)))),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, tint = Color.White, size = 17.dp) }
        }
    }
}

data class VodRequest(val url: String, val item: HistoryItem, val startMs: Long) {
    val title get() = item.title
    val resumeKey get() = item.key
}

/**
 * Whether to offer the next episode: in the last 30 seconds (less in a very short clip) and once it has
 * ended. A stream that broke off halfway also "ends", but there the episode isn't done.
 */
fun nextEpisodeDue(pos: Long, dur: Long, ended: Boolean): Boolean = when {
    dur <= 0 -> ended
    ended -> pos >= dur * 9 / 10
    else -> pos > 0 && dur - pos <= minOf(30_000, dur / 10)
}

/**
 * Movies and episodes. OK play/pause, ◀ ▶ seek, Back closes (position is saved). When an episode is
 * about to end, a "Play next episode" button comes up: OK plays it, Back puts it away.
 */
@Composable
fun VodPlayer(req: VodRequest, findNext: suspend () -> HistoryItem?, onNext: (HistoryItem) -> Unit, onClose: () -> Unit) {
    // Drawn over video: white text whatever the theme.
    FullScreenRefresh()
    androidx.compose.runtime.CompositionLocalProvider(LocalFg provides Color.White) {
        androidx.compose.runtime.key(req) { VodPlayerBody(req, findNext, onNext, onClose) }
    }
}

/** Tells refresh rate matching a full-screen player is showing while this is on screen. */
@Composable
private fun FullScreenRefresh() {
    DisposableEffect(Unit) {
        app.adamtv.tv.player.RefreshRate.enterFull()
        onDispose { app.adamtv.tv.player.RefreshRate.exitFull() }
    }
}

@Composable
private fun VodPlayerBody(req: VodRequest, findNext: suspend () -> HistoryItem?, onNext: (HistoryItem) -> Unit, onClose: () -> Unit) {
    val fr = remember { FocusRequester() }
    var showUi by remember { mutableStateOf(true) }
    var poke by remember { mutableLongStateOf(0L) }
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    var loaded by remember { mutableLongStateOf(0L) }
    var stall by remember { mutableStateOf<Int?>(null) }
    val playing by PlayerHost.playing
    val p = PlayerHost.player
    val subs = remember { SubtitlePanelState() }
    var next by remember { mutableStateOf<HistoryItem?>(null) }
    var ended by remember { mutableStateOf(false) }
    var nextHidden by remember { mutableStateOf(false) }   // put away with Back; comes up again at the end
    var movedOn by remember { mutableStateOf(false) }
    val due = nextEpisodeDue(pos, dur, ended)
    val offer = next?.takeIf { due && (ended || !nextHidden) && PlayerHost.error.value == null }

    fun save() {
        if (movedOn) return
        val d = PlayerHost.duration()
        if (d > 0) Library.saveResume(req.resumeKey, PlayerHost.position(), d)
    }
    fun playPause() {
        when {
            // Stopped by an error: OK tries again from the same place.
            PlayerHost.error.value != null -> PlayerHost.play(req.url, live = false, startMs = if (pos > 0) pos else req.startMs)
            p.isPlaying -> { p.pause(); save() }
            else -> {
                // At the end: OK plays it again from the start.
                if (p.playbackState == androidx.media3.common.Player.STATE_ENDED) p.seekTo(0)
                p.play()
            }
        }
    }
    fun playNext(n: HistoryItem) {
        // Counts as watched, even with a few seconds of credits left.
        val d = PlayerHost.duration()
        if (d > 0) Library.saveResume(req.resumeKey, d, d)
        movedOn = true
        onNext(n)
    }

    // Home button: the app stops playback in the background. Remember the place, and carry on from it on return.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        var left = -1L
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP) { save(); left = maxOf(PlayerHost.position(), pos) }
            else if (e == Lifecycle.Event.ON_START && left >= 0) {
                if (PlayerHost.currentUrl.value == null) PlayerHost.play(req.url, live = false, startMs = left)
                left = -1
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    LaunchedEffect(req) { PlayerHost.play(req.url, live = false, startMs = req.startMs) }
    if (req.item.kind == "episode" && req.item.seriesId.isNotEmpty()) LaunchedEffect(Unit) {
        // Looked up while the episode plays, so the button is ready when it ends.
        repeat(5) { runCatching { findNext() }.onSuccess { next = it; return@LaunchedEffect }; delay(20_000) }
    }
    LaunchedEffect(due) { if (!due) nextHidden = false }
    LaunchedEffect(Unit) {
        var n = 0
        while (true) {
            // Not while stopped or failed, when the player says 0: keep the last real place.
            if (PlayerHost.duration() > 0) { pos = PlayerHost.position(); dur = PlayerHost.duration(); loaded = PlayerHost.loadedTo() }
            ended = p.playbackState == androidx.media3.common.Player.STATE_ENDED
            stall = PlayerHost.stallPercent()
            if (++n % 30 == 0) save()   // every 15 s; pausing, leaving and closing save too
            delay(500)
        }
    }
    LaunchedEffect(poke) { showUi = true; delay(4000); if (playing) showUi = false }
    DisposableEffect(Unit) { onDispose { save(); PlayerHost.stop(); if (!movedOn) Library.playerClosed.intValue++ } }
    BackHandler {
        when {
            subs.open -> subs.close()
            offer != null && playing -> nextHidden = true
            showUi && playing -> showUi = false
            else -> { save(); onClose() }
        }
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black).focusRequester(fr).focusable()
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                if (subs.open) return@onKeyEvent subs.key(e.key)
                when (e.key) {
                    Key.DirectionDown -> { subs.show(); true }
                    Key.DirectionCenter, Key.Enter, Key.MediaPlayPause, Key.Spacebar -> {
                        val n = offer
                        when {
                            // A held button counts once, or it would go on to pause the episode it just started.
                            e.nativeKeyEvent.repeatCount > 0 -> {}
                            n != null && e.key != Key.MediaPlayPause -> { playNext(n); return@onKeyEvent true }
                            else -> playPause()
                        }
                        poke = System.nanoTime(); true
                    }
                    Key.MediaPlay -> { p.play(); poke = System.nanoTime(); true }
                    Key.MediaPause -> { p.pause(); poke = System.nanoTime(); true }
                    Key.DirectionLeft, Key.MediaRewind -> { p.seekBack(); poke = System.nanoTime(); true }
                    Key.DirectionRight, Key.MediaFastForward -> { p.seekForward(); poke = System.nanoTime(); true }
                    Key.DirectionUp -> { poke = System.nanoTime(); true }
                    else -> false
                }
            }
    ) {
        PlayerSurface(Modifier.fillMaxSize())
        StatusOverlay(stall)
        // Above the controls while they show.
        if (!subs.open) offer?.let {
            NextEpisodeButton(it, Modifier.align(Alignment.BottomEnd).padding(end = 48.dp, bottom = if (showUi || !playing) 150.dp else 40.dp))
        }
        if (subs.open) SubtitlePanel(subs)
        else if (showUi || !playing) {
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
                        GradientBar(if (dur > 0) pos.toFloat() / dur else 0f, Modifier.weight(1f), height = 5.dp,
                            loaded = if (dur > 0) loaded.toFloat() / dur else 0f)
                        SpacerW(12.dp)
                        T(clock(dur), size = 14.sp, color = C.dim)
                    }
                    SpacerH(8.dp)
                    Row {
                        T("OK ${if (offer != null) "next episode" else "play/pause"}   ◀ ${Prefs.seekBack}s   ${Prefs.seekForward}s ▶   ▼ subtitles", Modifier.weight(1f), size = 12.sp, color = C.dim)
                        if (loaded > pos) T("${clock(loaded - pos)} loaded ahead", size = 12.sp, color = C.dim)
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) { delay(50); runCatching { fr.requestFocus() } }
}

/** Looks focused all the time: OK presses it whatever else is showing. */
@Composable
private fun NextEpisodeButton(n: HistoryItem, modifier: Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(14.dp)).background(C.gradient)
            .border(2.dp, Color.White, RoundedCornerShape(14.dp)).padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.SkipNext, tint = Color.White, size = 26.dp)
        SpacerW(12.dp)
        Column {
            T("Play next episode", size = 16.sp, weight = FontWeight.Bold)
            T("${n.title.substringAfterLast(" · ")} · ${n.subtitle}", Modifier.widthIn(max = 300.dp), size = 12.sp, color = Color.White.copy(alpha = 0.85f), maxLines = 1)
        }
    }
}

fun clock(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}
