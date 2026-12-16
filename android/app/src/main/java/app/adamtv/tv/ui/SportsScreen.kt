package app.adamtv.tv.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SportsBaseball
import androidx.compose.material.icons.filled.SportsBasketball
import androidx.compose.material.icons.filled.SportsFootball
import androidx.compose.material.icons.filled.SportsHockey
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material.icons.filled.Tv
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.adamtv.tv.data.GameState
import app.adamtv.tv.data.League
import app.adamtv.tv.data.LeagueById
import app.adamtv.tv.data.Leagues
import app.adamtv.tv.data.Prefs
import app.adamtv.tv.data.Sports
import app.adamtv.tv.data.SportsGame
import app.adamtv.tv.data.SportsTeam
import app.adamtv.tv.data.findChannels
import app.adamtv.tv.data.verifyStreams
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val ALL = "all"
private const val FAV = "fav"
internal val LiveRed = Color(0xFFFF4D61)
internal val Gold = Color(0xFFFFC542)

internal fun sportIcon(sport: String): ImageVector = when (sport) {
    "Basketball" -> Icons.Filled.SportsBasketball
    "Hockey" -> Icons.Filled.SportsHockey
    "Football" -> Icons.Filled.SportsFootball
    "Baseball" -> Icons.Filled.SportsBaseball
    "Soccer" -> Icons.Filled.SportsSoccer
    else -> Icons.Filled.EmojiEvents
}

/**
 * Sports: live-scores ticker on top, leagues on the left (resting on one shows its games),
 * the day's games as cards. OK on a game = Watch: plays the channel showing it (guide, league
 * package and event channels, TV network), or a short list when it can't be sure. Hold OK =
 * the game: box score, your teams, reminders, Multiview, choose a channel.
 */
