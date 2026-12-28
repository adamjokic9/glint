package app.adamtv.tv.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.adamtv.tv.BuildConfig
import app.adamtv.tv.Updater
import app.adamtv.tv.data.AccountInfo
import app.adamtv.tv.data.Accounts
import app.adamtv.tv.data.Category
import app.adamtv.tv.data.DiskCache
import app.adamtv.tv.data.Library
import app.adamtv.tv.data.LiveStore
import app.adamtv.tv.data.Movie
import app.adamtv.tv.data.Prefs
import app.adamtv.tv.data.Series
import app.adamtv.tv.data.VodStore
import app.adamtv.tv.player.PlayerHost
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private val sections = listOf(
    "playlists" to "Playlists", "general" to "General", "appearance" to "Appearance", "live" to "Live TV", "groups" to "Groups",
    "vod" to "Movies & Series", "guide" to "TV Guide", "sports" to "Sports", "player" to "Player", "parental" to "Parental control", "storage" to "Storage",
    "about" to "About & updates",
)

@Composable
fun SettingsScreen(
    live: LiveStore, movies: VodStore<Movie>, series: VodStore<Series>, account: AccountInfo?,
    onAddPlaylist: () -> Unit,
) {
    var section by rememberSaveable { mutableStateOf("playlists") }
    Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        // Scrolls (and follows the focus) so the last sections are never cut off at the bottom of the TV.
        LazyColumn(Modifier.width(220.dp).fillMaxHeight().card(radius = 20.dp), contentPadding = PaddingValues(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item { T("Settings", Modifier.padding(start = 10.dp, top = 6.dp, bottom = 8.dp), size = 22.sp, weight = FontWeight.Bold) }
            for ((id, name) in sections) item(key = id) {
                Focusable({ section = id }, Modifier.fillMaxWidth().height(36.dp), selected = section == id, radius = 10.dp,
                    onFocus = { if (it) section = id }) {
                    T(name, Modifier.padding(horizontal = 12.dp), size = 14.sp, weight = if (section == id) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            when (section) {
                "playlists" -> PlaylistsPane(account, onAddPlaylist)
                "general" -> GeneralPane()
                "appearance" -> AppearancePane()
                "live" -> LivePane(live)
                "groups" -> GroupsPane(live, movies, series)
                "vod" -> VodPane()
                "guide" -> GuidePane(live)
                "sports" -> SportsPane()
                "player" -> PlayerPane()
                "parental" -> ParentalPane()
                "storage" -> StoragePane(live)
                "about" -> AboutPane()
            }
        }
    }
}

@Composable
private fun Pane(content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(4.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
}

@Composable
fun SettingRow(title: String, value: String? = null, subtitle: String? = null, onClick: () -> Unit) {
    Focusable(onClick, Modifier.fillMaxWidth().height(if (subtitle != null) 62.dp else 50.dp), radius = 12.dp) {
        Row(Modifier.fillMaxSize().card(radius = 12.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                T(title, size = 15.sp, weight = FontWeight.Medium)
                if (subtitle != null) T(subtitle, size = 12.sp, color = C.dim, maxLines = 1)
            }
            if (value != null) T(value, size = 14.sp, color = C.label, weight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun ToggleRow(title: String, on: Boolean, subtitle: String? = null, onChange: (Boolean) -> Unit) =
    SettingRow(title, if (on) "On" else "Off", subtitle) { onChange(!on) }

@Composable
fun ChoiceRow(title: String, options: List<Pair<String, String>>, value: String, subtitle: String? = null, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    SettingRow(title, options.firstOrNull { it.first == value }?.second ?: value, subtitle) { open = true }
    if (open) ChoiceDialog(title, options, value, onChange) { open = false }
}

@Composable
private fun TextRow(title: String, value: String, placeholder: String, onChange: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    Column(Modifier.fillMaxWidth().card(radius = 12.dp).padding(12.dp)) {
        T(title, size = 15.sp, weight = FontWeight.Medium)
        SpacerH(6.dp)
        TvTextField(text, { text = it }, placeholder, Modifier.fillMaxWidth(), onDone = { onChange(text.trim()) })
    }
}

// MARK: Panes

@Composable
private fun PlaylistsPane(account: AccountInfo?, onAdd: () -> Unit) {
    var removing by remember { mutableStateOf<String?>(null) }
    val active = Accounts.active.value
    Pane {
        item { Caption("Playlists") }
        items(Accounts.list.toList(), key = { it.id }) { a ->
            val on = a.id == active?.id
            Focusable({ Accounts.switchTo(a.id) }, Modifier.fillMaxWidth().height(66.dp), onLongClick = { removing = a.id }, selected = on, radius = 12.dp) {
                Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        T(a.name, size = 15.sp, weight = FontWeight.SemiBold)
                        T("${a.credentials.username} @ ${a.credentials.server}", size = 12.sp, color = C.dim)
                    }
                    if (on) { Icon(Icons.Filled.CheckCircle, tint = C.cyan, size = 18.dp); SpacerW(6.dp); T("Active", size = 12.sp, color = C.cyan, weight = FontWeight.Bold) }
                }
            }
        }
        item { Pill("Add playlist", onAdd, icon = Icons.Filled.Add, primary = true) }
        item { T("Press OK to switch. Long-press OK to remove a playlist.", size = 12.sp, color = C.dim) }
        if (account != null) {
            item { SpacerH(8.dp); Caption("Account") }
            item { SettingRow("Status", account.status.ifBlank { "Active" }) {} }
            item { SettingRow("Expires", account.expiry?.let { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it)) } ?: "Never") {} }
            item { SettingRow("Connections allowed", account.maxConnections.toString()) {} }
        }
    }
    removing?.let { id ->
        val name = Accounts.list.firstOrNull { it.id == id }?.name.orEmpty()
        ChoiceDialog("Remove $name?", listOf("yes" to "Remove playlist", "no" to "Cancel"), "no",
            { if (it == "yes") Accounts.remove(id) }) { removing = null }
    }
}

private val screens = listOf("home" to "Home", "live" to "Live TV Guide", "movies" to "Movies", "series" to "Series", "sports" to "Sports", "history" to "History")

private val refreshChoices = listOf("0" to "Off", "1" to "Every hour", "2" to "Every 2 hours", "3" to "Every 3 hours",
    "6" to "Every 6 hours", "12" to "Every 12 hours", "24" to "Every day")

@Composable
private fun GeneralPane() = Pane {
    item { Caption("General") }
    item { ChoiceRow("Open on", screens, Prefs.startupScreen) { Prefs.startupScreen = it } }
    item { ToggleRow("Play last channel on start", Prefs.autoplayLast) { Prefs.autoplayLast = it } }
    item { ToggleRow("Update playlist on start", Prefs.refreshOnStart, "Off opens faster using the saved list") { Prefs.refreshOnStart = it } }
    item {
        ChoiceRow("Update playlist automatically", refreshChoices, Prefs.playlistRefreshHours.toString(),
            "Reloads channels, movies and series while ATV is open") { Prefs.playlistRefreshHours = it.toInt() }
    }
    item {
        ChoiceRow("Update TV guide automatically", refreshChoices, Prefs.epgRefreshHours.toString(),
            "Also updates every time ATV starts") { Prefs.epgRefreshHours = it.toInt() }
    }
    item { ChoiceRow("Time format", listOf("system" to "System", "h12" to "12-hour", "h24" to "24-hour"), Prefs.timeFormat) { Prefs.timeFormat = it } }
}

/** Same themes and colour names as the Mac app. */
@Composable
private fun AppearancePane() {
    val cur = C.palette.value
    var editing by remember { mutableStateOf<String?>(null) }
    Pane {
        item { Caption("Theme") }
        items(Presets.chunked(4).size) { r ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (p in Presets.chunked(4)[r]) {
                    Focusable({ applyTheme(p) }, Modifier.weight(1f).height(72.dp), selected = cur.name == p.name, radius = 14.dp) {
                        Column(Modifier.fillMaxSize().padding(3.dp).clip(RoundedCornerShape(11.dp)).background(p.bg).padding(10.dp),
                            verticalArrangement = Arrangement.SpaceBetween) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                T(p.name, Modifier.weight(1f), size = 14.sp, weight = FontWeight.SemiBold, color = p.text)
                                if (cur.name == p.name) T("✓", size = 14.sp, weight = FontWeight.Bold, color = p.hi1)
                            }
                            Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50))
                                .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(p.hi1, p.hi2))))
                        }
                    }
                }
            }
        }
        item { SpacerH(6.dp); Caption("Custom colours") }
        item { ColourRow("Highlight", cur.hi1) { editing = "hi1" } }
        item { ColourRow("Second highlight", cur.hi2) { editing = "hi2" } }
        item { ColourRow("Background", cur.bg) { editing = "bg" } }
        item { ColourRow("Text", cur.text) { editing = "text" } }
        item { SettingRow("Reset", "Ocean", "Back to the standard colours") { applyTheme(Presets[0]) } }
    }
    editing?.let { field ->
        val now = when (field) { "hi1" -> cur.hi1; "hi2" -> cur.hi2; "bg" -> cur.bg; else -> cur.text }
        SwatchDialog(now, { c ->
            val n = cur.copy(name = "Custom")
            applyTheme(when (field) { "hi1" -> n.copy(hi1 = c); "hi2" -> n.copy(hi2 = c); "bg" -> n.copy(bg = c); else -> n.copy(text = c) })
        }) { editing = null }
    }
}

