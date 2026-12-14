package app.adamtv.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.adamtv.tv.data.Category
import app.adamtv.tv.data.Channel
import app.adamtv.tv.data.Library
import app.adamtv.tv.data.LiveStore
import app.adamtv.tv.data.Prefs
import app.adamtv.tv.player.PlayerHost

@Composable
fun LiveScreen(store: LiveStore, onFullscreen: (List<Channel>) -> Unit) {
    var category by rememberSaveable { mutableStateOf(LiveStore.ALL) }
    var search by rememberSaveable { mutableStateOf("") }
    var unlock by remember { mutableStateOf<Category?>(null) }
    val favs by Library.favorites
    val all by store.channels
    val list = remember(all, category, search, favs, Prefs.channelSort, Prefs.hiddenCategories, Prefs.unlocked.value, Prefs.lockedCategories) {
        store.list(category, search)
    }
    val counts = remember(all) { all.groupingBy { it.categoryId }.eachCount() }

    Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        CategorySidebar(
            "Groups", store.visibleCategories(), category, LiveStore.ALL, LiveStore.FAV, counts,
            isLocked = store::isLocked, onSelect = { category = it }, onUnlock = { unlock = it },
        )
        Column(Modifier.width(380.dp).fillMaxHeight()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TvTextField(search, { search = it }, "Search channels", Modifier.weight(1f), leading = true)
                SpacerW(8.dp)
                val scanning by store.scanning
                Focusable({ if (scanning) store.stopScan() else store.scan(list) }, Modifier.size(44.dp), radius = 12.dp) {
                    Box(Modifier.fillMaxSize().card(radius = 12.dp), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.NetworkCheck, tint = if (scanning) C.cyan else Color.White, size = 20.dp)
                    }
                }
            }
            if (store.scanning.value) { SpacerH(6.dp); GradientBar(store.scanProgress.value) }
            SpacerH(10.dp)
            when {
                store.loading.value -> Centered("Loading channels…")
                store.error.value != null -> Centered(store.error.value!!)
                list.isEmpty() -> Centered(if (category == LiveStore.FAV) "No favorites yet. Long-press OK on a channel to add it." else "No channels")
                else -> ChannelList(store, list, onFullscreen)
            }
        }
        PreviewPanel(store, Modifier.weight(1f), onFullscreen = { onFullscreen(list) })
    }

    unlock?.let { c ->
        PinDialog("Enter PIN to open ${c.name}") { pin ->
            if (pin != null && Prefs.checkPin(pin)) { Prefs.unlocked.value = true; category = c.id }
            unlock = null
        }
    }
}

@Composable
private fun ChannelList(store: LiveStore, list: List<Channel>, onFullscreen: (List<Channel>) -> Unit) {
    val current = store.current.value
    val start = remember(list) { list.indexOfFirst { it.id == current?.id }.coerceAtLeast(0) }
    val state = rememberLazyListState(maxOf(0, start - 3))
    val h24 = Fmt.is24()
    Library.qualityVersion.value // re-read badges when a new measurement lands
    LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
        items(list, key = { it.id }) { ch ->
            val playing = current?.id == ch.id
            Focusable(
                onClick = { if (playing) onFullscreen(list) else store.play(ch) },
                onLongClick = { Library.toggleFavorite(ch.id) },
                modifier = Modifier.fillMaxWidth().height(62.dp)
                    .onPreviewKeyEvent { e ->
                        if (e.type == KeyEventType.KeyDown && e.key == Key.Menu) { Library.toggleFavorite(ch.id); true } else false
                    },
                selected = playing,
                onFocus = { if (it) { store.loadEpg(ch); store.focusProbe(ch) } },
            ) {
                ChannelRow(store, ch, h24)
            }
        }
    }
}

@Composable
private fun ChannelRow(store: LiveStore, ch: Channel, h24: Boolean) {
    Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (Prefs.showNumbers) { T(ch.num, Modifier.width(38.dp), size = 13.sp, color = C.dim, weight = FontWeight.SemiBold) }
        if (Prefs.showLogos) {
            Box(Modifier.size(42.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.06f)), contentAlignment = Alignment.Center) {
                RemoteImage(ch.logo, Modifier.size(34.dp), sizePx = 96)
            }
            SpacerW(10.dp)
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                T(ch.name, Modifier.weight(1f, fill = false), size = 15.sp, weight = FontWeight.SemiBold)
                if (Library.isFavorite(ch.id)) { SpacerW(4.dp); Icon(Icons.Filled.Star, tint = C.warn, size = 12.dp) }
            }
            val now = store.nowNext[ch.id]?.firstOrNull { it.isNow() }
            if (now != null) {
                T(now.title, size = 12.sp, color = C.dim)
                if (Prefs.showProgress) { SpacerH(3.dp); GradientBar(now.progress(), Modifier.width(150.dp), height = 2.dp) }
            }
        }
        if (Prefs.showBadges) {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Library.quality(ch.id)?.let { Badge(it, C.cyan) }
                store.probes[ch.id]?.let { ms -> Badge(if (ms < 0) "offline" else "${ms}ms", pingColor(ms)) }
            }
        }
    }
}

@Composable
private fun PreviewPanel(store: LiveStore, modifier: Modifier, onFullscreen: () -> Unit) {
    val ch = store.current.value
    val h24 = Fmt.is24()
    Column(modifier.fillMaxHeight()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Caption("Now playing")
            Box(Modifier.weight(1f))
            val ping = store.serverPing.value
            Badge("Server " + (ping?.let { "${it}ms" } ?: "–"), pingColor(ping))
        }
        SpacerH(8.dp)
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp)).background(Color.Black)) {
            if (ch != null) {
                PlayerSurface(Modifier.fillMaxSize())
                val err = PlayerHost.error.value
                if (err != null) T(err, Modifier.align(Alignment.Center).padding(12.dp), size = 12.sp, maxLines = 3)
                else if (PlayerHost.buffering.value) T("Loading…", Modifier.align(Alignment.Center), color = C.dim)
            } else Centered("Pick a channel")
        }
        if (ch != null) {
            SpacerH(10.dp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                T(ch.name, Modifier.weight(1f), size = 17.sp, weight = FontWeight.Bold)
                PlayerHost.quality.value?.let { Badge(it, C.cyan) }
            }
            SpacerH(8.dp)
            val epg = store.nowNext[ch.id].orEmpty()
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                epg.take(3).forEachIndexed { i, p ->
                    Column(Modifier.fillMaxWidth().card(radius = 12.dp, highlighted = i == 0 && p.isNow()).padding(10.dp)) {
                        T("${Fmt.time(p.start, h24)} – ${Fmt.time(p.end, h24)}", size = 11.sp, color = C.label, weight = FontWeight.Bold)
                        T(p.title, size = 14.sp, weight = FontWeight.SemiBold)
                        if (i == 0 && p.isNow()) {
                            if (p.description.isNotBlank()) T(p.description, size = 12.sp, color = C.dim, maxLines = 2)
                            SpacerH(4.dp); GradientBar(p.progress())
                        }
                    }
                }
                if (epg.isEmpty()) T("No guide information", size = 13.sp, color = C.dim)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Full screen", onFullscreen, icon = Icons.Filled.Fullscreen, primary = true)
                Pill(if (Library.isFavorite(ch.id)) "Unfavorite" else "Favorite", { Library.toggleFavorite(ch.id) }, icon = Icons.Filled.Star)
            }
        }
    }
}