@Composable
fun SportsScreen(
    live: app.adamtv.tv.data.LiveStore,
    /** Play a channel full screen; the backups are tried in turn if it doesn't start. */
    onPlay: (app.adamtv.tv.data.Channel, List<app.adamtv.tv.data.Channel>) -> Unit,
    onFind: (String) -> Unit,
    onMultiview: (List<app.adamtv.tv.data.Channel>) -> Unit,
) {
    var selected by Sports.lastLeague
    val leagues = Leagues.filter { it.id !in Prefs.sportsOff }
    if (selected != ALL && selected != FAV && leagues.none { it.id == selected }) selected = ALL
    val scope = rememberCoroutineScope()
    val day = Sports.dayOffset.intValue
    var finding by remember { mutableStateOf<String?>(null) }
    var choice by remember { mutableStateOf<Pair<SportsGame, List<app.adamtv.tv.data.GameMatch>>?>(null) }
    var detail by remember { mutableStateOf<SportsGame?>(null) }
    var standings by remember { mutableStateOf<League?>(null) }
    var openingMulti by remember { mutableStateOf(false) }
    val gridState = remember(selected) { androidx.compose.foundation.lazy.grid.LazyGridState() }
    val firstCard = remember { FocusRequester() }
    val entry = LocalGroupEntry.current
    fun watch(g: SportsGame, choose: Boolean) {
        if (finding != null) return
        finding = g.id
        scope.launch {
            var matches = emptyList<app.adamtv.tv.data.GameMatch>()
            try {
                matches = live.findChannels(g)
                // Only play a channel that is on the air right now; dead event channels go last.
                if (!choose && g.state != GameState.Final) matches = live.verifyStreams(matches)
            } catch (e: kotlinx.coroutines.CancellationException) {
                finding = null; throw e
            } catch (e: Throwable) {
                // Anything unexpected: fall back to the list instead of failing.
            }
            finding = null
            val best = matches.firstOrNull()
            if (!choose && best != null && best.score >= app.adamtv.tv.data.GameMatch.SURE && best.streaming != false) {
                val backups = matches.drop(1).filter { it.score >= 40 && it.streaming != false }.map { it.channel }.take(3)
                onPlay(best.channel, backups)
            } else choice = g to matches
        }
    }
    fun openMulti() {
        if (openingMulti) return
        openingMulti = true
        scope.launch {
            val chans = ArrayList<app.adamtv.tv.data.Channel>()
            for (g in Sports.multi.toList()) {
                val m = runCatching { live.findChannels(g) }.getOrDefault(emptyList()).firstOrNull()
                if (m != null && chans.none { it.id == m.channel.id }) chans.add(m.channel)
            }
            openingMulti = false
            if (chans.isNotEmpty()) { Sports.multi.clear(); onMultiview(chans) }
        }
    }

    // While Sports is on screen every enabled league refreshes (elsewhere only what alerts need).
    androidx.compose.runtime.DisposableEffect(Unit) {
        Sports.visible.value = true
        scope.launch { Sports.refreshDue() }
        onDispose { Sports.visible.value = false }
    }
    // Watch from an alert in another tab.
    val pending = Sports.pendingWatch.value
    LaunchedEffect(pending) { if (pending != null) { Sports.pendingWatch.value = null; watch(pending, false) } }

    Row(Modifier.fillMaxSize().padding(start = 4.dp, end = 16.dp, top = 14.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        LeagueSidebar(leagues, selected, onRight = {
            // ▶ from the leagues: always the first game, never whichever card sat level with the row.
            scope.launch { runCatching { gridState.scrollToItem(0) }; focusWhenReady(firstCard) }
            true
        }) { selected = it }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Ticker(Sports.ticker())
            val current = LeagueById[selected]
            Header(current, selected == FAV, leagues, day,
                onDay = { Sports.dayOffset.intValue = it; scope.launch { Sports.refreshDue() } },
                onStandings = current?.takeIf { it.tsdb.isEmpty() }?.let { l -> { standings = l } },
                multi = if (Sports.multi.isEmpty()) null else (if (openingMulti) "Finding channels…" else "Multiview (${Sports.multi.size})"),
                onMulti = { openMulti() },
            ) { scope.launch { Sports.refreshNow() } }
            val pick: (SportsGame, Boolean) -> Unit = { g, hold ->
                Sports.lastGame = g.league + "-" + g.id
                if (hold || g.state == GameState.Final) detail = g else watch(g, false)
            }
            val grid: @Composable (List<Pair<League, List<SportsGame>>>, Boolean) -> Unit = { groups, headers ->
                GameGrid(groups, headers, finding, gridState, firstCard, onRestoreFailed = { runCatching { entry?.requestFocus() } }, onPick = pick)
            }
            when {
                leagues.isEmpty() -> Centered("All leagues are switched off. Turn some on in Settings > Sports.")
                selected == FAV -> {
                    val groups = leagues.map { l -> l to Sports.games(l.id).filter { Sports.isFavorite(it) } }.filter { it.second.isNotEmpty() }
                    when {
                        Prefs.sportsFavorites.isEmpty() -> Centered("No teams yet. Hold OK on a game and star your teams.")
                        groups.isNotEmpty() -> grid(groups, true)
                        else -> Centered("Your teams don't play ${if (day == 0) "today" else "tomorrow"}")
                    }
                }
                current != null -> {
                    val g = Sports.sortedForYou(Sports.games(current.id))
                    when {
                        g.isNotEmpty() -> grid(listOf(current to g), false)
                        Sports.hasFailed(current.id) -> Centered("Couldn't load ${current.name} scores. Trying again shortly.")
                        !Sports.isLoaded(current.id) -> Centered("Loading scores…")
                        current.tsdb.isNotEmpty() && Prefs.sportsDbKey.isBlank() ->
                            Centered("No ${current.name} games found ${if (day == 0) "today" else "tomorrow"}. The free feed lists only a few games a day.")
                        else -> Centered("No ${current.name} games ${if (day == 0) "today" else "tomorrow"}")
                    }
                }
                else -> {
                    val groups = leagues.map { it to Sports.sortedForYou(Sports.games(it.id)) }.filter { it.second.isNotEmpty() }
                    when {
                        groups.isNotEmpty() -> grid(groups, true)
                        leagues.all { Sports.isLoaded(it.id) || Sports.hasFailed(it.id) } ->
                            Centered("No games ${if (day == 0) "today" else "tomorrow"} in your leagues")
                        else -> Centered("Loading scores…")
                    }
                }
            }
        }
    }
    choice?.let { (g, matches) ->
        GameChannelDialog(g, matches, onPlay = { choice = null; onPlay(it, emptyList()) }, onFind = { choice = null; onFind(it) }) { choice = null }
    }
    detail?.let { g0 ->
        // Follow live updates of the open game.
        val g = Sports.games(g0.league, 0).firstOrNull { it.id == g0.id } ?: Sports.games(g0.league).firstOrNull { it.id == g0.id } ?: g0
        GameDetailDialog(g,
            onWatch = { detail = null; watch(g, false) },
            onChoose = { detail = null; watch(g, true) },
        ) { detail = null }
    }
    standings?.let { l -> StandingsDialog(l) { standings = null } }
}