@Composable
private fun ColourRow(title: String, colour: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    Focusable(onClick, Modifier.fillMaxWidth().height(50.dp), radius = 12.dp) {
        Row(Modifier.fillMaxSize().card(radius = 12.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            T(title, Modifier.weight(1f), size = 15.sp, weight = FontWeight.Medium)
            T("#" + colour.toHex(), size = 13.sp, color = C.dim)
            SpacerW(10.dp)
            Box(Modifier.size(26.dp).clip(RoundedCornerShape(50)).background(colour).border(1.dp, C.stroke, RoundedCornerShape(50)))
        }
    }
}

private val swatches = (Presets.flatMap { listOf(it.bg, it.hi1, it.hi2, it.text) } +
    listOf("000000", "1A1F2E", "22C55E", "F97316").mapNotNull { parseHex(it) }).distinct()

/** Colour picker for the remote: a grid of swatches plus a hex box. */
@Composable
private fun SwatchDialog(current: androidx.compose.ui.graphics.Color, onPick: (androidx.compose.ui.graphics.Color) -> Unit, onDismiss: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        val first = remember { androidx.compose.ui.focus.FocusRequester() }
        var hexText by remember { mutableStateOf(current.toHex()) }
        Column(Modifier.width(420.dp).clip(RoundedCornerShape(20.dp)).background(C.panel)
            .border(1.dp, C.stroke, RoundedCornerShape(20.dp)).padding(16.dp)) {
            T("Pick a colour", size = 18.sp, weight = FontWeight.Bold)
            SpacerH(10.dp)
            val start = swatches.indexOf(current).coerceAtLeast(0)
            for (row in swatches.chunked(6).withIndex()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((j, c) in row.value.withIndex()) {
                        val idx = row.index * 6 + j
                        Focusable({ onPick(c); onDismiss() },
                            Modifier.size(54.dp, 40.dp).then(if (idx == start) Modifier.focusRequester(first) else Modifier),
                            selected = c == current, radius = 10.dp) {
                            Box(Modifier.fillMaxSize().padding(4.dp).clip(RoundedCornerShape(7.dp)).background(c)
                                .border(1.dp, C.stroke, RoundedCornerShape(7.dp)))
                        }
                    }
                }
                SpacerH(8.dp)
            }
            T("Or type a hex colour, then OK", size = 12.sp, color = C.dim)
            SpacerH(6.dp)
            TvTextField(hexText, { hexText = it.take(7) }, "e.g. 5EE7FF", Modifier.fillMaxWidth(),
                onDone = { parseHex(hexText.trim())?.let { onPick(it); onDismiss() } })
        }
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(80); runCatching { first.requestFocus() } }
    }
}

