package app.adamtv.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.adamtv.tv.data.Channel
import app.adamtv.tv.data.LiveStore
import app.adamtv.tv.player.TilePlayer
import kotlinx.coroutines.delay

private class Tile(val channel: Channel, val player: TilePlayer)

/** The screen with the sound after screen [removed] is gone and [left] remain: the same channel, unless it was that one. */
internal fun audioAfterRemoving(removed: Int, audio: Int, left: Int): Int =
    (if (removed < audio) audio - 1 else audio).coerceIn(0, maxOf(0, left - 1))

/**
 * Up to 4 live channels at once, laid out to use as much of the screen as possible:
 * 2 side by side, 3 or 4 in a 2×2 grid. Only one screen plays sound; press OK on a screen to
 * listen to it. Menu (or long-press OK) on a screen: change channel, full screen, remove.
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
        mutableStateListOf<Tile>().apply { for (ch in listOf(first) + more.take(3)) add(Tile(ch, TilePlayer(store.api.liveUrl(ch)))) }
    }
    var audio by remember { mutableIntStateOf(0) }
    var picking by remember { mutableStateOf<Int?>(if (more.isEmpty()) 1 else null) }   // slot being filled; opens straight away for screen 2
    var menuFor by remember { mutableStateOf<Int?>(null) }
    val focus = remember { List(4) { FocusRequester() } }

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
        val t = Tile(ch, TilePlayer(store.api.liveUrl(ch)))
        if (slot < tiles.size) { tiles[slot].player.release(); tiles[slot] = t } else tiles.add(t)
        store.loadEpg(ch)
    }
    fun remove(i: Int) {
        if (tiles.size <= 1) { onExit(tiles[0].channel); return }
        tiles[i].player.release()
        tiles.removeAt(i)
        audio = audioAfterRemoving(i, audio, tiles.size)
    }

    // Back leaves multiview straight to the guide, keeping the channel you were listening to.
    BackHandler(enabled = picking == null && menuFor == null) { onHome(tiles[audio.coerceIn(0, tiles.size - 1)].channel) }

    val n = tiles.size
    val showAdd = n == 3
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        @Composable
        fun cell(i: Int, modifier: Modifier) {
            if (i < n) TileView(tiles[i], i == audio, focus[i], modifier,
                onClick = { audio = i },
                onMenu = { menuFor = i })
            else if (showAdd && i == 3) AddTile(focus[3], modifier) { picking = 3 }
        }
        when {
            n <= 1 -> cell(0, Modifier.fillMaxSize())
            n == 2 -> Row(Modifier.fillMaxSize()) {
                cell(0, Modifier.weight(1f).fillMaxHeight())
                cell(1, Modifier.weight(1f).fillMaxHeight())
            }
            else -> Column(Modifier.fillMaxSize()) {
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    cell(0, Modifier.weight(1f).fillMaxHeight()); cell(1, Modifier.weight(1f).fillMaxHeight())
                }
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    cell(2, Modifier.weight(1f).fillMaxHeight()); cell(3, Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
    }
    LaunchedEffect(n, picking) { if (picking == null) { delay(80); runCatching { focus[audio.coerceIn(0, n - 1)].requestFocus() } } }

    menuFor?.let { i ->
        val t = tiles.getOrNull(i)
        if (t == null) { menuFor = null } else {
            val opts = buildList {
                add("audio" to "Listen to this screen")
                add("change" to "Change channel")
                if (n < 4) add("add" to "Add another screen")
                add("full" to "Full screen")
                add("remove" to "Remove this screen")
            }
            ChoiceDialog(t.channel.name, opts, null, { id ->
                when (id) {
                    "audio" -> audio = i
                    "change" -> picking = i
                    "add" -> picking = n
                    "full" -> onExit(t.channel)
                    "remove" -> remove(i)
                }
            }) { menuFor = null }
        }
    }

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
private fun TileView(t: Tile, hasAudio: Boolean, fr: FocusRequester, modifier: Modifier, onClick: () -> Unit, onMenu: () -> Unit) {
    // Drawn over video: white text whatever the theme.
    androidx.compose.runtime.CompositionLocalProvider(LocalFg provides Color.White) { TileViewBody(t, hasAudio, fr, modifier, onClick, onMenu) }
}

@Composable
private fun TileViewBody(t: Tile, hasAudio: Boolean, fr: FocusRequester, modifier: Modifier, onClick: () -> Unit, onMenu: () -> Unit) {
    val epg = remember(t.channel.id) { t.channel }
    Focusable(
        onClick, modifier.padding(2.dp).onPreviewKeyEvent { e ->
            if (e.type == KeyEventType.KeyDown && e.key == Key.Menu) { onMenu(); true } else false
        }.focusRequester(fr),
        onLongClick = onMenu, radius = 6.dp,
    ) { f ->
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            PlayerSurface(Modifier.fillMaxSize(), t.player.player)
            val err = t.player.error.value
            when {
                err != null -> T(err, Modifier.align(Alignment.Center).padding(16.dp), size = 13.sp, maxLines = 3)
                t.player.buffering.value -> T("Loading…", Modifier.align(Alignment.Center), color = C.dim)
            }
            // Label: channel name, plus the speaker on the screen you're hearing.
            Row(
                Modifier.align(Alignment.TopStart).padding(8.dp).clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = if (f) 0.75f else 0.5f)).padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (hasAudio) { Icon(Icons.AutoMirrored.Filled.VolumeUp, tint = C.cyan, size = 14.dp); SpacerW(6.dp) }
                T(epg.name, size = 12.sp, weight = FontWeight.SemiBold)
            }
            if (f) T("OK: listen   ☰: options", Modifier.align(Alignment.BottomStart).padding(8.dp)
                .clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 8.dp, vertical = 3.dp),
                size = 11.sp, color = C.dim)
            if (hasAudio) Box(Modifier.fillMaxSize().border(3.dp, C.cyan.copy(alpha = 0.8f)))
        }
    }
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
