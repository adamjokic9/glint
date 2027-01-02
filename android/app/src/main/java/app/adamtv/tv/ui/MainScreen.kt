package app.adamtv.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.focusGroup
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

/** Width of the retracted left menu. */
private val RAIL_SLIM = 48.dp
/** Width of the open left menu. */
private val RAIL_WIDE = 176.dp

enum class Section(val label: String, val icon: ImageVector, val pref: String) {
    // Sports first (Adam's choice): the quickest thing to reach when the app opens.
    Sports("Sports", Icons.Filled.EmojiEvents, "sports"),
    Home("Home", Icons.Filled.Home, "home"),
    Live("Live TV Guide", Icons.Filled.LiveTv, "live"),
    Movies("Movies", Icons.Filled.Movie, "movies"),
    Series("Series", Icons.Filled.VideoLibrary, "series"),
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

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun MainScreen(account: Account) {
    val api = remember(account.id) { XtreamApi(account.credentials) }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val live = remember(api) { LiveStore(api, scope) }
    val movies = remember(api) { movieStore(api) }
    val series = remember(api) { seriesStore(api) }
    var info by remember { mutableStateOf<AccountInfo?>(null) }
    var section by remember { mutableStateOf(Section.entries.firstOrNull { it.pref == Prefs.startupScreen } ?: Section.Live) }
    var fullscreen by remember { mutableStateOf<List<Channel>?>(null) }
    var multiview by remember { mutableStateOf<Channel?>(null) }
    // Watch from Sports: the channel being tried and the next ones if its stream doesn't start.
    var gameWatch by remember { mutableStateOf<Pair<String, List<Channel>>?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    // Full screen (or Multiview) opened from Sports: leaving it goes back to Sports.
    var fromSports by remember { mutableStateOf(false) }
    // Extra Multiview screens chosen in Sports.
    var multiExtra by remember { mutableStateOf<List<Channel>>(emptyList()) }
    var guideFocusKey by remember { mutableIntStateOf(0) }
    var vod by remember { mutableStateOf<VodRequest?>(null) }
    var adding by remember { mutableStateOf(false) }
    var openSeries by remember { mutableStateOf<String?>(null) }
    var resumed by remember { mutableIntStateOf(0) }
    var tabsFocused by remember { mutableStateOf(false) }
    val railFocus = remember { Section.entries.associateWith { FocusRequester() } }
    val groupEntry = remember { FocusRequester() }
    fun backToSports() {
        fromSports = false
        section = Section.Sports
        // Back on the game card that was opened (Sports does that); the league list otherwise.
        if (app.adamtv.tv.data.Sports.lastGame != null) app.adamtv.tv.data.Sports.restoreFocus.value = true
        else scope.launch { delay(180); runCatching { groupEntry.requestFocus() } }
    }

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
    // Sports scores and alerts, for as long as the app is open (only what alerts need outside Sports).
    LaunchedEffect(Unit) { app.adamtv.tv.data.Sports.run() }
    // Movies and Series Trending rows, filled in the background a few seconds after start (Live loads first).
    LaunchedEffect(movies, series) {
        delay(4_000)
        runCatching { movies.prefetchTrending() }
        runCatching { series.prefetchTrending() }
    }
    // Update check: at start, then every 6 hours.
    LaunchedEffect(Unit) {
        while (true) { Updater.check()?.let { Updater.prefetch(ctx, it) }; Updater.message.value = null; delay(6 * 3_600_000L) }
    }

    // Live playback follows the selected channel while Live, Guide or full screen is showing.
    val ch = live.current.value
    val liveVisible = vod == null && multiview == null && (fullscreen != null || section == Section.Live)
    // The channel last handed to another app: coming back from that app must not open it again.
    var handedOver by remember { mutableStateOf<Pair<String, Int>?>(null) }
    LaunchedEffect(ch?.id, liveVisible, resumed, Prefs.streamFormat) {
        if (ch == null) handedOver = null
        if (ch != null && liveVisible) {
            val h = handedOver
            if (Prefs.externalPlayer == "ask" && h != null && h.first == ch.id && h.second != resumed) return@LaunchedEffect
            handedOver = ch.id to resumed
            if (!openExternal(ctx, api.liveUrl(ch), ch.name)) PlayerHost.play(api.liveUrl(ch), live = true)
        } else if (vod == null) PlayerHost.stop()
    }
    // A game's channel that doesn't start within 15 s: switch to the next matching channel.
    LaunchedEffect(ch?.id, gameWatch) {
        val w = gameWatch ?: return@LaunchedEffect
        if (ch == null || ch.id != w.first || fullscreen == null) { gameWatch = null; return@LaunchedEffect }
        // Moves on as soon as the stream fails (e.g. an event channel's pre-game slate in a
        // format the player can't show), not only after 15 s.
        delay(1_000); var waited = 1_000   // let the new stream start (clears the old error)
        while (waited < 15_000 && !PlayerHost.playing.value && PlayerHost.error.value == null) { delay(250); waited += 250 }
        if (PlayerHost.playing.value || live.current.value?.id != w.first) { gameWatch = null; return@LaunchedEffect }
        val next = w.second.firstOrNull()
        if (next == null) { gameWatch = null; return@LaunchedEffect }
        notice = "${ch.name} isn't streaming. Trying ${next.name}…"
        gameWatch = next.id to w.second.drop(1)
        live.play(next)
    }
    LaunchedEffect(notice) { if (notice != null) { delay(5_000); notice = null } }
    // Remember what each channel actually delivers once playback settles.
    val q = PlayerHost.quality.value
    LaunchedEffect(q, ch?.id) {
        if (q != null && ch != null && vod == null) { delay(4000); Library.setQuality(ch.id, q) }
    }

    val play: PlayVod = { item, url, start ->
        if (!openExternal(ctx, url, item.title)) {
            Library.record(item)
            vod = VodRequest(url, item, start)
        }
    }
    val playNext: (app.adamtv.tv.data.HistoryItem) -> Unit = { next ->
        Library.record(next)
        vod = VodRequest(api.streamUrl("series", next.streamId, next.ext), next, Library.resumePosition(next.key))
    }

    BackHandler(enabled = !tabsFocused && fullscreen == null && multiview == null && vod == null && !adding) {
        runCatching { railFocus[section]!!.requestFocus() }
    }

    if (adding) { LoginScreen(onCancel = { adding = false }); return }

    val openHistory: (app.adamtv.tv.data.HistoryItem) -> Unit = { h ->
        when (h.kind) {
            "live" -> live.channels.value.firstOrNull { it.id == h.streamId }?.let { live.play(it); section = Section.Live }
            "movie" -> play(h, api.streamUrl("movie", h.streamId, h.ext), Library.resumePosition(h.key))
            else -> play(h, api.streamUrl("series", h.streamId, h.ext), Library.resumePosition(h.key))
        }
    }

    GlowBackground {
        Box(Modifier.fillMaxSize()) {
          // Content sits right of the rail and moves over while the menu is open, so nothing is covered.
          val railW by androidx.compose.animation.core.animateDpAsState(if (tabsFocused) RAIL_WIDE else RAIL_SLIM, label = "rail")
          Column(Modifier.fillMaxSize().padding(start = railW)) {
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
                    Section.Sports -> SportsScreen(live, onPlay = { ch, backups ->
                        // Watch: straight to the game, full screen.
                        gameWatch = ch.id to backups
                        fromSports = true
                        live.play(ch)
                        section = Section.Live
                        fullscreen = live.list(LiveStore.ALL, "")
                    }, onFind = { network ->
                        // Find channel: the Live TV Guide shows channels matching the game's network.
                        live.pendingSearch.value = network
                        section = Section.Live
                    }) { chans ->
                        // Multiview from Sports: one screen per picked game.
                        fromSports = true
                        live.play(chans[0])
                        section = Section.Live
                        fullscreen = live.list(LiveStore.ALL, "")
                        multiExtra = chans.drop(1)
                        multiview = chans[0]
                    }
                    Section.History -> HistoryScreen(openHistory)
                    Section.Settings -> SettingsScreen(live, movies, series, info) { adding = true }
                }
                }
            }
          }
          // Low-profile menu on the left: icons only, opening with labels while focused and
          // retracting again as soon as you move into a section (picking a group, a movie...).
          Column(
              Modifier.width(railW).fillMaxHeight()
                  .background(if (tabsFocused) Brush.horizontalGradient(listOf(C.bg, C.bg.copy(alpha = 0.97f)))
                      else Brush.horizontalGradient(listOf(C.bg.copy(alpha = 0.55f), Color.Transparent)))
                  // Moving into the menu (Left from the groups) lands on the section you're in,
                  // not on whichever icon happens to sit level with the group (often Sports, the first).
                  .focusProperties { enter = { railFocus[section]!! } }
                  .focusGroup()
                  .onFocusChanged { tabsFocused = it.hasFocus }
                  .padding(horizontal = 6.dp, vertical = 12.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
              Row(Modifier.padding(start = 5.dp, bottom = 10.dp).height(30.dp), verticalAlignment = Alignment.CenterVertically) {
                  Image(painterResource(R.mipmap.ic_launcher), null, Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)))
                  if (tabsFocused) { SpacerW(10.dp); T("ATV", size = 14.sp, weight = FontWeight.Bold) }
              }
              for (s in Section.entries) {
                  val on = s == section
                  val hasGroups = s == Section.Live || s == Section.Movies || s == Section.Series || s == Section.Sports
                  Focusable({
                      section = s
                      // Picking a section with groups goes straight to its groups, and the menu retracts.
                      if (hasGroups) scope.launch { delay(180); runCatching { groupEntry.requestFocus() } }
                  }, Modifier.onPreviewKeyEvent { e ->
                      // ▶ from the chosen section goes straight to the groups sidebar.
                      if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight && on && hasGroups)
                          runCatching { groupEntry.requestFocus() }.isSuccess else false
                  }.fillMaxWidth().height(38.dp).focusRequester(railFocus[s]!!), radius = 10.dp, solidFocus = true) { f ->
                      Row(
                          Modifier.fillMaxSize().then(if (on && !f) Modifier.background(C.surfaceHigh) else Modifier).padding(start = 10.dp),
                          verticalAlignment = Alignment.CenterVertically,
                      ) {
                          Icon(s.icon, tint = if (f) C.bg else if (on) C.text else C.dim, size = 18.dp)
                          if (tabsFocused) {
                              SpacerW(12.dp)
                              T(s.label, size = 13.sp, weight = if (on) FontWeight.Bold else FontWeight.Medium,
                                  color = if (f) C.bg else if (on) C.text else C.dim, maxLines = 1)
                          }
                      }
                  }
              }
              if (tabsFocused) {
                  Spacer(Modifier.weight(1f))
                  Box(Modifier.padding(start = 10.dp)) { Clock() }
              }
          }
        }
    }

    fullscreen?.let { list ->
        if (multiview == null) LiveFullscreen(live, list, onMultiview = { multiExtra = emptyList(); multiview = live.current.value }) {
            fullscreen = null
            if (fromSports) backToSports() else guideFocusKey++
        }
    }
    multiview?.let { first ->
        MultiView(
            live, first, info?.maxConnections ?: 0,
            // "Full screen" on a screen: back to single full screen on that channel.
            onExit = { ch -> multiview = null; multiExtra = emptyList(); live.play(ch) },
            // Back: straight to the guide, previewing the channel you were listening to.
            onHome = { ch ->
                multiview = null; multiExtra = emptyList(); fullscreen = null; live.play(ch)
                if (fromSports) backToSports() else guideFocusKey++
            },
            more = multiExtra,
        )
    }
    vod?.let { r ->
        VodPlayer(r, findNext = { api.seriesInfo(r.item.seriesId).after(r.item.streamId)?.let(r.item::forEpisode) }, onNext = playNext) { vod = null }
    }
    Updater.needsPermission.value?.let { u -> InstallPermissionDialog(u) { Updater.needsPermission.value = null } }

    notice?.let { n ->
        Box(Modifier.fillMaxSize().padding(bottom = 40.dp), contentAlignment = Alignment.BottomCenter) {
            T(n, Modifier.clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.8f)).padding(horizontal = 16.dp, vertical = 10.dp),
                size = 14.sp, weight = FontWeight.SemiBold, color = Color.White)
        }
    }

    // Sports alert (your team starting, a close game, a reminder) over whatever is on screen.
    // Outside the players it takes focus, so one press of OK jumps to the game.
    app.adamtv.tv.data.Sports.alert.value?.let { a ->
        val overPlayer = fullscreen != null || multiview != null || vod != null
        val watchFocus = remember(a) { FocusRequester() }
        val dismiss = { app.adamtv.tv.data.Sports.alert.value = null }
        Box(Modifier.fillMaxSize().padding(top = 14.dp, end = 16.dp), contentAlignment = Alignment.TopEnd) {
            SportsAlertBanner(a, Modifier.focusRequester(watchFocus), onWatch = {
                dismiss()
                vod = null; multiview = null; multiExtra = emptyList(); fullscreen = null
                app.adamtv.tv.data.Sports.pendingWatch.value = a.game
                section = Section.Sports
            }, onDismiss = dismiss)
        }
        if (!overPlayer) {
            BackHandler { dismiss() }
            LaunchedEffect(a) { delay(150); runCatching { watchFocus.requestFocus() } }
        }
    }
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