@Composable
private fun LeagueSidebar(leagues: List<League>, selected: String, onRight: () -> Boolean, onSelect: (String) -> Unit) {
    val entry = LocalGroupEntry.current
    Column(Modifier.width(200.dp).fillMaxHeight().card(radius = 20.dp).padding(vertical = 12.dp)) {
        Caption("Leagues", Modifier.padding(start = 18.dp, bottom = 8.dp))
        val rows = listOf(Triple(ALL, "All sports", Icons.Filled.EmojiEvents), Triple(FAV, "My teams", Icons.Filled.Star)) +
            leagues.map { Triple(it.id, it.name, sportIcon(it.sport)) }
        LazyColumn(contentPadding = PaddingValues(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(rows, key = { it.first }) { (id, name, icon) ->
                val games = when (id) {
                    ALL -> leagues.flatMap { Sports.games(it.id) }
                    FAV -> leagues.flatMap { Sports.games(it.id) }.filter { Sports.isFavorite(it) }
                    else -> Sports.games(id)
                }
                val live = games.count { it.state == GameState.Live }
                val on = id == selected
                // Resting on a league shows its games, like the groups elsewhere.
                Focusable({ onSelect(id) }, Modifier.fillMaxWidth().height(34.dp)
                    .onPreviewKeyEvent { e -> e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight && onRight() }
                    .then(if (on && entry != null) Modifier.focusRequester(entry) else Modifier),
                    selected = on, radius = 10.dp, onFocus = { if (it) onSelect(id) }) { f ->
                    Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        val logo = Sports.leagueLogos[id]
                        if (logo != null) RemoteImage(logo, Modifier.size(18.dp), sizePx = 54)
                        else Icon(icon, tint = if (on || f) C.text else C.dim, size = 14.dp)
                        SpacerW(8.dp)
                        T(name, Modifier.weight(1f), size = 13.sp, weight = if (on) FontWeight.Bold else FontWeight.Medium,
                            color = if (on || f) C.text else C.text.copy(alpha = 0.75f))
                        if (live > 0) {
                            Row(Modifier.clip(RoundedCornerShape(50)).background(LiveRed.copy(alpha = 0.18f)).padding(horizontal = 5.dp, vertical = 1.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(5.dp).clip(CircleShape).background(LiveRed))
                                SpacerW(3.dp)
                                T("$live", size = 10.sp, weight = FontWeight.Bold, color = LiveRed)
                            }
                            SpacerW(6.dp)
                        }
                        if (games.isNotEmpty()) T("${games.size}", size = 11.sp, color = C.dim)
                    }
                }
            }
        }
    }
}

