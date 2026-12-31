package app.adamtv.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.adamtv.tv.data.Channel
import app.adamtv.tv.data.LiveStore
import app.adamtv.tv.data.Prefs
import app.adamtv.tv.player.TilePlayer
import kotlinx.coroutines.delay

/** One screen. [overlay]: its video is drawn over the others; fixed when the video view is made. */
private class Tile(channel: Channel, player: TilePlayer, val overlay: Boolean) {
    var channel by mutableStateOf(channel); private set
    var player by mutableStateOf(player); private set

    /**
     * The two channels trade screens. The video views stay: rebuilding both at once crashed Compose.
     */
    fun exchange(o: Tile) {
        player.moveScreen(); o.player.moveScreen()
        val c = channel; channel = o.channel; o.channel = c
        val p = player; player = o.player; o.player = p
    }
}

/** How two screens share the picture. */
internal enum class MultiSize(val label: String) { Equal("Equal"), Larger("Larger"), Full("Full screen + small") }

/** A screen's place, as fractions of the whole picture. */
internal data class TileRect(val x: Float, val y: Float, val w: Float, val h: Float)

/** Where the small screen can sit: top left, middle, right, then the same along the bottom. */
internal fun smallSpot(spot: Int, bigger: Boolean): TileRect {
    val s = spot.coerceIn(0, 5)
    val w = if (bigger) 0.36f else 0.28f
    return TileRect(listOf(0.02f, (1 - w) / 2, 0.98f - w)[s % 3], if (s < 3) 0.03f else 0.97f - w, w, w)
}

/** The places of [n] screens. The rest only matters when there are two. */
internal fun tileRects(n: Int, size: MultiSize, big: Int, spot: Int, bigger: Boolean = false): List<TileRect> = when {
    n <= 1 -> listOf(TileRect(0f, 0f, 1f, 1f))
    n == 2 && size == MultiSize.Equal -> listOf(TileRect(0f, 0f, 0.5f, 1f), TileRect(0.5f, 0f, 0.5f, 1f))
    n == 2 -> {
        val (b, s) = if (size == MultiSize.Larger) TileRect(0.15f, 0f, 0.7f, 0.7f) to TileRect(0.35f, 0.7f, 0.3f, 0.3f)
        else TileRect(0f, 0f, 1f, 1f) to smallSpot(spot, bigger)
        if (big == 0) listOf(b, s) else listOf(s, b)
    }
    else -> List(4) { TileRect(it % 2 * 0.5f, it / 2 * 0.5f, 0.5f, 0.5f) }
}

/** The screen with the sound after screen [removed] is gone and [left] remain: the same channel, unless it was that one. */
internal fun audioAfterRemoving(removed: Int, audio: Int, left: Int): Int =
    (if (removed < audio) audio - 1 else audio).coerceIn(0, maxOf(0, left - 1))

/**
 * Up to 4 live channels at once, laid out to use as much of the screen as possible:
 * 2 side by side (or one bigger than the other), 3 or 4 in a 2×2 grid. Only one screen plays sound;
 * press OK on a screen to listen to it. Menu (or long-press OK, when both are the same size) on a
 * screen: size, change channel, watch only that one, remove. With one bigger, long-press OK swaps them.
 */