@Composable
private fun LivePane(live: LiveStore) = Pane {
    item { Caption("Live TV") }
    item {
        ChoiceRow("Stream format", listOf("ts" to "MPEG-TS (recommended)", "m3u8" to "HLS (m3u8)"), Prefs.streamFormat,
            "Try HLS if channels stutter") { Prefs.streamFormat = it; live.current.value?.let { ch -> PlayerHost.play(live.api.liveUrl(ch), true) } }
    }
    item { ChoiceRow("Sort channels", listOf("provider" to "Provider order", "name" to "Name", "number" to "Number"), Prefs.channelSort) { Prefs.channelSort = it } }
    item { ToggleRow("Show channel numbers", Prefs.showNumbers) { Prefs.showNumbers = it } }
    item { ToggleRow("Show channel logos", Prefs.showLogos) { Prefs.showLogos = it } }
    item { ToggleRow("Show programme progress", Prefs.showProgress) { Prefs.showProgress = it } }
    item { ToggleRow("Show quality and ping badges", Prefs.showBadges) { Prefs.showBadges = it } }
}

@Composable
private fun GroupsPane(live: LiveStore, movies: VodStore<Movie>, series: VodStore<Series>) {
    var kind by rememberSaveable { mutableStateOf("live") }
    LaunchedEffect(kind) { if (kind == "vod") movies.load(); if (kind == "series") series.load() }
    val cats: List<Category> = when (kind) {
        "vod" -> movies.categories.value
        "series" -> series.categories.value
        else -> live.categories.value
    }
    val ordered = Prefs.ordered(kind, cats)
    var pin by remember { mutableStateOf(false) }
    var unlocking by remember { mutableStateOf<String?>(null) }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    // The row being moved, and which arrow you used, so the list follows it and focus stays on it.
    var moved by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var moveTick by remember { mutableStateOf(0) }
    val upFr = remember { androidx.compose.ui.focus.FocusRequester() }
    val downFr = remember { androidx.compose.ui.focus.FocusRequester() }
    fun move(i: Int, d: Int) {
        val j = i + d
        if (j !in ordered.indices) return
        val keys = ordered.map { "$kind:${it.id}" }.toMutableList()
        moved = keys[i] to d
        java.util.Collections.swap(keys, i, j)
        Prefs.categoryOrder = Prefs.categoryOrder.filter { !it.startsWith("$kind:") } + keys
        moveTick++
    }
    LaunchedEffect(moveTick) {
        val m = moved ?: return@LaunchedEffect
        val idx = Prefs.ordered(kind, cats).indexOfFirst { "$kind:${it.id}" == m.first }
        if (idx < 0) return@LaunchedEffect
        val header = 3
        listState.animateScrollToItem(maxOf(0, header + idx - 3))
        runCatching { (if (m.second < 0) upFr else downFr).requestFocus() }
    }
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item { Caption("Groups") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((id, name) in listOf("live" to "Live TV", "vod" to "Movies", "series" to "Series")) {
                    Focusable({ kind = id }, Modifier.height(38.dp), selected = kind == id, radius = 50.dp) {
                        T(name, Modifier.padding(horizontal = 16.dp), size = 14.sp, weight = FontWeight.SemiBold)
                    }
                }
            }
        }
        item { T("Hide groups you never watch, lock them behind your PIN, or move them up and down.", size = 12.sp, color = C.dim) }
        if (cats.isEmpty()) item { T("Loading groups…", color = C.dim) }
        items(ordered.size, key = { "$kind:${ordered[it].id}" }) { i ->
            val c = ordered[i]
            val key = "$kind:${c.id}"
            val hidden = Prefs.isHidden(key)
            val locked = key in Prefs.lockedCategories
            Row(Modifier.fillMaxWidth().height(50.dp).card(radius = 12.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                T(c.name, Modifier.weight(1f), size = 14.sp, color = if (hidden) C.dim else C.text)
                IconButton(if (hidden) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, if (hidden) C.dim else C.text) {
                    Prefs.hiddenCategories = if (hidden) Prefs.hiddenCategories - key else Prefs.hiddenCategories + key
                }
                IconButton(if (locked) Icons.Filled.Lock else Icons.Filled.LockOpen, if (locked) C.warn else C.dim) {
                    if (!Prefs.hasPin) pin = true
                    else if (locked && !Prefs.unlocked.value) unlocking = key   // taking a lock off needs the PIN
                    else Prefs.lockedCategories = if (locked) Prefs.lockedCategories - key else Prefs.lockedCategories + key
                }
                val isMoved = moved?.first == key
                IconButton(Icons.Filled.ArrowUpward, C.text, if (isMoved) Modifier.focusRequester(upFr) else Modifier) { move(i, -1) }
                IconButton(Icons.Filled.ArrowDownward, C.text, if (isMoved) Modifier.focusRequester(downFr) else Modifier) { move(i, 1) }
            }
        }
        item { Pill("Reset group order", { Prefs.categoryOrder = Prefs.categoryOrder.filter { !it.startsWith("$kind:") } }) }
    }
    unlocking?.let { key ->
        PinDialog("Enter your PIN to unlock this group") { p ->
            if (p != null && Prefs.checkPin(p)) Prefs.lockedCategories = Prefs.lockedCategories - key
            unlocking = null
        }
    }
    if (pin) ChoiceDialog("Set a PIN first in Parental control", listOf("ok" to "OK"), "ok", {}) { pin = false }
}

