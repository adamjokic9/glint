package app.adamtv.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.ViewTimeline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.adamtv.tv.R
import app.adamtv.tv.Updater
import app.adamtv.tv.data.Account
import app.adamtv.tv.data.AccountInfo
import app.adamtv.tv.data.Accounts
import app.adamtv.tv.data.Channel
import app.adamtv.tv.data.Library
import app.adamtv.tv.data.LiveStore
import app.adamtv.tv.data.Prefs
import app.adamtv.tv.data.XtreamApi
import app.adamtv.tv.data.movieStore
import app.adamtv.tv.data.seriesStore
import app.adamtv.tv.player.PlayerHost
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class Section(val label: String, val icon: ImageVector, val pref: String) {
    Home("Home", Icons.Filled.Home, "home"),
    Live("Live TV Guide", Icons.Filled.LiveTv, "live"),
    Movies("Movies", Icons.Filled.Movie, "movies"),
    Series("Series", Icons.Filled.VideoLibrary, "series"),
    Sports("Sports", Icons.Filled.EmojiEvents, "sports"),
    History("History", Icons.Filled.History, "history"),
    Settings("Settings", Icons.Filled.Settings, "settings"),
}

@Composable
fun AppRoot() {
    val account = Accounts.active.value
    if (account == null) {
        LoginScreen(onCancel = null)
    } else {
        // A new playlist gets a fresh screen with its own stores.
        androidx.compose.runtime.key(account.id) { MainScreen(account) }
    }
}