@Composable
fun MultiView(
    store: LiveStore,
    first: Channel,
    maxConnections: Int,
    onExit: (Channel) -> Unit,
    onHome: (Channel) -> Unit,
    /** Extra screens to open with (Multiview from Sports); empty = pick screen 2 straight away. */
    more: List<Channel> = emptyList(),
) {
    val tiles = remember {
        mutableStateListOf<Tile>().apply { (listOf(first) + more.take(3)).forEachIndexed { i, ch -> add(Tile(ch, TilePlayer(store.api.liveUrl(ch)), overlay = i == 1)) } }
    }
    var audio by remember { mutableIntStateOf(0) }
    var picking by remember { mutableStateOf<Int?>(if (more.isEmpty()) 1 else null) }   // slot being filled; opens straight away for screen 2
    var menuFor by remember { mutableStateOf<Int?>(null) }
    var size by remember { mutableStateOf(MultiSize.Equal) }
    var big by remember { mutableIntStateOf(0) }   // the larger of two screens
    var moving by remember { mutableStateOf(false) }   // choosing a place for the small screen
    val focus = remember { List(4) { FocusRequester() } }
    var cursor by remember { mutableIntStateOf(0) }   // the screen that had the cursor last
    var inside by remember { mutableStateOf(false) }   // the cursor is on one of the screens

    DisposableEffect(Unit) { onDispose { tiles.forEach { it.player.release() } } }
    // Home button: stop the streams (they kept their video decoders in the background), and pick
    // them up again on return.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP) tiles.forEach { it.player.suspend() }
            if (e == Lifecycle.Event.ON_START) tiles.forEach { it.player.resume() }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    // The players are part of the key: a screen whose channel was changed has a new, silent player.
    LaunchedEffect(audio, tiles.map { it.player }) {
        if (audio >= tiles.size) audio = tiles.size - 1
        tiles.forEachIndexed { i, t -> t.player.setAudio(i == audio) }
    }

    fun put(slot: Int, ch: Channel) {
        val old = tiles.getOrNull(slot)
        val t = Tile(ch, TilePlayer(store.api.liveUrl(ch)), overlay = old?.overlay ?: tiles.none { it.overlay })
        if (old != null) { old.player.release(); tiles[slot] = t } else { tiles.add(t); size = MultiSize.Equal }
        store.loadEpg(ch)
    }
    fun remove(i: Int) {
        if (tiles.size <= 1) { onExit(tiles[0].channel); return }
        tiles[i].player.release()
        tiles.removeAt(i)
        audio = audioAfterRemoving(i, audio, tiles.size)
        size = MultiSize.Equal
    }
    /** Gives screen [i] of two the size [s]. */
    fun resize(i: Int, s: MultiSize) {
        if (s != MultiSize.Equal) big = i
        size = s
        if (s != MultiSize.Full || tiles.size != 2) return
        // The small screen's video has to be the upper one. When it isn't, the channels trade
        // screens, which makes both load again.
        if (tiles[0].overlay == tiles[1].overlay) {   // left over after removing screens: make one of them anew
            val t = tiles[1 - big]
            t.player.release()
            tiles[1 - big] = Tile(t.channel, TilePlayer(store.api.liveUrl(t.channel)), overlay = !tiles[big].overlay)
        }
        if (tiles[big].overlay) {
            tiles[0].exchange(tiles[1])
            big = 1 - big; cursor = big; audio = 1 - audio
        }
    }

    /** Trades the places of the big and the small screen. The cursor stays on the big one, and so does the sound if it was there. */
    fun swap() {
        val hadSound = audio == big
        resize(1 - big, size)
        if (hadSound) audio = big
        runCatching { focus[big].requestFocus() }
    }

    // Back leaves multiview straight to the guide, keeping the channel you were listening to.
    BackHandler(enabled = picking == null && menuFor == null && !moving) { onHome(tiles[audio.coerceIn(0, tiles.size - 1)].channel) }

    val n = tiles.size
    val full = n == 2 && size == MultiSize.Full
    val spot = Prefs.multiSmallSpot
    val bigger = Prefs.multiSmallBigger
    val rects = tileRects(n, size, big, spot, bigger)
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).onFocusChanged { inside = it.hasFocus }) {
        val w = maxWidth
        val h = maxHeight
        fun place(r: TileRect) = Modifier.offset(w * r.x, h * r.y).size(w * r.w, h * r.h)
        // One layout for every arrangement: a screen that moves or changes size keeps its video view.
        for (i in 0 until n) key(tiles[i]) {
            val small = full && i != big
            TileView(
                tiles[i], i == audio, focus[i],
                place(rects[i]).zIndex(if (tiles[i].overlay) 1f else 0f).onFocusChanged { if (it.hasFocus) cursor = i }.onPreviewKeyEvent { e ->
                    // The small screen lies inside the big one, so the arrows can't find their way by position.
                    // (Always part of the modifier: adding it only for this size made the screen lose focus.)
                    val arrow = full && (e.key == Key.DirectionUp || e.key == Key.DirectionDown || e.key == Key.DirectionLeft || e.key == Key.DirectionRight)
                    if (arrow && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) runCatching { focus[1 - i].requestFocus() }
                    arrow
                },
                small = small,
                // Keep the big screen's texts out from under the small one.
                labelRight = full && !small && spot == 0,
                hintRight = full && !small && spot == 3,
                onClick = { audio = i },
                onMenu = { menuFor = i },
                // With one screen bigger, holding OK swaps them (the menu is still on ☰).
                onSwap = if (n == 2 && size != MultiSize.Equal) ({ swap() }) else null,
            )
        }
        if (n == 3) AddTile(focus[3], place(rects[3])) { picking = 3 }
    }
    LaunchedEffect(n, picking, moving) { if (picking == null && !moving) { delay(80); runCatching { focus[audio.coerceIn(0, n - 1)].requestFocus() } } }
    // Picking a size in the menu could leave the cursor in the guide hidden behind Multiview: the remote
    // then worked that, and it opened connections of its own. Bring the cursor back whenever it gets out.
    LaunchedEffect(inside, menuFor, picking, moving) {
        while (!inside && menuFor == null && picking == null && !moving) {
            delay(120)
            runCatching { focus[cursor.coerceIn(0, tiles.size - 1)].requestFocus() }
        }
    }

    menuFor?.let { i ->
        val t = tiles.getOrNull(i)
        if (t == null) { menuFor = null } else {
            TileMenu(
                t.channel.name, n,
                sizeNow = if (size == MultiSize.Equal || i == big) size else null,
                small = if (full) bigger else null,
                onSize = { resize(i, it) },
                onPick = { id ->
                    when (id) {
                        "audio" -> audio = i
                        "move" -> moving = true
                        "bigger" -> Prefs.multiSmallBigger = !bigger
                        "change" -> picking = i
                        "add" -> picking = n
                        "full" -> onExit(t.channel)
                        "remove" -> remove(i)
                    }
                },
            ) { menuFor = null }
        }
    }

    if (moving) MoveSmallScreen(spot, bigger, { Prefs.multiSmallSpot = it }) { moving = false }

    picking?.let { slot ->
        Box(Modifier.fillMaxSize()) {
            GlowBackground {
                LiveGuide(
                    store = store,
                    mode = GuideMode.Pick(
                        title = if (slot < n) "Change screen ${slot + 1}" else "Add screen ${slot + 1} of 4",
                        note = if (maxConnections in 1..3 && n + 1 > maxConnections && slot >= n)
                            "Your account allows $maxConnections stream${if (maxConnections == 1) "" else "s"} at once, so another screen may not play." else null,
                    ),
                    onPick = { ch -> put(slot, ch); picking = null },
                    onFullscreen = {},
                    onCancel = { picking = null; if (tiles.size <= 1) onExit(tiles[0].channel) },
                )
            }
        }
    }
}