@Composable
private fun IconButton(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Focusable(onClick, modifier.size(38.dp), radius = 10.dp) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Icon(icon, tint = tint, size = 18.dp) }
    }
}

@Composable
private fun GuidePane(live: LiveStore) = Pane {
    item { Caption("TV Guide") }
    item {
        ChoiceRow("Guide time shift", (-12..12).map { "$it" to (if (it == 0) "None" else "%+d hours".format(it)) },
            Prefs.epgShiftHours.toInt().toString(), "Fixes guides that are a few hours off") {
            Prefs.epgShiftHours = it.toFloat(); live.refreshEpg()
        }
    }
    item {
        ChoiceRow("Update TV guide automatically", refreshChoices, Prefs.epgRefreshHours.toString()) { Prefs.epgRefreshHours = it.toInt() }
    }
    item { SettingRow("Update TV guide now", subtitle = "Fetches fresh programme info for every channel") { live.refreshEpg() } }
    item { ChoiceRow("Hours shown in the guide", (1..6).map { "$it" to "$it hours" }, Prefs.guideHours.toString()) { Prefs.guideHours = it.toInt() } }
}

@Composable
private fun VodPane() {
    val scope = rememberCoroutineScope()
    val region = app.adamtv.tv.data.Trending.regionName()
    Pane {
        item { Caption("Trending") }
        item {
            T("Rows at the top of Movies and Series show what people in $region are watching right now (overall, on Netflix " +
                "and on Prime Video), only titles your playlist has. The charts come from TMDB once a day. ATV has a key built in; " +
                "you only need your own (themoviedb.org > Settings > API) if you want to use a different one.", size = 12.sp, color = C.dim, maxLines = 4)
        }
        item { ToggleRow("Show Trending row", Prefs.showTrending) { Prefs.showTrending = it } }
        item {
            ChoiceRow("Country", app.adamtv.tv.data.Trending.regions, Prefs.trendingRegion) {
                Prefs.trendingRegion = it; app.adamtv.tv.data.Trending.reset()
            }
        }
        item {
            ToggleRow("Top on Netflix row", "netflix" in Prefs.trendingServices) {
                Prefs.trendingServices = if (it) Prefs.trendingServices + "netflix" else Prefs.trendingServices - "netflix"
            }
        }
        item {
            ToggleRow("Top on Prime Video row", "prime" in Prefs.trendingServices) {
                Prefs.trendingServices = if (it) Prefs.trendingServices + "prime" else Prefs.trendingServices - "prime"
            }
        }
        item { Caption("Previews") }
        item { ToggleRow("Trailer previews", Prefs.trailerPreviews, "Rest on a poster for a moment and its trailer plays at the top") { Prefs.trailerPreviews = it } }
        item { ToggleRow("Trailer sound", Prefs.trailerSound, "Off: trailers play muted") { Prefs.trailerSound = it } }
        item { Caption("TMDB") }
        item { TextRow("Your own TMDB key (optional)", Prefs.tmdbKey, if (app.adamtv.tv.data.Trending.builtInKey.isNotEmpty()) "Leave empty to use the built-in key" else "API key (or read access token)") { Prefs.tmdbKey = it; app.adamtv.tv.data.Trending.reset() } }
        item {
            SettingRow("Refresh trending now", app.adamtv.tv.data.Trending.status.value.ifEmpty { null },
                if (!app.adamtv.tv.data.Trending.hasKey()) "Add a TMDB key first" else "Otherwise it refreshes once a day") {
                scope.launch { app.adamtv.tv.data.Trending.ensure("vod", true); app.adamtv.tv.data.Trending.ensure("series", true) }
            }
        }
    }
}