/** Scrolling banner of today's scores. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Ticker(games: List<SportsGame>) {
    val anyLive = games.any { it.state == GameState.Live }
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.fillMaxWidth().height(32.dp).clip(shape).background(C.gradientSoft).border(1.dp, C.violet.copy(alpha = 0.45f), shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.fillMaxHeight().background(C.gradient).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(5.dp).clip(CircleShape).background(Color.White.copy(alpha = if (anyLive) 1f else 0.5f)))
            SpacerW(6.dp)
            T(if (anyLive) "LIVE SCORES" else "TODAY", size = 10.sp, weight = FontWeight.Bold, color = Color.White)
        }
        Box(Modifier.weight(1f).clipToBounds()) {
            if (games.isEmpty()) {
                T("No games today in your leagues", Modifier.padding(start = 12.dp), size = 11.sp, color = C.dim)
            } else {
                val h24 = Fmt.is24()
                Row(Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 0, velocity = 36.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    for (g in games) {
                        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            T(LeagueById[g.league]?.short.orEmpty(), size = 9.sp, weight = FontWeight.Bold, color = C.label)
                            SpacerW(5.dp)
                            if (g.state == GameState.Pre) {
                                T("${g.away.abbr} @ ${g.home.abbr}", size = 11.5.sp, weight = FontWeight.SemiBold)
                                SpacerW(5.dp)
                                T(preText(g, h24), size = 10.sp, color = C.dim)
                            } else {
                                T("${g.away.abbr} ${g.away.score.orEmpty()} · ${g.home.abbr} ${g.home.score.orEmpty()}", size = 11.5.sp, weight = FontWeight.SemiBold)
                                SpacerW(5.dp)
                                T(if (g.state == GameState.Live) "● ${g.detail}" else g.detail, size = 10.sp,
                                    weight = if (g.state == GameState.Live) FontWeight.Bold else FontWeight.Normal,
                                    color = if (g.state == GameState.Live) LiveRed else C.dim)
                            }
                        }
                        Box(Modifier.width(1.dp).height(14.dp).background(C.stroke))
                    }
                }
            }
        }
    }
}

internal fun preText(g: SportsGame, h24: Boolean) =
    if (g.detail.contains("postpon", ignoreCase = true)) "Postponed" else Fmt.time(g.start, h24)

@Composable
private fun Header(
    league: League?, favs: Boolean, leagues: List<League>, day: Int, onDay: (Int) -> Unit,
    onStandings: (() -> Unit)?, multi: String?, onMulti: () -> Unit, onRefresh: () -> Unit,
) {
    val games = when {
        league != null -> Sports.games(league.id)
        favs -> leagues.flatMap { Sports.games(it.id) }.filter { Sports.isFavorite(it) }
        else -> leagues.flatMap { Sports.games(it.id) }
    }
    val h24 = Fmt.is24()
    val parts = buildList {
        games.count { it.state == GameState.Live }.takeIf { it > 0 }?.let { add("$it live") }
        games.count { it.state == GameState.Pre }.takeIf { it > 0 }?.let { add("$it upcoming") }
        games.count { it.state == GameState.Final }.takeIf { it > 0 }?.let { add("$it final") }
        Sports.updated.longValue.takeIf { it > 0 }?.let { add("updated ${Fmt.time(it, h24)}") }
    }
    val date = SimpleDateFormat("EEE MMM d", Locale.getDefault()).format(Date(Sports.dayMillis(day)))
    Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Bottom) {
                T(league?.name ?: if (favs) "My teams" else "All sports", size = 20.sp, weight = FontWeight.Bold)
                SpacerW(8.dp)
                T((if (day == 0) "Today · " else "Tomorrow · ") + date, Modifier.padding(bottom = 2.dp), size = 12.sp, color = C.dim)
            }
            T(parts.joinToString(" · "), size = 10.5.sp, color = C.dim)
        }
        if (multi != null) { DayPill(multi, true, onMulti); SpacerW(6.dp) }
        if (onStandings != null) { DayPill("Standings", false, onStandings); SpacerW(6.dp) }
        DayPill("Today", day == 0) { onDay(0) }
        SpacerW(6.dp)
        DayPill("Tomorrow", day == 1) { onDay(1) }
        SpacerW(6.dp)
        Focusable(onRefresh, Modifier.size(32.dp), radius = 16.dp) { f ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Refresh, tint = if (f) C.text else C.dim, size = 16.dp) }
        }
    }
}

@Composable
internal fun DayPill(text: String, on: Boolean, onClick: () -> Unit) {
    Focusable(onClick, Modifier.height(30.dp), radius = 15.dp, focusScale = 1.04f) { f ->
        Box(
            Modifier.fillMaxHeight().background(if (on) C.text else C.surfaceHigh).padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) { T(text, size = 12.sp, weight = FontWeight.SemiBold, color = if (on) C.bg else if (f) C.text else C.dim) }
    }
}

/** Focuses [fr] as soon as its item is laid out (a slow Fire TV can take a few frames). */
private suspend fun focusWhenReady(fr: FocusRequester): Boolean {
    repeat(12) {
        kotlinx.coroutines.delay(50)
        if (runCatching { fr.requestFocus() }.isSuccess) return true
    }
    return false
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun GameGrid(
    groups: List<Pair<League, List<SportsGame>>>, showHeaders: Boolean, finding: String?,
    state: androidx.compose.foundation.lazy.grid.LazyGridState, firstCard: FocusRequester,
    onRestoreFailed: () -> Unit, onPick: (SportsGame, Boolean) -> Unit,
) {
    val firstKey = groups.firstOrNull()?.let { (l, g) -> g.firstOrNull()?.let { l.id + "-" + it.id } }
    val back = remember { FocusRequester() }
    // Back from a game: scroll to the card that was opened and focus it.
    val restore = Sports.restoreFocus.value
    LaunchedEffect(restore) {
        if (!restore) return@LaunchedEffect
        // Cleared only at the end: clearing it first restarted this effect (its key changed) and
        // cancelled it before it could move the focus, so the side menu kept it instead.
        val key = Sports.lastGame
        var i = 0; var at = -1
        for ((l, g) in groups) {
            if (showHeaders) i++
            for (game in g) { if (l.id + "-" + game.id == key) at = i; i++ }
        }
        kotlinx.coroutines.delay(150)
        val ok = at >= 0 && runCatching { state.scrollToItem(maxOf(0, at - 3)) }.isSuccess && focusWhenReady(back)
        if (!ok) onRestoreFailed()
        Sports.restoreFocus.value = false
    }
    LazyVerticalGrid(
        GridCells.Fixed(3),
        // Focus arriving from outside (the leagues, the header) lands on the first game, not on
        // whichever card happens to be level with where it came from.
        Modifier.fillMaxSize().focusProperties {
            enter = { if (state.firstVisibleItemIndex <= 1) firstCard else FocusRequester.Default }
        },
        state = state,
        contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp, start = 2.dp, end = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for ((league, games) in groups) {
            if (showHeaders) item(key = "h-" + league.id, span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    LeagueMark(league, 22.dp); SpacerW(8.dp); Caption(league.name)
                }
            }
            items(games, key = { league.id + "-" + it.id }) { g ->
                val key = league.id + "-" + g.id
                val fr = Modifier
                    .then(if (key == firstKey) Modifier.focusRequester(firstCard) else Modifier)
                    .then(if (key == Sports.lastGame) Modifier.focusRequester(back) else Modifier)
                GameCard(g, finding == g.id, Sports.isFavorite(g), Sports.multi.any { it.id == g.id }, fr,
                    onLongClick = { onPick(g, true) }) { onPick(g, false) }
            }
        }
    }
}