@Composable
private fun TileView(t: Tile, hasAudio: Boolean, fr: FocusRequester, modifier: Modifier, small: Boolean, labelRight: Boolean, hintRight: Boolean, onClick: () -> Unit, onMenu: () -> Unit, onSwap: (() -> Unit)?) {
    // Drawn over video: white text whatever the theme.
    androidx.compose.runtime.CompositionLocalProvider(LocalFg provides Color.White) { TileViewBody(t, hasAudio, fr, modifier, small, labelRight, hintRight, onClick, onMenu, onSwap) }
}

@Composable
private fun TileViewBody(t: Tile, hasAudio: Boolean, fr: FocusRequester, modifier: Modifier, small: Boolean, labelRight: Boolean, hintRight: Boolean, onClick: () -> Unit, onMenu: () -> Unit, onSwap: (() -> Unit)?) {
    val epg = remember(t.channel.id) { t.channel }
    Focusable(
        onClick, modifier.padding(2.dp).onPreviewKeyEvent { e ->
            if (e.type == KeyEventType.KeyDown && e.key == Key.Menu) { onMenu(); true } else false
        }.focusRequester(fr),
        onLongClick = onSwap ?: onMenu, radius = 6.dp,
    ) { f ->
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            PlayerSurface(Modifier.fillMaxSize(), t.player.player, overlay = t.overlay)
            val err = t.player.error.value
            when {
                err != null -> T(err, Modifier.align(Alignment.Center).padding(16.dp), size = 13.sp, maxLines = 3)
                t.player.buffering.value -> T("Loading…", Modifier.align(Alignment.Center), color = C.dim)
            }
            // Label: channel name, plus the speaker on the screen you're hearing.
            Row(
                Modifier.align(if (labelRight) Alignment.TopEnd else Alignment.TopStart).padding(8.dp).clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = if (f) 0.75f else 0.5f)).padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (hasAudio) { Icon(Icons.AutoMirrored.Filled.VolumeUp, tint = C.cyan, size = 14.dp); SpacerW(6.dp) }
                T(epg.name, size = 12.sp, weight = FontWeight.SemiBold)
            }
            if (f) T(if (onSwap != null) "OK: listen   Hold OK: swap   ☰: options" else "OK: listen   ☰: options", Modifier.align(if (hintRight) Alignment.BottomEnd else Alignment.BottomStart).padding(8.dp)
                .clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 8.dp, vertical = 3.dp),
                size = 11.sp, color = C.dim)
            if (hasAudio) Box(Modifier.fillMaxSize().border(3.dp, C.cyan.copy(alpha = 0.8f)))
            else if (small && !f) Box(Modifier.fillMaxSize().border(1.dp, Color.White.copy(alpha = 0.45f), RoundedCornerShape(6.dp)))
        }
    }
}