@Composable
private fun SportsPane() {
    // My teams: choose a league, then OK on a team stars it. (Moved here from the game screen,
    // where holding OK to open a game could star the first team by accident.)
    val enabled = app.adamtv.tv.data.Leagues.filter { it.id !in Prefs.sportsOff }
    var league by rememberSaveable { mutableStateOf(enabled.firstOrNull()?.id ?: "nhl") }
    if (enabled.none { it.id == league }) enabled.firstOrNull()?.let { league = it.id }
    var teams by remember { mutableStateOf<List<app.adamtv.tv.data.SportsTeam>?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(league) {
        teams = null; failed = false
        val l = app.adamtv.tv.data.LeagueById[league] ?: return@LaunchedEffect
        val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { app.adamtv.tv.data.Espn.teams(l) }.getOrNull() }
        if (r == null) failed = true
        teams = r.orEmpty()
    }
    val favs = Prefs.sportsFavorites
    Pane {
    item { Caption("My teams") }
    item { T("Star the teams you follow. They're pinned first in Sports, shown in the score strip, and get alerts. ${favs.size} starred.", size = 12.sp, color = C.dim, maxLines = 3) }
    if (enabled.isNotEmpty()) item {
        ChoiceRow("League", enabled.map { l ->
            val n = favs.count { it.startsWith(l.id + ":") }
            l.id to (if (n > 0) "${l.name} ($n)" else l.name)
        }, league, "Choose a league, then OK on a team to star it") { league = it }
    }
    val list = teams
    when {
        list == null -> item { T("Loading teams…", Modifier.padding(8.dp), size = 12.sp, color = C.dim) }
        list.isEmpty() -> item { T(if (failed) "Couldn't load the teams. Check your connection." else "No teams listed for this league.", Modifier.padding(8.dp), size = 12.sp, color = C.dim) }
        else -> for (t in list) item(key = "team-$league-${t.id}") {
            val on = "$league:${t.id}" in favs
            SettingRow(t.name, if (on) "★ My team" else "☆") { app.adamtv.tv.data.Sports.toggleFavorite(t, league) }
        }
    }
    item { Caption("Alerts") }
    item {
        ChoiceRow("Sports alerts", listOf(
            "favorites" to "My teams only",
            "all" to "My teams + close games anywhere",
            "off" to "Off",
        ), Prefs.sportsAlerts, "A banner in any tab when your team starts, a game is close, or a reminder is due") { Prefs.sportsAlerts = it }
    }
    item { Caption("OHL and QMJHL") }
    item { T("These come from TheSportsDB. Its free key lists only a few games per league each day, with no box scores or standings. A personal key from thesportsdb.com lifts the limit. (No feed covers the WHL.)", size = 12.sp, color = C.dim, maxLines = 4) }
    item { TextRow("TheSportsDB key (optional)", Prefs.sportsDbKey, "Leave empty for the free key") { Prefs.sportsDbKey = it } }
    item { Caption("Sports leagues") }
    item { T("Scores come from ESPN's free public feed. Leagues you switch off are hidden and never downloaded. Outside Sports, only the leagues alerts need are checked.", size = 12.sp, color = C.dim, maxLines = 3) }
    for (l in app.adamtv.tv.data.Leagues) item(key = "sport-" + l.id) {
        ToggleRow(l.name, l.id !in Prefs.sportsOff, l.sport) { on ->
            Prefs.sportsOff = if (on) Prefs.sportsOff - l.id else Prefs.sportsOff + l.id
        }
    }
}
}