@Composable
private fun MainScreen(account: Account) {
    val api = remember(account.id) { XtreamApi(account.credentials) }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val live = remember(api) { LiveStore(api, scope) }
    val movies = remember(api) { movieStore(api, scope) }
    val series = remember(api) { seriesStore(api, scope) }
    var info by remember { mutableStateOf<AccountInfo?>(null) }
    var section by remember { mutableStateOf(Section.entries.firstOrNull { it.pref == Prefs.startupScreen } ?: Section.Live) }
    var fullscreen by remember { mutableStateOf<List<Channel>?>(null) }
    var multiview by remember { mutableStateOf<Channel?>(null) }
    var guideFocusKey by remember { mutableIntStateOf(0) }
    var vod by remember { mutableStateOf<VodRequest?>(null) }
    var adding by remember { mutableStateOf(false) }
    var openSeries by remember { mutableStateOf<String?>(null) }
    var resumed by remember { mutableIntStateOf(0) }
    var tabsFocused by remember { mutableStateOf(false) }
    val railFocus = remember { Section.entries.associateWith { FocusRequester() } }
    val groupEntry = remember { FocusRequester() }

    // Pick live playback back up after returning to the app.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_START) resumed++
            // Back from Fire TV settings with "Install unknown apps" now on: carry on with the update.
            if (e == Lifecycle.Event.ON_RESUME) Updater.needsPermission.value?.let { u ->
                if (Updater.canInstall(ctx)) Updater.start(ctx, u)
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    LaunchedEffect(api) {
        launch { info = runCatching { api.login() }.getOrNull(); live.maxConnections = info?.maxConnections ?: 1 }
        live.refreshPing()
        live.load()
        live.autoplayChannel()?.let { live.play(it) }
    }
    // Start with the menu focused so the remote works right away.
    LaunchedEffect(Unit) { delay(150); runCatching { railFocus[section]!!.requestFocus() } }
    // Automatic playlist and guide updates while the app is open.
    LaunchedEffect(Prefs.playlistRefreshHours) {
        val h = Prefs.playlistRefreshHours
        if (h > 0) while (true) { delay(h * 3_600_000L); live.load(force = true); movies.load(force = true); series.load(force = true) }
    }
    LaunchedEffect(Prefs.epgRefreshHours) {
        val h = Prefs.epgRefreshHours
        if (h > 0) while (true) { delay(h * 3_600_000L); live.refreshEpg() }
    }
    // Update check: at start, then every 6 hours.
    LaunchedEffect(Unit) {
        while (true) { Updater.check()?.let { Updater.prefetch(ctx, it) }; Updater.message.value = null; delay(6 * 3_600_000L) }
    }

    // Live playback follows the selected channel while Live, Guide or full screen is showing.
    val ch = live.current.value
    val liveVisible = vod == null && multiview == null && (fullscreen != null || section == Section.Live)
    LaunchedEffect(ch?.id, liveVisible, resumed, Prefs.streamFormat) {
        if (ch != null && liveVisible) {
            if (!openExternal(ctx, api.liveUrl(ch), ch.name)) PlayerHost.play(api.liveUrl(ch), live = true)
        } else if (vod == null) PlayerHost.stop()
    }
    // Remember what each channel actually delivers once playback settles.
    val q = PlayerHost.quality.value
    LaunchedEffect(q, ch?.id) {
        if (q != null && ch != null && vod == null) { delay(4000); Library.setQuality(ch.id, q) }
    }

    val play: PlayVod = { item, url, start ->
        if (!openExternal(ctx, url, item.title)) {
            Library.record(item)
            vod = VodRequest(url, item.title, item.key, start)
        }
    }

    BackHandler(enabled = !tabsFocused && fullscreen == null && multiview == null && vod == null && !adding) {
        runCatching { railFocus[section]!!.requestFocus() }
    }

    if (adding) { LoginScreen(onCancel = { adding = false }); LaunchedEffect(Accounts.list.size) { /* closes when added */ }; return }

    val openHistory: (app.adamtv.tv.data.HistoryItem) -> Unit = { h ->
        when (h.kind) {
            "live" -> live.channels.value.firstOrNull { it.id == h.streamId }?.let { live.play(it); section = Section.Live }
            "movie" -> play(h, api.streamUrl("movie", h.streamId, h.ext), Library.resumePosition(h.key))
            else -> play(h, api.streamUrl("series", h.streamId, h.ext), Library.resumePosition(h.key))
        }
    }

    GlowBackground {
        Column(Modifier.fillMaxSize()) {
            // Tabs across the top: logo, sections, clock.
            Row(
                Modifier.fillMaxWidth().height(50.dp).padding(horizontal = 22.dp)
                    .onFocusChanged { tabsFocused = it.hasFocus }
                    .holdBack {
                        // Hold Back on the tabs while in the Live TV Guide: preview channel to full screen.
                        val ch = live.current.value
                        if (section != Section.Live || ch == null) false
                        else { fullscreen = live.list(LiveStore.ALL, ""); true }
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(Modifier.width(150.dp), verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(R.mipmap.ic_launcher), null, Modifier.size(26.dp).clip(RoundedCornerShape(7.dp)))
                    SpacerW(8.dp)
                    T("ATV", size = 13.sp, weight = FontWeight.Bold)
                }
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    for (s in Section.entries) {
                        val on = s == section
                        Focusable({ section = s }, Modifier.onPreviewKeyEvent { e ->
                            // ▼ from the chosen tab goes straight to the groups sidebar.
                            if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown && s == section &&
                                (s == Section.Live || s == Section.Movies || s == Section.Series || s == Section.Sports)
                            ) runCatching { groupEntry.requestFocus() }.isSuccess else false
                        }.padding(horizontal = 2.dp).focusRequester(railFocus[s]!!), radius = 50.dp, solidFocus = true) { f ->
                            Row(
                                Modifier.then(if (on && !f) Modifier.background(C.surfaceHigh) else Modifier)
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(s.icon, tint = if (f) C.bg else if (on) C.text else C.dim, size = 15.dp)
                                SpacerW(6.dp)
                                T(s.label, size = 12.sp, weight = if (on) FontWeight.Bold else FontWeight.Medium,
                                    color = if (f) C.bg else if (on) C.text else C.dim)
                            }
                        }
                    }
                }
                Row(Modifier.width(150.dp), horizontalArrangement = Arrangement.End) { Clock() }
            }
            Updater.available.value?.let { u -> UpdateBanner(u.version) { Updater.start(ctx, u) } }
            Box(Modifier.weight(1f)) {
                androidx.compose.runtime.CompositionLocalProvider(LocalGroupEntry provides groupEntry) {
                when (section) {
                    Section.Home -> HomeScreen(api, live, openHistory) { section = Section.Live }
                    Section.Live -> LiveGuide(
                        live, GuideMode.Browse(showPreview = fullscreen == null && multiview == null && vod == null, focusKey = guideFocusKey),
                        onPick = {}, onFullscreen = { fullscreen = it },
                    )
                    Section.Movies -> MoviesScreen(api, movies, play)
                    Section.Series -> SeriesScreen(api, series, play, openSeries) { openSeries = null }
                    Section.Sports -> SportsScreen { network ->
                        // Find channel: the Live TV Guide shows channels matching the game's network.
                        live.pendingSearch.value = network
                        section = Section.Live
                    }
                    Section.History -> HistoryScreen(openHistory)
                    Section.Settings -> SettingsScreen(live, movies, series, info) { adding = true }
                }
                }
            }
        }
    }

    fullscreen?.let { list ->
        if (multiview == null) LiveFullscreen(live, list, onMultiview = { multiview = live.current.value }) {
            fullscreen = null; guideFocusKey++
        }
    }
    multiview?.let { first ->
        MultiView(
            live, first, info?.maxConnections ?: 0,
            // "Full screen" on a screen: back to single full screen on that channel.
            onExit = { ch -> multiview = null; live.play(ch) },
            // Back: straight to the guide, previewing the channel you were listening to.
            onHome = { ch -> multiview = null; fullscreen = null; live.play(ch); guideFocusKey++ },
        )
    }
    vod?.let { r -> androidx.compose.runtime.key(r) { VodPlayer(r) { vod = null } } }
    Updater.needsPermission.value?.let { u -> InstallPermissionDialog(u) { Updater.needsPermission.value = null } }
}