/** What you can do with one screen. The sizes only show when there are two. */
@Composable
private fun TileMenu(
    title: String,
    n: Int,
    sizeNow: MultiSize?,
    /** Full screen + small: whether the small screen is the bigger size. Null in the other sizes. */
    small: Boolean?,
    onSize: (MultiSize) -> Unit,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        val first = remember { FocusRequester() }
        // Opened by holding OK: that same press went on in the menu and picked its first line.
        var pressed by remember { mutableStateOf(false) }
        @Composable
        fun row(label: String, modifier: Modifier = Modifier, icon: MultiSize? = null, checked: Boolean = false, act: () -> Unit) =
            Focusable({ act(); onDismiss() }, modifier.fillMaxWidth().height(40.dp), radius = 10.dp) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (icon != null) { SizeIcon(icon); SpacerW(12.dp) }
                    T(label, Modifier.weight(1f), size = 15.sp, weight = if (checked) FontWeight.Bold else FontWeight.Normal)
                    if (checked) Icon(Icons.Filled.Check, tint = C.cyan, size = 16.dp)
                }
            }
        @Composable
        fun line() = Box(Modifier.padding(horizontal = 10.dp, vertical = 5.dp).fillMaxWidth().height(1.dp).background(C.stroke))
        Column(
            Modifier.width(380.dp).clip(RoundedCornerShape(20.dp)).background(C.panel)
                .border(1.dp, C.stroke, RoundedCornerShape(20.dp)).verticalScroll(rememberScrollState()).padding(14.dp)
                .onPreviewKeyEvent { e ->
                    val ok = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                    if (ok && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) pressed = true
                    ok && !pressed
                }
        ) {
            T(title, size = 18.sp, weight = FontWeight.Bold)
            SpacerH(6.dp)
            row("Listen to this screen", Modifier.focusRequester(first)) { onPick("audio") }
            if (n == 2) {
                line()
                T("SIZE OF THIS SCREEN", Modifier.padding(start = 14.dp, top = 2.dp, bottom = 2.dp), size = 11.sp, weight = FontWeight.Bold, color = C.dim)
                for (s in MultiSize.entries) row(s.label, icon = s, checked = s == sizeNow) { onSize(s) }
                if (small != null) {
                    row("Move small screen") { onPick("move") }
                    row(if (small) "Make small screen smaller" else "Make small screen bigger") { onPick("bigger") }
                }
                line()
            }
            row("Change channel") { onPick("change") }
            if (n < 4) row("Add another screen") { onPick("add") }
            row("Watch only this channel") { onPick("full") }
            row("Remove this screen") { onPick("remove") }
        }
        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    }
}