@Composable
private fun GameCard(g: SportsGame, finding: Boolean, favorite: Boolean, inMulti: Boolean, modifier: Modifier, onLongClick: () -> Unit, onClick: () -> Unit) {
    val h24 = Fmt.is24()
    Focusable(onClick, Modifier.fillMaxWidth().then(modifier), radius = 14.dp, focusScale = 1.03f, onLongClick = onLongClick) { f ->
        Column(Modifier.fillMaxWidth().card(radius = 14.dp, highlighted = g.state == GameState.Live).padding(horizontal = 11.dp, vertical = 9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (favorite) { Icon(Icons.Filled.Star, tint = Gold, size = 11.dp); SpacerW(3.dp) }
                LeagueById[g.league]?.let { LeagueMark(it, 13.dp); SpacerW(4.dp) }
                T(LeagueById[g.league]?.short.orEmpty(), Modifier.weight(1f), size = 9.sp, weight = FontWeight.Bold, color = C.label)
                if (inMulti) { Icon(Icons.Filled.GridView, tint = C.cyan, size = 11.dp); SpacerW(5.dp) }
                Status(g, h24)
            }
            SpacerH(5.dp)
            TeamLine(g.away, g.home, g)
            SpacerH(3.dp)
            TeamLine(g.home, g.away, g)
            Box(Modifier.padding(vertical = 6.dp).fillMaxWidth().height(1.dp).background(C.stroke))
            Row(Modifier.height(22.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Tv, tint = C.dim, size = 11.dp); SpacerW(4.dp)
                T(g.networks.joinToString(", ").ifEmpty { "No TV listed" }, Modifier.weight(1f), size = 9.5.sp, color = C.dim)
                if (g.state != GameState.Final) {
                    Row(Modifier.clip(RoundedCornerShape(7.dp)).background(if (f) Brush1(C.text) else C.gradient).padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.PlayArrow, tint = if (f) C.bg else Color.White, size = 11.dp)
                        SpacerW(2.dp)
                        T(if (finding) "Finding…" else "Watch", size = 9.sp, weight = FontWeight.Bold, color = if (f) C.bg else Color.White)
                    }
                }
            }
        }
    }
}

private fun Brush1(c: Color) = androidx.compose.ui.graphics.Brush.linearGradient(listOf(c, c))

@Composable
private fun Status(g: SportsGame, h24: Boolean) {
    val (text, fg, bg) = when (g.state) {
        GameState.Live -> Triple(g.detail, LiveRed, LiveRed.copy(alpha = 0.16f))
        GameState.Pre -> Triple(preText(g, h24), C.text.copy(alpha = 0.85f), C.surfaceHigh)
        GameState.Final -> Triple(g.detail, C.dim, C.surfaceHigh)
    }
    Row(Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 7.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        if (g.state == GameState.Live) { Box(Modifier.size(5.dp).clip(CircleShape).background(LiveRed)); SpacerW(4.dp) }
        T(text, size = 9.sp, weight = FontWeight.Bold, color = fg)
    }
}