@Composable
private fun PlayerPane() = Pane {
    item { Caption("Player") }
    item {
        ChoiceRow("Live TV buffer", listOf(2, 5, 10, 20, 30, 60).map { "$it" to "$it seconds" }, Prefs.bufferSeconds.toString(),
            "More buffer = fewer stalls, slower start. Movies and series load further ahead by themselves") { Prefs.bufferSeconds = it.toInt(); PlayerHost.reset() }
    }
    item {
        ChoiceRow("Live rewind", listOf("0" to "Off", "15" to "15 minutes", "30" to "30 minutes", "60" to "1 hour", "120" to "2 hours"), Prefs.rewindMinutes.toString(),
            "Pause and rewind the live channel you're watching. Uses up to 2 GB per half hour while you watch, less when space is short") { Prefs.rewindMinutes = it.toInt() }
    }
    item { ChoiceRow("Picture", listOf("fit" to "Fit", "fill" to "Stretch", "zoom" to "Zoom (crop)"), Prefs.aspect) { Prefs.aspect = it } }
    val langs = listOf("" to "Default", "en" to "English", "fr" to "French", "de" to "German", "es" to "Spanish", "it" to "Italian",
        "pt" to "Portuguese", "nl" to "Dutch", "ar" to "Arabic", "tr" to "Turkish", "sr" to "Serbian", "hr" to "Croatian", "bs" to "Bosnian", "pl" to "Polish")
    item { ChoiceRow("Preferred audio language", langs, Prefs.audioLanguage) { Prefs.audioLanguage = it; PlayerHost.reset() } }
    item { ChoiceRow("Preferred subtitle language", langs, Prefs.subtitleLanguage) { Prefs.subtitleLanguage = it; PlayerHost.reset() } }
    item { ToggleRow("Show subtitles by default", Prefs.subtitlesOn) { Prefs.subtitlesOn = it; PlayerHost.reset() } }
    item {
        val steps = listOf(-5000, -3000, -2000, -1500, -1000, -750, -500, -250, 0, 250, 500, 750, 1000, 1500, 2000, 3000, 5000)
        val cur = Prefs.subtitleDelayMs
        val opts = (steps + cur).distinct().sorted().map { "$it" to app.adamtv.tv.player.SubtitleDelay.label(it) }
        ChoiceRow("Subtitle timing", opts, cur.toString(),
            "Also in the player: ▼ in movies, the timing button in Live TV") { app.adamtv.tv.player.SubtitleDelay.set(it.toInt()) }
    }
    item { ChoiceRow("Skip back", listOf(5, 10, 15, 30).map { "$it" to "$it seconds" }, Prefs.seekBack.toString()) { Prefs.seekBack = it.toInt(); PlayerHost.reset() } }
    item { ChoiceRow("Skip forward", listOf(10, 15, 30, 60).map { "$it" to "$it seconds" }, Prefs.seekForward.toString()) { Prefs.seekForward = it.toInt(); PlayerHost.reset() } }
    item {
        ChoiceRow("Player", listOf("builtin" to "ATV", "ask" to "Another app (VLC, MX…)"), Prefs.externalPlayer,
            "Use another installed player for movies and channels") { Prefs.externalPlayer = it }
    }
    item {
        ChoiceRow("Match frame rate", listOf("fullscreen" to "Full screen and movies", "always" to "Always (also the preview)", "off" to "Off"),
            Prefs.matchFrameRate, "Smoother motion. The screen blinks once when it changes.") {
            Prefs.matchFrameRate = it; app.adamtv.tv.player.RefreshRate.refresh()
        }
    }
    item { ToggleRow("Tunneled playback", Prefs.tunneling, "Can make 4K smoother on some Fire TVs") { Prefs.tunneling = it; PlayerHost.reset() } }
    item { TextRow("User agent", Prefs.userAgent, "AdamTV/1.0 (leave empty for default)") { Prefs.userAgent = it; app.adamtv.tv.data.XtreamApi.userAgent = it.ifBlank { "AdamTV/1.0" }; PlayerHost.reset() } }
}