/** A tiny drawing of the two pictures in this size. */
@Composable
private fun SizeIcon(s: MultiSize) {
    val fg = C.text
    val bg = C.panel
    Canvas(Modifier.size(28.dp, 16.dp)) {
        tileRects(2, s, 0, 4).forEachIndexed { i, r ->
            val inset = 1.dp.toPx()
            // Side by side, each picture is only half as tall as its screen.
            val top = if (s == MultiSize.Equal) 0.25f else r.y
            val tall = if (s == MultiSize.Equal) 0.5f else r.h
            drawRect(
                if (s == MultiSize.Full && i == 1) bg else fg,
                Offset(r.x * size.width + inset / 2, top * size.height + inset / 2),
                Size(r.w * size.width - inset, tall * size.height - inset),
            )
        }
    }
}

/** Six places for the small screen. The arrows move it straight away; OK or Back keeps it there. */
@Composable
private fun MoveSmallScreen(spot: Int, bigger: Boolean, onMove: (Int) -> Unit, onDone: () -> Unit) {
    val fr = remember { FocusRequester() }
    var pressed by remember { mutableStateOf(false) }
    BackHandler { onDone() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.clip(RoundedCornerShape(20.dp)).background(C.panel).border(1.dp, C.stroke, RoundedCornerShape(20.dp))
                .onPreviewKeyEvent { e ->
                    val down = e.type == KeyEventType.KeyDown
                    when (e.key) {
                        Key.DirectionLeft -> { if (down && spot % 3 > 0) onMove(spot - 1); true }
                        Key.DirectionRight -> { if (down && spot % 3 < 2) onMove(spot + 1); true }
                        Key.DirectionUp -> { if (down && spot >= 3) onMove(spot - 3); true }
                        Key.DirectionDown -> { if (down && spot < 3) onMove(spot + 3); true }
                        // On release, and only for a press that began here (OK in the menu opened this).
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                            if (down) { if (e.nativeKeyEvent.repeatCount == 0) pressed = true } else if (pressed) onDone()
                            true
                        }
                        else -> false
                    }
                }
                .focusRequester(fr).focusable().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            T("Move small screen", size = 17.sp, weight = FontWeight.Bold)
            SpacerH(12.dp)
            for (line in 0..1) Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (i in line * 3 until line * 3 + 3) {
                    val on = i == spot
                    val r = smallSpot(i, bigger)
                    val shape = RoundedCornerShape(7.dp)
                    Box(
                        Modifier.size(76.dp, 43.dp).clip(shape)
                            .then(if (on) Modifier.background(C.gradientSoft).border(2.dp, C.text, shape) else Modifier.background(C.surfaceHigh))
                    ) {
                        Box(Modifier.offset(76.dp * r.x, 43.dp * r.y).size(76.dp * r.w, 43.dp * r.h)
                            .background(if (on) C.text else C.dim, RoundedCornerShape(2.dp)))
                    }
                }
            }
            T("Arrows: move   OK: done", size = 12.sp, color = C.dim)
        }
    }
    LaunchedEffect(Unit) { repeat(3) { runCatching { fr.requestFocus() }; delay(80) } }
}

@Composable
private fun AddTile(fr: FocusRequester, modifier: Modifier, onClick: () -> Unit) {
    // Drawn over video: white text whatever the theme.
    androidx.compose.runtime.CompositionLocalProvider(LocalFg provides Color.White) { AddTileBody(fr, modifier, onClick) }
}

@Composable
private fun AddTileBody(fr: FocusRequester, modifier: Modifier, onClick: () -> Unit) {
    Focusable(onClick, modifier.padding(2.dp).focusRequester(fr), radius = 6.dp) { f ->
        Column(Modifier.fillMaxSize().background(C.surface), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(Icons.Filled.Add, tint = if (f) Color.White else C.dim, size = 40.dp)
            SpacerH(8.dp)
            T("Add a channel", size = 15.sp, color = if (f) Color.White else C.dim)
        }
    }
}
