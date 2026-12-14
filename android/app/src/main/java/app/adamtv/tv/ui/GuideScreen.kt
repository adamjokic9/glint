package app.adamtv.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Stop
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.adamtv.tv.data.Category
import app.adamtv.tv.data.Channel
import app.adamtv.tv.data.LiveStore
import app.adamtv.tv.data.Prefs
import app.adamtv.tv.data.Programme
import app.adamtv.tv.player.PlayerHost

private const val HALF_HOUR = 30 * 60 * 1000L

/**
 * TV guide. The top area is a fixed-height preview + details panel, so the grid keeps the same
 * size whether or not something is playing (Adam's request, same as on Mac).
 */
@Composable
fun GuideScreen(store: LiveStore, onWatch: (List<Channel>) -> Unit) {
    var category by rememberSaveable { mutableStateOf(LiveStore.ALL) }
    var unlock by remember { mutableStateOf<Category?>(null) }
    var windowStart by remember { mutableLongStateOf(System.currentTimeMillis() / HALF_HOUR * HALF_HOUR) }
    var selected by remember { mutableStateOf<Pair<Channel, Programme?>?>(null) }
    val all by store.channels
    val list = remember(all, category, Prefs.hiddenCategories, Prefs.unlocked.value) { store.list(category, "") }
    val schedules = remember { mutableStateMapOf<String, List<Programme>>() }
    val hours = Prefs.guideHours.coerceIn(1, 6)
    val windowEnd = windowStart + hours * 3_600_000L
    val h24 = Fmt.is24()

    Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        CategorySidebar(
            "Groups", store.visibleCategories(), category, LiveStore.ALL, LiveStore.FAV, null,
            isLocked = store::isLocked, onSelect = { category = it }, onUnlock = { unlock = it },
        )
        Column(Modifier.weight(1f).fillMaxHeight()) {
            // Fixed-height preview area.
            Row(Modifier.fillMaxWidth().height(190.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.fillMaxHeight().width(338.dp).clip(RoundedCornerShape(16.dp)).background(Color.Black)) {
                    if (store.current.value != null) {
                        PlayerSurface(Modifier.fillMaxSize())
                        if (PlayerHost.buffering.value) T("Loading…", Modifier.align(Alignment.Center), color = C.dim)
                    } else Centered("Select a channel to preview it here")
                }
                GuideDetails(store, selected, h24, Modifier.weight(1f).fillMaxHeight(), onWatch = { onWatch(list) })
            }
            SpacerH(12.dp)
            // Time header
            Row(verticalAlignment = Alignment.CenterVertically) {
                Pill("Earlier", { windowStart -= 3_600_000L }, icon = Icons.Filled.ChevronLeft)
                SpacerW(8.dp)
                Pill("Now", { windowStart = System.currentTimeMillis() / HALF_HOUR * HALF_HOUR })
                SpacerW(8.dp)
                Pill("Later", { windowStart += 3_600_000L }, icon = Icons.Filled.ChevronRight)
            }
            SpacerH(8.dp)
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val chW = 170.dp
                val lineW = maxWidth - chW
                Column {
                    Row(Modifier.padding(start = chW)) {
                        for (i in 0 until hours * 2) {
                            T(Fmt.time(windowStart + i * HALF_HOUR, h24), Modifier.width(lineW / (hours * 2)), size = 11.sp, color = C.label, weight = FontWeight.Bold)
                        }
                    }
                    SpacerH(4.dp)
                    if (list.isEmpty()) Centered("No channels")
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(list, key = { it.id }) { ch ->
                            LaunchedEffect(ch.id) { if (ch.id !in schedules) schedules[ch.id] = store.guide(ch) }
                            GuideRow(
                                ch, schedules[ch.id], windowStart, windowEnd, chW, lineW,
                                playing = store.current.value?.id == ch.id,
                                onPick = { p ->
                                    selected = ch to p
                                    val now = System.currentTimeMillis()
                                    if (p == null || p.start <= now) store.play(ch)
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    unlock?.let { c ->
        PinDialog("Enter PIN to open ${c.name}") { pin ->
            if (pin != null && Prefs.checkPin(pin)) { Prefs.unlocked.value = true; category = c.id }
            unlock = null
        }
    }
}

@Composable
private fun GuideDetails(store: LiveStore, sel: Pair<Channel, Programme?>?, h24: Boolean, modifier: Modifier, onWatch: () -> Unit) {
    val ch = sel?.first ?: store.current.value
    val p = sel?.second ?: ch?.let { c -> store.nowNext[c.id]?.firstOrNull { it.isNow() } }
    Column(modifier.card(radius = 16.dp).padding(14.dp)) {
        if (ch == null) { Centered("Pick a programme to see its details"); return@Column }
        Row(verticalAlignment = Alignment.CenterVertically) {
            RemoteImage(ch.logo, Modifier.size(28.dp), sizePx = 80)
            SpacerW(8.dp)
            T(ch.name, Modifier.weight(1f), size = 15.sp, weight = FontWeight.Bold)
        }
        SpacerH(6.dp)
        if (p != null) {
            T("${Fmt.time(p.start, h24)} – ${Fmt.time(p.end, h24)}", size = 11.sp, color = C.label, weight = FontWeight.Bold)
            T(p.title, size = 16.sp, weight = FontWeight.SemiBold)
            if (p.isNow()) { SpacerH(4.dp); GradientBar(p.progress()) }
            SpacerH(4.dp)
            T(p.description, Modifier.weight(1f), size = 12.sp, color = C.dim, maxLines = 3)
        } else Box(Modifier.weight(1f)) { T("No guide information", size = 12.sp, color = C.dim) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Watch", { if (store.current.value?.id != ch.id) store.play(ch); onWatch() }, icon = Icons.Filled.Fullscreen, primary = true)
            if (store.current.value != null) Pill("Stop", { store.stop(); PlayerHost.stop() }, icon = Icons.Filled.Stop)
        }
    }
}

@Composable
private fun GuideRow(
    ch: Channel, progs: List<Programme>?, start: Long, end: Long, chW: Dp, lineW: Dp,
    playing: Boolean, onPick: (Programme?) -> Unit,
) {
    val span = (end - start).toFloat()
    Row(Modifier.fillMaxWidth().height(52.dp)) {
        Row(
            Modifier.width(chW - 6.dp).fillMaxHeight().card(radius = 10.dp, highlighted = playing).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RemoteImage(ch.logo, Modifier.size(28.dp), sizePx = 80)
            SpacerW(6.dp)
            T(ch.name, size = 12.sp, weight = FontWeight.SemiBold, maxLines = 2)
        }
        SpacerW(6.dp)
        Box(Modifier.width(lineW).fillMaxHeight()) {
            val visible = progs?.filter { it.end > start && it.start < end }.orEmpty()
            if (visible.isEmpty()) {
                Focusable({ onPick(null) }, Modifier.fillMaxSize(), radius = 10.dp) {
                    Box(Modifier.fillMaxSize().background(C.surface).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
                        T(if (progs == null) "Loading…" else "No information", size = 12.sp, color = C.dim)
                    }
                }
            } else for (p in visible) {
                val s = maxOf(p.start, start); val e = minOf(p.end, end)
                val x = lineW * ((s - start) / span)
                val w = lineW * ((e - s) / span)
                val now = p.isNow()
                Focusable({ onPick(p) }, Modifier.offset(x = x).width(w - 3.dp).fillMaxHeight(), radius = 10.dp, selected = now && playing) { f ->
                    Column(
                        Modifier.fillMaxSize().background(if (now) C.surfaceHigh else C.surface).padding(horizontal = 8.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        T(p.title, size = 12.sp, weight = if (now) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (f || now) Color.White else Color.White.copy(alpha = 0.75f))
                        if (now) { SpacerH(3.dp); GradientBar(p.progress(), height = 2.dp) }
                    }
                }
            }
        }
    }
}