@Composable
private fun ParentalPane() {
    var mode by remember { mutableStateOf<String?>(null) }
    var first by remember { mutableStateOf<String?>(null) }
    Pane {
        item { Caption("Parental control") }
        item { SettingRow(if (Prefs.hasPin) "Change PIN" else "Set PIN", if (Prefs.hasPin) "On" else "Off") { mode = if (Prefs.hasPin) "verify-change" else "new" } }
        if (Prefs.hasPin) item { SettingRow("Remove PIN") { mode = "verify-remove" } }
        item { ToggleRow("Lock adult groups automatically", Prefs.lockAdult, if (Prefs.hasPin) "Groups named Adult, XXX or 18+" else "Set a PIN first") { 
            if (Prefs.hasPin) { if (!it && !Prefs.unlocked.value) mode = "verify-adult" else Prefs.lockAdult = it }
        } }
        item { T("Lock individual groups in Settings > Groups.", size = 12.sp, color = C.dim) }
        if (Prefs.unlocked.value) item { SettingRow("Lock again now") { Prefs.unlocked.value = false } }
    }
    when (mode) {
        "new" -> PinDialog(if (first == null) "Choose a 4-digit PIN" else "Enter it again") { p ->
            if (p == null || p.length != 4) { mode = null; first = null }
            else if (first == null) first = p
            else { if (p == first) Prefs.setPin(p); mode = null; first = null }
        }
        "verify-adult" -> PinDialog("Enter your PIN to turn this off") { p ->
            if (p != null && Prefs.checkPin(p)) Prefs.lockAdult = false
            mode = null
        }
        "verify-change", "verify-remove" -> PinDialog("Enter your current PIN") { p ->
            if (p != null && Prefs.checkPin(p)) {
                if (mode == "verify-remove") { Prefs.setPin(""); Prefs.lockAdult = false; mode = null } else mode = "new"
            } else mode = null
        }
    }
}

