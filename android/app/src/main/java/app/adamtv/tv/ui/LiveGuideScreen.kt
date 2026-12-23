package app.adamtv.tv.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.adamtv.tv.data.Category
import app.adamtv.tv.data.Channel
import app.adamtv.tv.data.Library
import app.adamtv.tv.data.LiveStore
import app.adamtv.tv.data.Prefs
import app.adamtv.tv.data.Programme
import app.adamtv.tv.player.PlayerHost
import kotlinx.coroutines.delay

private const val HALF_HOUR = 30 * 60 * 1000L

sealed class GuideMode {
    /** The Live TV Guide tab. [showPreview] is false while full screen covers it (one video view per player). */
    data class Browse(val showPreview: Boolean, val focusKey: Int) : GuideMode()
    /** Choosing a channel for a multiview screen. */
    data class Pick(val title: String, val note: String?) : GuideMode()
}

/**
 * Live TV and the guide in one screen, like a standard TV guide: groups on the left, a fixed
 * preview + programme details on top, the channel grid below. OK on a channel plays it in the
 * preview; OK again (or a double press) goes full screen.
 */
@Composable
fun LiveGuide(
    store: LiveStore,
    mode: GuideMode,
    onPick: (Channel) -> Unit,
    onFullscreen: (List<Channel>) -> Unit,
    onCancel: () -> Unit = {},
) {
    val pick = mode is GuideMode.Pick
    val groupEntry = LocalGroupEntry.current
    var category by rememberSaveable(pick) { mutableStateOf(LiveStore.ALL) }
    var search by rememberSaveable(pick) { mutableStateOf("") }
    var unlock by remember { mutableStateOf<Category?>(null) }
    var windowStart by remember { mutableLongStateOf(System.currentTimeMillis() / HALF_HOUR * HALF_HOUR) }
    // The guide moves on with the clock, unless you've moved it to another time.
    LaunchedEffect(Unit) {
        var shown = windowStart
        while (true) {
            delay(30_000)
            val slot = System.currentTimeMillis() / HALF_HOUR * HALF_HOUR
            if (slot != shown) { if (windowStart == shown) windowStart = slot; shown = slot }
        }
    }
    // Read only inside Details: every D-pad press changes it, and reading it here redrew the whole
    // guide (every visible row) on each press, which is what made fast scrolling stutter.
    val details = remember { mutableStateOf<Pair<Channel, Programme?>?>(null) }
    val favs by Library.favorites
    val all by store.channels
    val list = remember(all, category, search, favs, Prefs.channelSort, Prefs.hiddenCategories, Prefs.unlocked.value, Prefs.lockedCategories) {
        // Search looks through every channel, not just the group that happens to be selected.
        store.list(if (search.isNotBlank()) LiveStore.ALL else category, search)
    }
    val counts = remember(all) { all.groupingBy { it.categoryId }.eachCount() }
    val hours = Prefs.guideHours.coerceIn(1, 6)
    val windowEnd = windowStart + hours * 3_600_000L
    val h24 = Fmt.is24()
    val epg = store.epgVersion.intValue
    val current = store.current.value
    val currentFr = remember { FocusRequester() }
    val firstFr = remember { FocusRequester() }
    val startIndex = remember(list) { list.indexOfFirst { it.id == current?.id }.coerceAtLeast(0) }
    val listState = rememberLazyListState(maxOf(0, startIndex - 2))
    var jump by remember { mutableStateOf(0) }
    LaunchedEffect(jump) {
        if (jump > 0) { delay(120); runCatching { listState.scrollToItem(0) }; delay(80); runCatching { firstFr.requestFocus() } }
    }

    // Opening the guide: start at the playing channel. The list or the playing channel often
    // arrive a moment after the screen is built, so the initial index alone left it at channel 1.
    var placed by remember { mutableStateOf(false) }
    val currentId = current?.id
    LaunchedEffect(list, currentId) {
        if (placed || pick || list.isEmpty() || currentId == null) return@LaunchedEffect
        placed = true
        val i = list.indexOfFirst { it.id == currentId }
        if (i >= 0 && listState.layoutInfo.visibleItemsInfo.none { it.key == currentId }) {
            runCatching { listState.scrollToItem(maxOf(0, i - 2)) }
        }
    }
    var toCurrent by remember { mutableStateOf(0) }
    LaunchedEffect(toCurrent) {
        if (toCurrent > 0) {
            val i = list.indexOfFirst { it.id == store.current.value?.id }
            if (i >= 0) { runCatching { listState.scrollToItem(maxOf(0, i - 2)) }; delay(80); runCatching { currentFr.requestFocus() } }
        }
    }

    // Group previewed from the sidebar: show it from the top.
    var previewed by remember { mutableStateOf(0) }
    LaunchedEffect(previewed) { if (previewed > 0) runCatching { listState.scrollToItem(0) } }

    if (pick) BackHandler(onBack = onCancel)

    fun activate(ch: Channel) {
        if (pick) { onPick(ch); return }
        if (current?.id == ch.id) onFullscreen(list) else store.play(ch)
    }

    // Coming back from full screen: put focus back on the playing channel.
    val focusKey = (mode as? GuideMode.Browse)?.focusKey ?: 0
    LaunchedEffect(focusKey) {
        if (focusKey > 0) {
            val i = list.indexOfFirst { it.id == store.current.value?.id }
            if (i >= 0) { listState.scrollToItem(maxOf(0, i - 2)); delay(80); runCatching { currentFr.requestFocus() } }
        }
    }
    if (pick) LaunchedEffect(Unit) { delay(120); runCatching { (if (list.any { it.id == current?.id }) currentFr else firstFr).requestFocus() } }
    // "Find channel" from Sports: show the channels whose names match the game's TV network.
    val find = store.pendingSearch.value
    LaunchedEffect(find) {
        if (find != null && !pick) {
            category = LiveStore.ALL; search = find; store.pendingSearch.value = null
            delay(200); runCatching { firstFr.requestFocus() }
        }
    }

    // Hold Back: the channel in the preview goes back to full screen, wherever the cursor is
    // (the grid, the groups or the main menu). Off while full screen already covers the guide.
    fun enlarge(): Boolean {
        val ch = store.current.value ?: return false
        onFullscreen(if (list.any { it.id == ch.id }) list else store.list(LiveStore.ALL, ""))
        return true
    }
    val onHold by rememberUpdatedState(::enlarge)
    val canEnlarge = (mode as? GuideMode.Browse)?.showPreview == true
    DisposableEffect(canEnlarge) {
        if (canEnlarge) HoldBack.action = { onHold() }
        onDispose { if (canEnlarge) HoldBack.action = null }
    }
    Row(Modifier.fillMaxSize().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CategorySidebar(
            "Groups", store.visibleCategories(), category, LiveStore.ALL, LiveStore.FAV, counts,
            isLocked = store::isLocked, onSelect = { category = it; jump++ }, onUnlock = { unlock = it }, width = 190.dp,
            onMove = { id, d -> Prefs.moveCategory("live", store.categories.value, id, d) },
            onPreview = { category = it; previewed++ },
            onRight = {
                // Into the guide: the playing channel if it's in this group, otherwise the first channel.
                val vis = listState.layoutInfo.visibleItemsInfo
                when {
                    list.isEmpty() -> false
                    vis.any { it.key == store.current.value?.id } -> runCatching { currentFr.requestFocus() }.isSuccess
                    list.any { it.id == store.current.value?.id } -> { toCurrent++; true }   // scrolls to it, then focuses it
                    vis.any { it.key == list.first().id } -> runCatching { firstFr.requestFocus() }.isSuccess
                    else -> { jump++; true }   // scrolls to the top, then focuses the first channel
                }
            },
        )
        Column(Modifier.weight(1f).fillMaxHeight()) {
            if (mode is GuideMode.Pick) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        T(mode.title, size = 22.sp, weight = FontWeight.Bold)
                        T(mode.note ?: "Pick any live channel. Back to cancel.", size = 13.sp, color = if (mode.note != null) C.warn else C.dim, maxLines = 2)
                    }
                    Pill("Cancel", onCancel, icon = Icons.Filled.Close)
                }
            } else {
                // Fixed-height preview + details, so the grid never changes size.
                Row(Modifier.fillMaxWidth().height(160.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.fillMaxHeight().width(284.dp).clip(RoundedCornerShape(14.dp)).background(Color.Black)) {
                        val show = (mode as GuideMode.Browse).showPreview
                        if (current != null && show) {
                            PlayerSurface(Modifier.fillMaxSize(), handoff = true)
                            PreviewStatus()
                        } else if (current == null) Centered("Press OK on a channel to preview it. Press OK again for full screen.")
                    }
                    Details(store, details, h24, Modifier.weight(1f).fillMaxHeight()) { onFullscreen(list) }
                }
            }
            SpacerH(8.dp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                TvTextField(search, { search = it }, "Search all channels", Modifier.width(230.dp), leading = true)
                SpacerW(8.dp)
                Pill("Earlier", { windowStart -= 3_600_000L }, icon = Icons.Filled.ChevronLeft)
                SpacerW(6.dp)
                Pill("Now", { windowStart = System.currentTimeMillis() / HALF_HOUR * HALF_HOUR })
                SpacerW(6.dp)
                Pill("Later", { windowStart += 3_600_000L }, icon = Icons.Filled.ChevronRight)
                Box(Modifier.weight(1f))
                val ping = store.serverPing.value
                Badge("Server " + (ping?.let { "${it}ms" } ?: "–"), pingColor(ping))
                SpacerW(6.dp)
                val scanning by store.scanning
                Focusable({ if (scanning) store.stopScan() else store.scan(list) }, Modifier.size(40.dp), radius = 12.dp) {
                    Box(Modifier.fillMaxSize().card(radius = 12.dp), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.NetworkCheck, tint = if (scanning) C.cyan else C.text, size = 18.dp)
                    }
                }
            }
            if (store.scanning.value) { SpacerH(4.dp); GradientBar(store.scanProgress.value) }
            SpacerH(6.dp)
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val chW = 210.dp
                val lineW = maxWidth - chW - 6.dp
                Column {
                    Row(Modifier.padding(start = chW + 6.dp)) {
                        for (i in 0 until hours * 2) {
                            T(Fmt.time(windowStart + i * HALF_HOUR, h24), Modifier.width(lineW / (hours * 2)), size = 11.sp, color = C.label, weight = FontWeight.Bold)
                        }
                    }
                    SpacerH(4.dp)
                    when {
                        store.loading.value -> Centered("Loading channels…")
                        store.error.value != null -> Centered(store.error.value!!)
                        list.isEmpty() -> Centered(if (category == LiveStore.FAV) "No favorites yet. Long-press OK on a channel to add it." else "No channels")
                        else -> LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            items(list, key = { it.id }) { ch ->
                                // Short wait first: rows the cursor races past are dropped before they download anything.
                                LaunchedEffect(ch.id, windowStart, windowEnd, epg) { delay(250); store.loadSchedule(ch, windowStart, windowEnd) }
                                val playing = current?.id == ch.id
                                val isFirst = ch.id == list.first().id
                                val fr: Modifier = Modifier
                                    // ◀ from a channel goes to its own group in the sidebar. Left to
                                    // itself, focus jumped to whichever group sat level with the row
                                    // (and previewed it).
                                    .onPreviewKeyEvent { e ->
                                        e.type == KeyEventType.KeyDown && e.key == Key.DirectionLeft &&
                                            groupEntry != null && runCatching { groupEntry.requestFocus() }.isSuccess
                                    }
                                    .then(if (playing) Modifier.focusRequester(currentFr) else Modifier)
                                    .then(if (isFirst) Modifier.focusRequester(firstFr) else Modifier)
                                GuideRow(
                                    store, ch, store.schedule(ch.id), windowStart, windowEnd, chW, lineW, playing, h24, fr,
                                    onActivate = { activate(ch) },
                                    onFocusProgramme = { p -> details.value = ch to p },
                                    onSelectFuture = { p -> details.value = ch to p },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    unlock?.let { c ->
        PinDialog("Enter PIN to open ${c.name}") { pin ->
            if (pin != null && Prefs.checkPin(pin)) { Prefs.unlocked.value = true; category = c.id; jump++ }
            unlock = null
        }
    }
}

/** Player messages over the preview. Its own composable, so player updates redraw only this. */
@Composable
private fun PreviewStatus() {
    Box(Modifier.fillMaxSize()) {
        val err = PlayerHost.error.value
        if (err != null) T(err, Modifier.align(Alignment.Center).padding(10.dp), size = 12.sp, maxLines = 3)
        else if (PlayerHost.buffering.value) T("Loading…", Modifier.align(Alignment.Center), color = C.dim)
        PlayerHost.quality.value?.let { q -> Box(Modifier.align(Alignment.TopEnd).padding(6.dp)) { Badge(q, C.cyan) } }
    }
}

@Composable
private fun Details(store: LiveStore, selState: androidx.compose.runtime.State<Pair<Channel, Programme?>?>, h24: Boolean, modifier: Modifier, onWatch: () -> Unit) {
    val sel = selState.value
    val ch = sel?.first ?: store.current.value
    val p = sel?.second ?: ch?.let { c -> (store.schedule(c.id) ?: nowNext(store, c.id)).firstOrNull { it.isNow() } }
    Column(modifier.card(radius = 14.dp).padding(12.dp)) {
        if (ch == null) { Centered("Move through the guide to see what's on"); return@Column }
        Row(verticalAlignment = Alignment.CenterVertically) {
            RemoteImage(ch.logo, Modifier.size(26.dp), sizePx = 80)
            SpacerW(8.dp)
            if (ch.num.isNotBlank()) { T(ch.num, size = 14.sp, color = C.label, weight = FontWeight.Bold); SpacerW(6.dp) }
            T(ch.name, Modifier.weight(1f), size = 15.sp, weight = FontWeight.Bold)
            if (Library.isFavorite(ch.id)) Icon(Icons.Filled.Star, tint = C.warn, size = 14.dp)
        }
        SpacerH(6.dp)
        if (p != null) {
            T("${Fmt.time(p.start, h24)} – ${Fmt.time(p.end, h24)}", size = 11.sp, color = C.label, weight = FontWeight.Bold)
            T(p.title, size = 16.sp, weight = FontWeight.SemiBold)
            if (p.isNow()) { SpacerH(4.dp); GradientBar(p.progress()) }
            SpacerH(4.dp)
            T(p.description, Modifier.weight(1f), size = 12.sp, color = C.dim, maxLines = 4)
        } else Box(Modifier.weight(1f)) { T("No guide information", size = 12.sp, color = C.dim) }
        if (store.current.value?.id == ch.id) T("Press OK again on this channel for full screen", size = 11.sp, color = C.dim)
    }
}

@Composable
private fun GuideRow(
    store: LiveStore, ch: Channel, progs: List<Programme>?, start: Long, end: Long, chW: Dp, lineW: Dp,
    playing: Boolean, h24: Boolean, fr: Modifier,
    onActivate: () -> Unit, onFocusProgramme: (Programme?) -> Unit, onSelectFuture: (Programme) -> Unit,
) {
    val span = (end - start).toFloat()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val toggleFav = {
        Library.toggleFavorite(ch.id)
        android.widget.Toast.makeText(ctx,
            if (Library.isFavorite(ch.id)) "${ch.name} added to Favorites" else "${ch.name} removed from Favorites",
            android.widget.Toast.LENGTH_SHORT).show()
    }
    val menuFav = Modifier.onPreviewKeyEvent { e ->
        if (e.type == KeyEventType.KeyDown && e.key == Key.Menu) { toggleFav(); true } else false
    }
    Library.qualityVersion.value
    var focusedCell by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(36.dp)) {
        Focusable(
            onActivate, Modifier.width(chW).fillMaxHeight().then(menuFav).then(fr),
            onLongClick = toggleFav, selected = playing, radius = 10.dp,
            // No extra guide download per press here: the row's own schedule (loaded once the cursor
            // settles) fills in the details too.
            onFocus = { focusedCell = it; if (it) { onFocusProgramme(progs?.firstOrNull { p -> p.isNow() }); store.focusProbe(ch) } },
        ) {
            // One compact line per channel so more fit on screen.
            Row(Modifier.fillMaxSize().background(if (playing) Color.Transparent else C.surface).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (Prefs.showNumbers && ch.num.isNotBlank()) { T(ch.num, Modifier.widthIn(min = 28.dp), size = 11.sp, color = C.dim, weight = FontWeight.SemiBold) }
                if (Prefs.showLogos) { RemoteImage(ch.logo, Modifier.size(24.dp), sizePx = 64); SpacerW(6.dp) }
                Box(Modifier.weight(1f).clipToBounds()) { T(ch.name, marquee(focusedCell), size = 12.sp, weight = FontWeight.SemiBold) }
                if (Library.isFavorite(ch.id)) { SpacerW(3.dp); Icon(Icons.Filled.Star, tint = C.warn, size = 10.dp) }
                if (Prefs.showBadges) {
                    Library.quality(ch.id)?.let { SpacerW(4.dp); Badge(it.substringBefore(" "), C.cyan) }
                    store.probe(ch.id)?.let { ms -> SpacerW(4.dp); Badge(if (ms < 0) "off" else "${ms}", pingColor(ms)) }
                }
            }
        }
        Box(Modifier.padding(start = 6.dp).width(lineW).fillMaxHeight()) {
            val visible = progs?.filter { it.end > start && it.start < end }.orEmpty()
            if (visible.isEmpty()) {
                Focusable(onActivate, Modifier.fillMaxSize().then(menuFav), onLongClick = toggleFav, radius = 10.dp, onFocus = { if (it) onFocusProgramme(null) }) {
                    Box(Modifier.fillMaxSize().background(C.surface).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
                        T(if (progs == null) "Loading…" else ch.name, size = 12.sp, color = C.dim)
                    }
                }
            } else for (p in visible) {
                val s = maxOf(p.start, start); val e = minOf(p.end, end)
                val x = lineW * ((s - start) / span)
                val w = lineW * ((e - s) / span)
                val now = p.isNow()
                val past = p.end <= System.currentTimeMillis()
                Focusable(
                    { if (now || past) onActivate() else onSelectFuture(p) },
                    Modifier.offset(x = x).width(maxOf(w - 3.dp, 8.dp)).fillMaxHeight().then(menuFav),
                    onLongClick = toggleFav, radius = 10.dp, selected = now && playing,
                    onFocus = { if (it) onFocusProgramme(p) },
                ) { f ->
                    Column(
                        Modifier.fillMaxSize().background(if (now) C.surfaceHigh else C.surface).padding(horizontal = 8.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        T(p.title, marquee(f), size = 12.sp, weight = if (now) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (f || now) C.text else C.text.copy(alpha = if (past) 0.45f else 0.75f))
                        if (now && Prefs.showProgress) { SpacerH(3.dp); GradientBar(p.progress(), height = 2.dp) }
                    }
                }
            }
        }
    }
}