/** Fire OS won't open ATV's own permission page, so spell out where the switch is. */
@Composable
private fun InstallPermissionDialog(u: app.adamtv.tv.UpdateInfo, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        val fr = remember { FocusRequester() }
        Column(
            Modifier.width(560.dp).clip(RoundedCornerShape(20.dp)).background(C.panel).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            T("One-time step to install updates", size = 20.sp, weight = FontWeight.Bold)
            T("Fire TV needs your OK before ATV can install version ${u.version}:", size = 14.sp, color = C.dim, maxLines = 2)
            T("1.  Open Fire TV Settings, then My Fire TV", size = 15.sp)
            T("2.  Developer options, then Install unknown apps", size = 15.sp)
            T("3.  Find ATV and turn it On", size = 15.sp)
            T("4.  Press Home and open ATV again. The update installs by itself.", size = 15.sp, maxLines = 2)
            T("If you don't see Developer options: My Fire TV > About, press OK on your Fire TV's name 7 times.", size = 12.sp, color = C.dim, maxLines = 2)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Pill("Open Fire TV settings", { Updater.openPermissionSettings(ctx) }, Modifier.focusRequester(fr), icon = Icons.Filled.Settings, primary = true)
                Pill("Try again", { Updater.start(ctx, u) })
                Pill("Later", onDismiss)
            }
            T("Or reinstall with Downloader: ${Updater.downloadLink}", size = 11.sp, color = C.dim, maxLines = 2)
        }
        LaunchedEffect(Unit) { delay(80); runCatching { fr.requestFocus() } }
    }
}

/** Current time, updated every 20 seconds. */
@Composable
private fun Clock() {
    val h24 = Fmt.is24()
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(20_000) } }
    T(Fmt.time(now, h24), size = 14.sp, weight = FontWeight.Bold)
}

@Composable
private fun UpdateBanner(version: String, onInstall: () -> Unit) {
    val p = Updater.progress.value
    Row(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp).fillMaxWidth().height(52.dp).card(radius = 14.dp, highlighted = true).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T("ATV $version is available.", Modifier.weight(1f), size = 14.sp, weight = FontWeight.SemiBold)
        Updater.message.value?.let { T(it, size = 12.sp, color = C.dim); SpacerW(10.dp) }
        Pill(if (p != null) "Downloading ${(p * 100).toInt()}%" else "Update", { if (p == null) onInstall() }, icon = Icons.Filled.SystemUpdate, primary = true)
    }
}