@Composable
private fun StoragePane(live: LiveStore) {
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf<String?>(null) }
    var size by remember { mutableStateOf(DiskCache.sizeBytes()) }
    val ctx = LocalContext.current
    Pane {
        item { Caption("Storage") }
        item { SettingRow("Update playlist now", subtitle = "Reloads channels from the server") { scope.launch { live.load(force = true) } } }
        item { SettingRow("Clear saved lists", "%.1f MB".format(size / 1_048_576.0)) { DiskCache.clear(); size = DiskCache.sizeBytes() } }
        item { SettingRow("Clear image cache") { ctx.cacheDir.resolve("images").deleteRecursively() } }
        item { SettingRow("Clear watch history") { confirm = "history" } }
        item { SettingRow("Reset all settings", subtitle = "Keeps playlists, favorites and history") { confirm = "reset" } }
    }
    confirm?.let { what ->
        ChoiceDialog(if (what == "history") "Clear watch history?" else "Reset all settings?", listOf("yes" to "Yes", "no" to "Cancel"), "no", {
            if (it == "yes") { if (what == "history") Library.clearHistory() else { Prefs.resetAll(); restart(ctx) } }
        }) { confirm = null }
    }
}

private fun restart(ctx: Context) {
    val i = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName) ?: return
    i.addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    ctx.startActivity(i)
    Runtime.getRuntime().exit(0)
}

@Composable
private fun AboutPane() {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val avail = Updater.available.value
    Pane {
        item { Caption("About") }
        item { SettingRow("ATV for Fire TV", "Version ${BuildConfig.VERSION_NAME}") {} }
        item { SettingRow("Check for updates", Updater.message.value ?: "") { scope.launch { Updater.check()?.let { Updater.prefetch(ctx, it) } } } }
        if (avail != null) item {
            val p = Updater.progress.value
            SettingRow("Install version ${avail.version}", if (p != null) "${(p * 100).toInt()}%" else "Update", "Downloads and opens the installer") {
                if (p == null) Updater.start(ctx, avail)
            }
        }
        item { T("Download link for a fresh install (Downloader app):", size = 12.sp, color = C.dim) }
        item { T(Updater.downloadLink, size = 13.sp, color = C.label, maxLines = 2) }
    }
}