@Composable
internal fun TeamLine(team: SportsTeam, other: SportsTeam, g: SportsGame) {
    val losing = g.state != GameState.Pre && (team.score?.toIntOrNull() ?: 0) < (other.score?.toIntOrNull() ?: 0)
    val alpha = if (losing) 0.55f else 1f
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(22.dp).clip(CircleShape).background(team.color?.let { parseHex(it) } ?: C.surfaceHigh), contentAlignment = Alignment.Center) {
            T(team.abbr, size = 7.sp, weight = FontWeight.Bold, color = Color.White)
            if (team.logo != null) {
                Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.92f)))
                RemoteImage(team.logo, Modifier.fillMaxSize().padding(3.dp), sizePx = 64)
            }
        }
        SpacerW(7.dp)
        T(team.name, Modifier.weight(1f, fill = false), size = 12.5.sp, weight = FontWeight.Bold, color = C.text.copy(alpha = alpha))
        team.record?.let { SpacerW(5.dp); T(it, size = 8.5.sp, color = C.dim) }
        Box(Modifier.weight(1f))
        if (g.state != GameState.Pre) team.score?.let { T(it, size = 16.sp, weight = FontWeight.ExtraBold, color = C.text.copy(alpha = alpha)) }
    }
}

/** Shown when no channel is certain to have the game: the likely ones, best first. */
@Composable
private fun GameChannelDialog(
    g: SportsGame, matches: List<app.adamtv.tv.data.GameMatch>,
    onPlay: (app.adamtv.tv.data.Channel) -> Unit, onFind: (String) -> Unit, onDismiss: () -> Unit,
) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        val first = remember { androidx.compose.ui.focus.FocusRequester() }
        Column(Modifier.width(560.dp).clip(RoundedCornerShape(20.dp)).background(C.panel).padding(20.dp)) {
            T("${g.away.name} at ${g.home.name}", size = 19.sp, weight = FontWeight.Bold)
            SpacerH(4.dp)
            T(if (matches.isEmpty()) "No channel in your playlist seems to show this game."
              else "Pick a channel. The ones whose guide lists this game are at the top.", size = 12.sp, color = C.dim, maxLines = 2)
            SpacerH(12.dp)
            LazyColumn(Modifier.height(if (matches.isEmpty()) 0.dp else 300.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(matches.size) { i ->
                    val m = matches[i]
                    Focusable({ onPlay(m.channel) }, Modifier.fillMaxWidth().height(48.dp)
                        .then(if (i == 0) Modifier.focusRequester(first) else Modifier), radius = 10.dp) {
                        Row(Modifier.fillMaxSize().card(radius = 10.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            RemoteImage(m.channel.logo, Modifier.size(34.dp, 24.dp), sizePx = 80)
                            SpacerW(10.dp)
                            Column(Modifier.weight(1f)) {
                                T(m.channel.name, size = 13.sp, weight = FontWeight.SemiBold)
                                m.programme?.let { T(it, size = 10.5.sp, color = C.dim) }
                            }
                            if (m.streaming == false) {
                                Box(Modifier.clip(RoundedCornerShape(50)).background(C.surfaceHigh).padding(horizontal = 8.dp, vertical = 2.dp)) {
                                    T("Not streaming now", size = 9.5.sp, weight = FontWeight.Bold, color = C.dim)
                                }
                            } else if (m.score >= app.adamtv.tv.data.GameMatch.SURE) {
                                Box(Modifier.clip(RoundedCornerShape(50)).background(C.gradient).padding(horizontal = 8.dp, vertical = 2.dp)) {
                                    T("Showing it", size = 9.5.sp, weight = FontWeight.Bold, color = Color.White)
                                }
                            }
                        }
                    }
                }
            }
            SpacerH(12.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (n in g.networks.take(2)) Pill("Search $n", { onFind(n) })
                Pill("Cancel", onDismiss, if (matches.isEmpty()) Modifier.focusRequester(first) else Modifier)
            }
        }
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(100); runCatching { first.requestFocus() } }
    }
}

/** The league's own logo once the feed has given it, else the sport's icon. */
@Composable
internal fun LeagueMark(league: League, size: androidx.compose.ui.unit.Dp) {
    val logo = Sports.leagueLogos[league.id]
    if (logo != null) RemoteImage(logo, Modifier.size(size), sizePx = 64)
    else Icon(sportIcon(league.sport), tint = C.label, size = size * 0.8f)
}
