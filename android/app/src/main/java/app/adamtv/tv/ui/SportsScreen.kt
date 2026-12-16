package app.adamtv.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SportsBaseball
import androidx.compose.material.icons.filled.SportsBasketball
import androidx.compose.material.icons.filled.SportsFootball
import androidx.compose.material.icons.filled.SportsHockey
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.adamtv.tv.data.BoxScore
import app.adamtv.tv.data.GameState
import app.adamtv.tv.data.League
import app.adamtv.tv.data.LeagueById
import app.adamtv.tv.data.Leagues
import app.adamtv.tv.data.Prefs
import app.adamtv.tv.data.Sports
import app.adamtv.tv.data.SportsGame
import app.adamtv.tv.data.SportsTeam
import app.adamtv.tv.data.findChannels
import app.adamtv.tv.data.racingChannels
import app.adamtv.tv.data.verifyStreams
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private const val ALL = "all"
private const val FAV = "fav"
/** Horse racing: channels from the playlist, not a scores feed. Switch off in Settings > Sports. */
internal const val RACING_ID = "racing"
internal val LiveRed = Color(0xFFFF4D61)
internal val Gold = Color(0xFFFFC542)
private val StatsGold = Color(0xFFFFD76A)

internal fun sportIcon(sport: String): ImageVector = when (sport) {
    "Basketball" -> Icons.Filled.SportsBasketball
    "Hockey" -> Icons.Filled.SportsHockey
    "Football" -> Icons.Filled.SportsFootball
    "Baseball" -> Icons.Filled.SportsBaseball
    "Soccer" -> Icons.Filled.SportsSoccer
    else -> Icons.Filled.EmojiEvents
}

/** Days offered in Sports: yesterday, today and the next two. */
private val DAYS = listOf(-1, 0, 1, 2)

private class GameSection(val id: String, val title: String, val league: League?, val games: List<SportsGame>)

/**
 * Sports, "Scoreboard" layout: today's scores across the top, league tabs (resting on one shows
 * its games), the games as rows grouped by league, and a score bug on the right that follows the
 * game in focus (period scores, key stat, win probability, latest scoring play). OK on a game =
 * Watch (the channel showing it, or a short list when it can't be sure). Hold OK, or Stats in the
 * score bug = every stat: box score, team stats, leaders, players, game info, your teams,
 * reminders, Multiview, choose a channel. Sizes come from the screen, so nothing is cut off.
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
    val racingOn = RACING_ID !in Prefs.sportsOff
    if (selected != ALL && selected != FAV && !(selected == RACING_ID && racingOn) && leagues.none { it.id == selected }) selected = ALL
    val racing = selected == RACING_ID
    val scope = rememberCoroutineScope()
    val day = Sports.dayOffset.intValue
    var finding by remember { mutableStateOf<String?>(null) }
    var choice by remember { mutableStateOf<Pair<SportsGame, List<app.adamtv.tv.data.GameMatch>>?>(null) }
    var detail by remember { mutableStateOf<SportsGame?>(null) }
    var standings by remember { mutableStateOf<League?>(null) }
    var openingMulti by remember { mutableStateOf(false) }
    /** Building a Multiview: OK on a game adds or removes it, and nothing plays until it's opened. */
    var picking by remember { mutableStateOf(false) }
    /** Games Multiview couldn't find a channel for (shown under the title). */
    var multiNote by remember { mutableStateOf<String?>(null) }
    /** Game in the score bug (follows the focus in the list). */
    var focusId by remember { mutableStateOf<String?>(null) }
    val boxes = remember { mutableStateMapOf<String, BoxScore>() }
    val listState = remember(selected, day) { LazyListState() }
    val firstRow = remember { FocusRequester() }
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
            val missed = ArrayList<String>()
            for (g in Sports.multi.toList()) {
                // Prefer a channel that is on the air now, like Watch does.
                val found = runCatching { live.verifyStreams(live.findChannels(g)) }.getOrDefault(emptyList())
                val m = found.firstOrNull { it.score >= 40 && it.streaming != false && chans.none { c -> c.id == it.channel.id } }
                    ?: found.firstOrNull { chans.none { c -> c.id == it.channel.id } }
                if (m != null) chans.add(m.channel) else missed.add(g.away.abbr + "–" + g.home.abbr)
            }
            openingMulti = false
            multiNote = if (missed.isEmpty()) null else "No channel found for " + missed.joinToString(", ")
            if (chans.isNotEmpty()) { Sports.multi.clear(); picking = false; onMultiview(chans) }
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

    val current = LeagueById[selected]?.takeIf { l -> leagues.any { it.id == l.id } }
    val sections: List<GameSection> = when {
        current != null -> listOf(GameSection(current.id, current.name, current, Sports.sortedForYou(Sports.games(current.id))))
            .filter { it.games.isNotEmpty() }
        selected == FAV -> leagues.map { l -> GameSection(l.id, l.name, l, Sports.sortedForYou(Sports.games(l.id).filter { Sports.isFavorite(it) })) }
            .filter { it.games.isNotEmpty() }
        else -> buildList {
            val f = Sports.sortedForYou(leagues.flatMap { Sports.games(it.id) }.filter { Sports.isFavorite(it) })
            if (f.isNotEmpty()) add(GameSection(FAV, "My teams", null, f))
            for (l in leagues) Sports.games(l.id).takeIf { it.isNotEmpty() }?.let { add(GameSection(l.id, l.name, l, Sports.sortedForYou(it))) }
        }
    }
    val ordered = sections.flatMap { it.games }.distinctBy { it.id }
    val focusGame = ordered.firstOrNull { it.id == focusId }
        ?: focusId?.let { id -> leagues.firstNotNullOfOrNull { l -> Sports.games(l.id, 0).firstOrNull { it.id == id } } }
        ?: ordered.firstOrNull()
    // Box score for the score bug: shortly after a game gets the focus, then every 30 s while it's on.
    LaunchedEffect(focusGame?.id, focusGame?.state) {
        val g = focusGame ?: return@LaunchedEffect
        delay(300)
        while (true) {
            Sports.boxScore(g)?.let { boxes[g.id] = it }
            if (g.state != GameState.Live) break
            delay(30_000)
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val bugW = (maxWidth * 0.32f).coerceIn(230.dp, 340.dp)
        val tintA = focusGame?.away?.color?.let { parseHex(it) } ?: C.cyan
        val tintB = focusGame?.home?.color?.let { parseHex(it) } ?: C.violet
        val k = if (C.light) 0.14f else 0.30f
        Box(Modifier.fillMaxSize().drawBehind {
            val r1 = size.width * 0.45f
            drawCircle(Brush.radialGradient(listOf(tintA.copy(alpha = k), Color.Transparent), center = Offset(size.width * 0.7f, size.height * 0.2f), radius = r1),
                radius = r1, center = Offset(size.width * 0.7f, size.height * 0.2f))
            val r2 = size.width * 0.4f
            drawCircle(Brush.radialGradient(listOf(tintB.copy(alpha = k * 0.85f), Color.Transparent), center = Offset(size.width, size.height * 0.8f), radius = r2),
                radius = r2, center = Offset(size.width, size.height * 0.8f))
        })
        Column(Modifier.fillMaxSize().padding(start = 4.dp, end = 16.dp, top = 12.dp, bottom = 10.dp)) {
            ScoreStrip(Sports.ticker(), focusGame?.id)
            Header(current, selected == FAV, leagues, selected, day, sections.flatMap { it.games },
                onLeague = { selected = it; focusId = null },
                onDay = { Sports.dayOffset.intValue = it; focusId = null; scope.launch { Sports.refreshDue() } },
                onStandings = current?.takeIf { it.tsdb.isEmpty() }?.let { l -> { standings = l } },
                racing = racing, racingOn = racingOn,
                picking = picking, picked = Sports.multi.size, openingMulti = openingMulti, note = multiNote,
                onPickMode = { on -> picking = on; multiNote = null; if (!on) Sports.multi.clear() },
                onMulti = { openMulti() },
                onDown = { scope.launch { runCatching { listState.scrollToItem(0) }; focusWhenReady(firstRow) }; true },
            ) { scope.launch { Sports.refreshNow() } }
            if (racing) RacingPane(live, bugW, firstRow, Modifier.weight(1f).fillMaxWidth()) { onPlay(it, emptyList()) }
            else Row(Modifier.weight(1f).fillMaxWidth()) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    when {
                        leagues.isEmpty() -> Centered("All leagues are switched off. Turn some on in Settings > Sports.")
                        sections.isNotEmpty() -> GameList(sections, finding, focusGame?.id, picking, listState, firstRow,
                            onRestoreFailed = { runCatching { entry?.requestFocus() } },
                            onFocusGame = { focusId = it.id }) { g, hold ->
                            Sports.lastGame = g.league + "-" + g.id
                            when {
                                // Building a Multiview: OK only adds or removes the game; nothing plays yet.
                                picking && !hold -> if (g.state != GameState.Final) Sports.toggleMulti(g)
                                hold || g.state == GameState.Final -> detail = g
                                else -> watch(g, false)
                            }
                        }
                        selected == FAV -> Centered(if (Prefs.sportsFavorites.isEmpty()) "No teams yet. Hold OK on a game and star your teams."
                            else "Your teams don't play ${dayWord(day)}")
                        current != null -> when {
                            Sports.hasFailed(current.id) -> Centered("Couldn't load ${current.name} scores. Trying again shortly.")
                            !Sports.isLoaded(current.id) -> Centered("Loading scores…")
                            current.tsdb.isNotEmpty() && Prefs.sportsDbKey.isBlank() ->
                                Centered("No ${current.name} games found ${dayWord(day)}. The free feed lists only a few games a day.")
                            else -> Centered("No ${current.name} games ${dayWord(day)}")
                        }
                        leagues.all { Sports.isLoaded(it.id) || Sports.hasFailed(it.id) } -> Centered("No games ${dayWord(day)} in your leagues")
                        else -> Centered("Loading scores…")
                    }
                }
                if (focusGame != null) {
                    SpacerW(12.dp)
                    ScoreBug(focusGame, boxes[focusGame.id], finding == focusGame.id, Modifier.width(bugW).fillMaxHeight(),
                        onWatch = { watch(focusGame, false) },
                        onChoose = { watch(focusGame, true) },
                        onMulti = { Sports.toggleMulti(focusGame) },
                        onRemind = { Sports.toggleReminder(focusGame) },
                    ) { Sports.lastGame = focusGame.league + "-" + focusGame.id; detail = focusGame }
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

private fun dayWord(d: Int) = when (d) {
    0 -> "today"; 1 -> "tomorrow"; -1 -> "yesterday"
    else -> "on " + SimpleDateFormat("EEE MMM d", Locale.getDefault()).format(Date(Sports.dayMillis(d)))
}

private fun losing(t: SportsTeam, o: SportsTeam, g: SportsGame) =
    g.state != GameState.Pre && (t.score?.toIntOrNull() ?: 0) < (o.score?.toIntOrNull() ?: 0)

private fun Modifier.glass(radius: androidx.compose.ui.unit.Dp, on: Boolean = false): Modifier {
    val shape = RoundedCornerShape(radius)
    return this.clip(shape).background(C.text.copy(alpha = if (on) 0.15f else 0.065f))
        .border(if (on) 1.5.dp else 1.dp, C.text.copy(alpha = if (on) 0.36f else 0.12f), shape)
}

/** Today's games as small score boxes (display only; the list below is what you move through). */
@Composable
private fun ScoreStrip(games: List<SportsGame>, selected: String?) {
    val state = rememberLazyListState()
    val h24 = Fmt.is24()
    LaunchedEffect(selected) {
        val i = games.indexOfFirst { it.id == selected }
        if (i >= 0) runCatching { state.animateScrollToItem(maxOf(0, i - 1)) }
    }
    Box(Modifier.fillMaxWidth().height(46.dp).glass(14.dp)) {
        if (games.isEmpty()) {
            T("No games today in your leagues", Modifier.align(Alignment.CenterStart).padding(start = 14.dp), size = 11.sp, color = C.dim)
        } else {
            LazyRow(Modifier.fillMaxSize().focusProperties { canFocus = false }, state = state, userScrollEnabled = false) {
                items(games, key = { it.league + "-" + it.id }) { g ->
                    val on = g.id == selected
                    Column(Modifier.width(108.dp).fillMaxHeight().background(if (on) C.text.copy(alpha = 0.16f) else Color.Transparent)
                        .padding(horizontal = 8.dp, vertical = 4.dp), verticalArrangement = Arrangement.Center) {
                        Row {
                            T(if (g.state == GameState.Pre) preText(g, h24) else g.detail, Modifier.weight(1f), size = 8.sp,
                                weight = FontWeight.Bold, color = if (g.state == GameState.Live) LiveRed else C.dim)
                            T(LeagueById[g.league]?.short.orEmpty(), size = 8.sp, weight = FontWeight.Bold, color = C.dim)
                        }
                        StripLine(g.away, g.home, g, Sports.isFavorite(g))
                        StripLine(g.home, g.away, g, false)
                    }
                    Box(Modifier.width(1.dp).fillMaxHeight().background(C.text.copy(alpha = 0.09f)))
                }
            }
        }
    }
}

@Composable
private fun StripLine(t: SportsTeam, o: SportsTeam, g: SportsGame, star: Boolean) {
    val c = C.text.copy(alpha = if (losing(t, o, g)) 0.5f else 1f)
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (star) { Icon(Icons.Filled.Star, tint = Gold, size = 8.dp); SpacerW(2.dp) }
        T(t.abbr, Modifier.weight(1f), size = 11.sp, weight = FontWeight.SemiBold, color = c)
        if (g.state != GameState.Pre) T(t.score.orEmpty(), size = 11.sp, weight = FontWeight.SemiBold, color = c)
    }
}

@Composable
private fun Header(
    league: League?, favs: Boolean, leagues: List<League>, selected: String, day: Int, games: List<SportsGame>,
    onLeague: (String) -> Unit, onDay: (Int) -> Unit, onStandings: (() -> Unit)?,
    racing: Boolean, racingOn: Boolean,
    picking: Boolean, picked: Int, openingMulti: Boolean, note: String?, onPickMode: (Boolean) -> Unit, onMulti: () -> Unit,
    onDown: () -> Boolean, onRefresh: () -> Unit,
) {
    val h24 = Fmt.is24()
    val parts = buildList {
        games.count { it.state == GameState.Live }.takeIf { it > 0 }?.let { add("$it live") }
        games.count { it.state == GameState.Pre }.takeIf { it > 0 }?.let { add("$it upcoming") }
        games.count { it.state == GameState.Final }.takeIf { it > 0 }?.let { add("$it final") }
        Sports.updated.longValue.takeIf { it > 0 }?.let { add("updated ${Fmt.time(it, h24)}") }
    }
    val entry = LocalGroupEntry.current
    Row(Modifier.fillMaxWidth().padding(top = 9.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.widthIn(max = 150.dp)) {
            T(if (racing) "Horse Racing" else league?.name ?: if (favs) "My teams" else "Scores", size = 19.sp, weight = FontWeight.Bold)
            when {
                racing -> T("Racing channels in your playlist", size = 9.sp, color = C.dim)
                note != null -> T(note, size = 9.sp, color = Gold)
                picking -> T("OK adds a game · $picked of 4 picked", size = 9.sp, weight = FontWeight.SemiBold, color = C.cyan)
                else -> T(parts.joinToString(" · "), size = 9.sp, color = C.dim)
            }
        }
        SpacerW(10.dp)
        // League tabs: resting on one shows its games, like the groups elsewhere; ▼ goes to the first game.
        val tabs = buildList {
            val all = leagues.flatMap { Sports.games(it.id) }
            add(Triple(ALL, "All", all.count { it.state == GameState.Live }))
            if (Prefs.sportsFavorites.isNotEmpty()) add(Triple(FAV, "My teams", all.count { it.state == GameState.Live && Sports.isFavorite(it) }))
            for (l in leagues) add(Triple(l.id, l.short, Sports.games(l.id).count { it.state == GameState.Live }))
            if (racingOn) add(Triple(RACING_ID, "Racing", 0))
        }
        val tabState = rememberLazyListState()
        LaunchedEffect(Unit) { tabs.indexOfFirst { it.first == selected }.takeIf { it > 0 }?.let { runCatching { tabState.scrollToItem(it) } } }
        LazyRow(Modifier.weight(1f).height(34.dp).glass(12.dp), state = tabState,
            contentPadding = PaddingValues(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            items(tabs, key = { it.first }) { (id, name, liveCount) ->
                val on = id == selected || (id == ALL && league == null && !favs && !racing)
                Focusable({ onLeague(id); onDown() }, Modifier.fillMaxHeight()
                    .onDownKey(onDown)
                    .then(if (on && entry != null) Modifier.focusRequester(entry) else Modifier),
                    radius = 9.dp, onFocus = { if (it && id != selected) onLeague(id) }) { f ->
                    Row(Modifier.fillMaxHeight().background(if (on) C.text.copy(alpha = 0.92f) else Color.Transparent).padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        val fg = if (on) C.bg else if (f) C.text else C.text.copy(alpha = 0.75f)
                        if (id == FAV) { Icon(Icons.Filled.Star, tint = Gold, size = 10.dp); SpacerW(3.dp) }
                        LeagueById[id]?.let { l -> Sports.leagueLogos[l.id]?.let { RemoteImage(it, Modifier.size(13.dp), sizePx = 40); SpacerW(4.dp) } }
                        T(name, size = 11.sp, weight = if (on) FontWeight.Bold else FontWeight.SemiBold, color = fg)
                        if (liveCount > 0) { SpacerW(3.dp); T("●$liveCount", size = 8.5.sp, weight = FontWeight.Bold, color = LiveRed) }
                    }
                }
            }
        }
        SpacerW(8.dp)
        if (racing) {
            // No days, Multiview or standings for racing.
        } else if (picking) {
            // While picking, the days make way for Open / Cancel.
            DayPill(if (openingMulti) "Finding channels…" else "Open Multiview ($picked)", picked >= 2) { if (picked >= 2) onMulti() }
            SpacerW(5.dp)
            DayPill("Cancel", false) { onPickMode(false) }
            SpacerW(5.dp)
        } else {
            DayPill(if (picked > 0) "Multiview ($picked)" else "Multiview", picked > 0) { onPickMode(true) }
            SpacerW(5.dp)
            if (onStandings != null) { DayPill("Standings", false, onStandings); SpacerW(5.dp) }
        }
        if (!picking && !racing) for (d in DAYS) {
            val label = when (d) {
                0 -> "Today"; 1 -> "Tmrw"; -1 -> "Yest"
                else -> SimpleDateFormat("EEE", Locale.getDefault()).format(Date(Sports.dayMillis(d)))
            }
            DayPill(label, day == d) { onDay(d) }
            SpacerW(4.dp)
        }
        Focusable(onRefresh, Modifier.size(30.dp), radius = 15.dp) { f ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Refresh, tint = if (f) C.text else C.dim, size = 15.dp) }
        }
    }
}

private fun Modifier.onDownKey(action: () -> Boolean): Modifier = this.onPreviewKeyEvent { e ->
    e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown && e.key == androidx.compose.ui.input.key.Key.DirectionDown && action()
}

@Composable
internal fun DayPill(text: String, on: Boolean, onClick: () -> Unit) {
    Focusable(onClick, Modifier.height(28.dp), radius = 14.dp, focusScale = 1.04f) { f ->
        Box(
            Modifier.fillMaxHeight().background(if (on) C.text else C.surfaceHigh).padding(horizontal = 11.dp),
            contentAlignment = Alignment.Center,
        ) { T(text, size = 11.sp, weight = FontWeight.SemiBold, color = if (on) C.bg else if (f) C.text else C.dim) }
    }
}

/** Focuses [fr] as soon as its item is laid out (a slow Fire TV can take a few frames). */
private suspend fun focusWhenReady(fr: FocusRequester): Boolean {
    repeat(12) {
        delay(50)
        if (runCatching { fr.requestFocus() }.isSuccess) return true
    }
    return false
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun GameList(
    sections: List<GameSection>, finding: String?, focused: String?, picking: Boolean, state: LazyListState, firstRow: FocusRequester,
    onRestoreFailed: () -> Unit, onFocusGame: (SportsGame) -> Unit, onPick: (SportsGame, Boolean) -> Unit,
) {
    val firstKey = sections.firstOrNull()?.let { s -> s.games.firstOrNull()?.let { s.id + "-" + it.id } }
    val back = remember { FocusRequester() }
    // Back from a game: scroll to the row that was opened and focus it.
    val restore = Sports.restoreFocus.value
    LaunchedEffect(restore) {
        if (!restore) return@LaunchedEffect
        // Cleared only at the end: clearing it first restarted this effect (its key changed) and
        // cancelled it before it could move the focus, so the menu kept it instead.
        val key = Sports.lastGame
        var i = 0; var at = -1
        for (s in sections) {
            i++
            for (g in s.games) { if (g.league + "-" + g.id == key && at < 0) at = i; i++ }
        }
        delay(150)
        val ok = at >= 0 && runCatching { state.scrollToItem(maxOf(0, at - 3)) }.isSuccess && focusWhenReady(back)
        if (!ok) onRestoreFailed()
        Sports.restoreFocus.value = false
    }
    val h24 = Fmt.is24()
    LazyColumn(
        // Focus arriving from outside (the tabs) lands on the first game, not whichever row is level.
        Modifier.fillMaxSize().focusProperties {
            enter = { if (state.firstVisibleItemIndex <= 1) firstRow else FocusRequester.Default }
        },
        state = state,
        contentPadding = PaddingValues(top = 2.dp, bottom = 16.dp, start = 2.dp, end = 4.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        for (s in sections) {
            item(key = "h-" + s.id) {
                Row(Modifier.padding(top = 4.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (s.league != null) { LeagueMark(s.league, 15.dp); SpacerW(6.dp) } else { Icon(Icons.Filled.Star, tint = Gold, size = 11.dp); SpacerW(5.dp) }
                    T("${s.title.uppercase()} · ${s.games.size} ${if (s.games.size == 1) "GAME" else "GAMES"}", size = 9.5.sp, weight = FontWeight.Bold, color = C.dim)
                }
            }
            items(s.games, key = { s.id + "-" + it.id }) { g ->
                val key = s.id + "-" + g.id
                val fr = Modifier
                    .then(if (key == firstKey) Modifier.focusRequester(firstRow) else Modifier)
                    .then(if (g.league + "-" + g.id == Sports.lastGame) Modifier.focusRequester(back) else Modifier)
                GameRow(g, g.id == focused, finding == g.id, Sports.isFavorite(g), Sports.multi.any { it.id == g.id },
                    Sports.hasReminder(g), h24, picking, fr, onFocus = { onFocusGame(g) }, onLongClick = { onPick(g, true) }) { onPick(g, false) }
            }
        }
    }
}

@Composable
private fun GameRow(
    g: SportsGame, selected: Boolean, finding: Boolean, favorite: Boolean, inMulti: Boolean, reminder: Boolean, h24: Boolean,
    picking: Boolean, modifier: Modifier, onFocus: () -> Unit, onLongClick: () -> Unit, onClick: () -> Unit,
) {
    Focusable(onClick, Modifier.fillMaxWidth().height(52.dp).then(modifier), radius = 14.dp, focusScale = 1.015f,
        onLongClick = onLongClick, onFocus = { if (it) onFocus() }) { f ->
        Row(Modifier.fillMaxSize().glass(14.dp, on = selected).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(64.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (g.state == GameState.Live) { Box(Modifier.size(5.dp).clip(CircleShape).background(LiveRed)); SpacerW(3.dp) }
                    T(if (g.state == GameState.Pre) preText(g, h24) else g.detail, size = 9.5.sp, weight = FontWeight.Bold,
                        color = when (g.state) { GameState.Live -> LiveRed; GameState.Final -> C.dim; else -> C.text.copy(alpha = 0.85f) })
                }
                if (g.state != GameState.Final && g.networks.isNotEmpty()) T(g.networks.first(), size = 8.sp, color = C.dim)
            }
            Column(Modifier.weight(1f)) {
                RowTeam(g.away, g.home, g, favorite, inMulti)
                RowTeam(g.home, g.away, g, false, false)
            }
            if (g.state != GameState.Pre) {
                Column(Modifier.width(34.dp), horizontalAlignment = Alignment.End) {
                    T(g.away.score.orEmpty(), size = 14.sp, weight = FontWeight.ExtraBold, color = C.text.copy(alpha = if (losing(g.away, g.home, g)) 0.45f else 1f))
                    T(g.home.score.orEmpty(), size = 14.sp, weight = FontWeight.ExtraBold, color = C.text.copy(alpha = if (losing(g.home, g.away, g)) 0.45f else 1f))
                }
            }
            SpacerW(8.dp)
            val (label, icon) = when {
                picking && g.state == GameState.Final -> "Over" to Icons.Filled.ViewList
                picking && inMulti -> "Added" to Icons.Filled.CheckCircle
                picking -> "Add" to Icons.Filled.GridView
                finding -> "Finding…" to Icons.Filled.PlayArrow
                g.state == GameState.Final -> "Stats" to Icons.Filled.ViewList
                else -> "Watch" to Icons.Filled.PlayArrow
            }
            val solid = if (picking) inMulti || f else f || selected
            Row(Modifier.width(72.dp).height(26.dp).clip(RoundedCornerShape(9.dp))
                .background(if (solid && g.state != GameState.Final) C.text else C.text.copy(alpha = 0.1f)),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                val fg = if (solid && g.state != GameState.Final) C.bg else C.text
                if (g.state == GameState.Pre && reminder) { Icon(Icons.Filled.NotificationsActive, tint = if (solid) C.bg else Gold, size = 10.dp); SpacerW(3.dp) }
                Icon(icon, tint = fg, size = 11.dp); SpacerW(3.dp)
                T(label, size = 10.sp, weight = FontWeight.Bold, color = fg)
            }
        }
    }
}

@Composable
private fun RowTeam(t: SportsTeam, o: SportsTeam, g: SportsGame, star: Boolean, multi: Boolean) {
    val c = C.text.copy(alpha = if (losing(t, o, g)) 0.55f else 1f)
    Row(Modifier.height(21.dp), verticalAlignment = Alignment.CenterVertically) {
        TeamDot(t, 17.dp)
        SpacerW(6.dp)
        T(t.name, Modifier.weight(1f, fill = false), size = 12.5.sp, weight = FontWeight.Bold, color = c)
        if (star) { SpacerW(4.dp); Icon(Icons.Filled.Star, tint = Gold, size = 10.dp) }
        if (multi) { SpacerW(4.dp); Icon(Icons.Filled.GridView, tint = C.cyan, size = 10.dp) }
    }
}

@Composable
private fun TeamDot(t: SportsTeam, size: androidx.compose.ui.unit.Dp) {
    Box(Modifier.size(size).clip(CircleShape).background(t.color?.let { parseHex(it) } ?: C.surfaceHigh), contentAlignment = Alignment.Center) {
        T(t.abbr, size = (size.value * 0.3f).sp, weight = FontWeight.Bold, color = Color.White)
        if (t.logo != null) {
            Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.92f)))
            RemoteImage(t.logo, Modifier.fillMaxSize().padding(size * 0.14f), sizePx = (size.value * 3).toInt())
        }
    }
}

/** The sport's key stat from the box score: (short column title, bar label, away, home). */
private fun keyStat(g: SportsGame, box: BoxScore?): List<String>? {
    val stats = box?.stats.orEmpty()
    if (stats.isEmpty()) return null
    val wanted = when (LeagueById[g.league]?.sport) {
        "Hockey" -> listOf("SOG" to listOf("shots on goal", "shots", "sog"))
        "Basketball" -> listOf("FG%" to listOf("field goal %", "fg%", "field goal percentage"))
        "Football" -> listOf("YDS" to listOf("total yards", "yards"))
        "Soccer" -> listOf("SOG" to listOf("shots on target", "on target", "shots on goal", "sog"), "SH" to listOf("shots"))
        "Baseball" -> listOf("H" to listOf("hits"))
        else -> emptyList()
    }
    for ((short, names) in wanted) for (n in names) {
        val s = stats.firstOrNull { it.first.lowercase() == n } ?: continue
        return listOf(short, if (s.first.length <= 3) s.first.uppercase() else s.first, s.second, s.third)
    }
    return null
}

private fun periodsFor(g: SportsGame, box: BoxScore?): List<String> {
    box?.periods?.takeIf { it.isNotEmpty() }?.let { return it }
    val n = maxOf(g.away.lines.size, g.home.lines.size)
    val sport = LeagueById[g.league]?.sport
    val reg = if (sport == "Hockey") 3 else if (sport == "Soccer" || g.league == "ncaab") 2 else if (sport == "Baseball") 9 else 4
    return (0 until n).map { if (it < reg || sport == "Baseball") "${it + 1}" else if (it == reg) "OT" else "OT${it - reg + 1}" }
}

/**
 * The game in focus: score, period by period with the sport's key stat, that stat and the win
 * probability as bars, the latest scoring play, and Watch / Multiview or Remind / Stats.
 */
@Composable
private fun ScoreBug(
    g: SportsGame, box: BoxScore?, finding: Boolean, modifier: Modifier,
    onWatch: () -> Unit, onChoose: () -> Unit, onMulti: () -> Unit, onRemind: () -> Unit, onStats: () -> Unit,
) {
    val h24 = Fmt.is24()
    val league = LeagueById[g.league]
    val ac = g.away.color?.let { parseHex(it) } ?: Color(0xFF3F73E0)
    val hc = g.home.color?.let { parseHex(it) } ?: Color(0xFFC8414C)
    val ks = keyStat(g, box)
    val periods = periodsFor(g, box)
    Column(modifier.glass(20.dp).verticalScroll(rememberScrollState()).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val venue = box?.info?.firstOrNull { it.first == "Venue" }?.second?.substringBefore(",")
            T(listOfNotNull(league?.name, venue).joinToString(" · "), Modifier.weight(1f), size = 9.5.sp, weight = FontWeight.Bold, color = C.dim)
            if (g.state == GameState.Live) T("● LIVE", size = 9.5.sp, weight = FontWeight.ExtraBold, color = LiveRed)
        }
        SpacerH(8.dp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            BugTeam(g.away, Modifier.weight(1f))
            Column(Modifier.weight(1.1f), horizontalAlignment = Alignment.CenterHorizontally) {
                if (g.state == GameState.Pre) {
                    T(preText(g, h24), size = 20.sp, weight = FontWeight.ExtraBold)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        T(g.away.score ?: "–", size = 30.sp, weight = FontWeight.ExtraBold, color = C.text.copy(alpha = if (losing(g.away, g.home, g)) 0.5f else 1f))
                        T(" – ", size = 22.sp, color = C.text.copy(alpha = 0.3f))
                        T(g.home.score ?: "–", size = 30.sp, weight = FontWeight.ExtraBold, color = C.text.copy(alpha = if (losing(g.home, g.away, g)) 0.5f else 1f))
                    }
                }
                T(if (g.state == GameState.Pre) g.networks.firstOrNull().orEmpty() else g.detail.uppercase(), size = 9.5.sp,
                    weight = FontWeight.Bold, color = if (g.state == GameState.Live) LiveRed else C.dim, align = TextAlign.Center)
            }
            BugTeam(g.home, Modifier.weight(1f))
        }
        if (g.state != GameState.Pre && periods.isNotEmpty()) {
            SpacerH(8.dp)
            val colW = if (periods.size > 5) 15.dp else 22.dp
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = if (C.light) 0.05f else 0.16f)).padding(horizontal = 8.dp, vertical = 5.dp)) {
                Row {
                    SpacerW(0.dp); Box(Modifier.weight(1f))
                    for (p in periods) T(p, Modifier.width(colW), size = 8.5.sp, weight = FontWeight.Bold, color = C.dim, align = TextAlign.Center)
                    T("T", Modifier.width(24.dp), size = 8.5.sp, weight = FontWeight.Bold, color = C.dim, align = TextAlign.Center)
                    if (ks != null) T(ks[0], Modifier.width(32.dp), size = 8.5.sp, weight = FontWeight.Bold, color = C.dim, align = TextAlign.Center)
                }
                for ((t, v) in listOf(g.away to ks?.getOrNull(2), g.home to ks?.getOrNull(3))) {
                    Row(Modifier.padding(top = 3.dp)) {
                        T(t.abbr, Modifier.weight(1f), size = 10.sp, weight = FontWeight.Bold)
                        for (i in periods.indices) T(t.lines.getOrElse(i) { "–" }, Modifier.width(colW), size = 10.sp, align = TextAlign.Center)
                        T(t.score ?: "–", Modifier.width(24.dp), size = 10.sp, weight = FontWeight.ExtraBold, align = TextAlign.Center)
                        if (ks != null) T(v.orEmpty(), Modifier.width(32.dp), size = 10.sp, align = TextAlign.Center)
                    }
                }
            }
        }
        if (ks != null) { SpacerH(8.dp); BugBar(ks[2], ks[1], ks[3], statNumber(ks[2]), statNumber(ks[3]), ac, hc) }
        val w = box?.homeWin
        if (w != null && g.state != GameState.Final) {
            SpacerH(7.dp)
            BugBar("${((1 - w) * 100).roundToInt()}%", if (g.state == GameState.Pre) "Projected win chance" else "Win probability",
                "${(w * 100).roundToInt()}%", 1 - w, w, ac, hc)
        }
        if (g.state == GameState.Live) box?.plays?.lastOrNull()?.let { p ->
            SpacerH(8.dp)
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(C.text.copy(alpha = 0.07f)).padding(horizontal = 8.dp, vertical = 5.dp)) {
                T("LAST", size = 8.5.sp, weight = FontWeight.ExtraBold, color = StatsGold); SpacerW(6.dp)
                T(p, size = 9.5.sp, maxLines = 2)
            }
        }
        SpacerH(10.dp)
        if (g.state != GameState.Final) {
            BugButton(if (finding) "Finding the channel…" else "Watch" + (g.networks.firstOrNull()?.let { " · $it" } ?: ""),
                Icons.Filled.PlayArrow, primary = true, onLongClick = onChoose, onClick = onWatch)
            SpacerH(3.dp)
            T("Hold OK to choose a channel", Modifier.fillMaxWidth(), size = 8.5.sp, color = C.dim, align = TextAlign.Center)
            SpacerH(6.dp)
        }
        Row {
            if (g.state == GameState.Pre) {
                val on = Sports.hasReminder(g)
                BugButton(if (on) "Reminder on" else "Remind me", if (on) Icons.Filled.NotificationsActive else Icons.Filled.Notifications,
                    Modifier.weight(1f), onClick = onRemind)
                SpacerW(6.dp)
            } else if (g.state == GameState.Live) {
                val on = Sports.multi.any { it.id == g.id }
                BugButton(if (on) "In Multiview" else "Multiview", Icons.Filled.GridView, Modifier.weight(1f), onClick = onMulti)
                SpacerW(6.dp)
            }
            BugButton("Stats", Icons.Filled.ViewList, Modifier.weight(1f), stats = true, onClick = onStats)
        }
    }
}

@Composable
private fun BugTeam(t: SportsTeam, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        TeamDot(t, 38.dp)
        SpacerH(3.dp)
        T(t.name, size = 10.5.sp, weight = FontWeight.Bold, align = TextAlign.Center)
        t.record?.let { T(it, size = 8.5.sp, color = C.dim) }
    }
}

@Composable
private fun BugBar(left: String, label: String, right: String, a: Double?, h: Double?, ac: Color, hc: Color) {
    Column {
        Row {
            T(left, size = 9.5.sp, weight = FontWeight.Bold)
            T(label, Modifier.weight(1f), size = 9.sp, color = C.dim, align = TextAlign.Center)
            T(right, size = 9.5.sp, weight = FontWeight.Bold)
        }
        if (a != null && h != null && a + h > 0) {
            SpacerH(3.dp)
            Row(Modifier.fillMaxWidth().height(5.dp)) {
                val share = (a / (a + h)).toFloat().coerceIn(0.02f, 0.98f)
                Box(Modifier.weight(share).fillMaxHeight().clip(RoundedCornerShape(50)).background(ac))
                SpacerW(2.dp)
                Box(Modifier.weight(1f - share).fillMaxHeight().clip(RoundedCornerShape(50)).background(if (ac == hc) hc.copy(alpha = 0.45f) else hc))
            }
        }
    }
}

@Composable
private fun BugButton(
    text: String, icon: ImageVector, modifier: Modifier = Modifier, primary: Boolean = false, stats: Boolean = false,
    onLongClick: (() -> Unit)? = null, onClick: () -> Unit,
) {
    Focusable(onClick, modifier.fillMaxWidth().height(if (primary) 32.dp else 28.dp), onLongClick = onLongClick, radius = 10.dp, focusScale = 1.03f) { f ->
        val bg = when {
            f -> C.text
            primary -> C.text.copy(alpha = 0.9f)
            stats -> StatsGold.copy(alpha = 0.16f)
            else -> C.text.copy(alpha = 0.1f)
        }
        val fg = when {
            f || primary -> C.bg
            stats -> if (C.light) Color(0xFF8C6100) else StatsGold
            else -> C.text
        }
        Row(Modifier.fillMaxSize().background(bg).then(if (stats && !f) Modifier.border(1.dp, StatsGold.copy(alpha = 0.45f), RoundedCornerShape(10.dp)) else Modifier),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, tint = fg, size = 12.dp); SpacerW(5.dp)
            T(text, size = 10.5.sp, weight = FontWeight.Bold, color = fg)
        }
    }
}

internal fun preText(g: SportsGame, h24: Boolean) =
    if (g.detail.contains("postpon", ignoreCase = true)) "Postponed" else Fmt.time(g.start, h24)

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


/**
 * Horse racing: the racing channels in the playlist with what's on now from the guide, and the
 * focused channel's coming races on the right. OK = watch. (No free feed has North American
 * racecards or results, so this is built from the channels.)
 */
@Composable
private fun RacingPane(
    live: app.adamtv.tv.data.LiveStore, panelW: androidx.compose.ui.unit.Dp, firstRow: FocusRequester, modifier: Modifier,
    onPlay: (app.adamtv.tv.data.Channel) -> Unit,
) {
    var list by remember { mutableStateOf<List<app.adamtv.tv.data.Channel>?>(null) }
    var focusId by remember { mutableStateOf<String?>(null) }
    val count = live.channels.value.size
    LaunchedEffect(count) {
        val l = runCatching { live.racingChannels() }.getOrDefault(emptyList())
        list = l
        l.forEach { live.loadEpg(it) }
    }
    val h24 = Fmt.is24()
    val now = System.currentTimeMillis()
    fun onNow(ch: app.adamtv.tv.data.Channel) = live.nowNext[ch.id]?.let { p -> p.firstOrNull { it.start <= now && it.end > now } ?: p.firstOrNull() }
    Row(modifier) {
        val l = list
        Box(Modifier.weight(1f).fillMaxHeight()) {
            when {
                l == null -> Centered("Finding racing channels…")
                l.isEmpty() -> Centered("No horse racing channels found. Looks for TVG, FanDuel TV, Racing TV, Sky Sports Racing and Horse Racing groups.")
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 2.dp, bottom = 16.dp, start = 2.dp, end = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    item(key = "h") { T("HORSE RACING · ${l.size} CHANNELS", Modifier.padding(start = 4.dp, top = 4.dp), size = 9.5.sp, weight = FontWeight.Bold, color = C.dim) }
                    items(l, key = { it.id }) { ch ->
                        val p = onNow(ch)
                        val sel = ch.id == (focusId ?: l.first().id)
                        Focusable({ onPlay(ch) }, Modifier.fillMaxWidth().height(52.dp)
                            .then(if (ch.id == l.first().id) Modifier.focusRequester(firstRow) else Modifier),
                            radius = 14.dp, focusScale = 1.015f, onFocus = { if (it) focusId = ch.id }) { f ->
                            Row(Modifier.fillMaxSize().glass(14.dp, on = sel).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                RemoteImage(ch.logo, Modifier.width(44.dp).height(30.dp), sizePx = 120)
                                SpacerW(10.dp)
                                Column(Modifier.weight(1f)) {
                                    T(ch.name, size = 12.5.sp, weight = FontWeight.Bold)
                                    T(p?.let { it.title + "  ·  " + Fmt.time(it.start, h24) + "–" + Fmt.time(it.end, h24) } ?: "No guide information",
                                        size = 10.sp, color = C.dim)
                                }
                                SpacerW(8.dp)
                                Row(Modifier.width(72.dp).height(26.dp).clip(RoundedCornerShape(9.dp)).background(if (f || sel) C.text else C.text.copy(alpha = 0.1f)),
                                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                                    val fg = if (f || sel) C.bg else C.text
                                    Icon(Icons.Filled.PlayArrow, tint = fg, size = 11.dp); SpacerW(3.dp)
                                    T("Watch", size = 10.sp, weight = FontWeight.Bold, color = fg)
                                }
                            }
                        }
                    }
                }
            }
        }
        val ch = l?.firstOrNull { it.id == focusId } ?: l?.firstOrNull()
        if (ch != null) {
            SpacerW(12.dp)
            Column(Modifier.width(panelW).fillMaxHeight().glass(20.dp).verticalScroll(rememberScrollState()).padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RemoteImage(ch.logo, Modifier.width(54.dp).height(36.dp), sizePx = 160)
                    SpacerW(8.dp)
                    T(ch.name, size = 14.sp, weight = FontWeight.ExtraBold, maxLines = 2)
                }
                SpacerH(10.dp)
                val p = onNow(ch)
                if (p != null) {
                    T("ON NOW", size = 8.5.sp, weight = FontWeight.ExtraBold, color = LiveRed)
                    T(p.title, size = 12.5.sp, weight = FontWeight.Bold, maxLines = 2)
                    T(Fmt.time(p.start, h24) + " – " + Fmt.time(p.end, h24), size = 9.5.sp, color = C.dim)
                    if (p.description.isNotBlank()) { SpacerH(4.dp); T(p.description, size = 9.5.sp, color = C.dim, maxLines = 4) }
                    SpacerH(10.dp)
                }
                val next = live.nowNext[ch.id].orEmpty().filter { it.start > now }
                if (next.isNotEmpty()) {
                    T("COMING UP", size = 8.5.sp, weight = FontWeight.ExtraBold, color = C.dim)
                    SpacerH(4.dp)
                    for (n in next) Row(Modifier.padding(vertical = 2.dp)) {
                        T(Fmt.time(n.start, h24), Modifier.width(52.dp), size = 10.sp, weight = FontWeight.Bold)
                        T(n.title, size = 10.sp, maxLines = 2)
                    }
                    SpacerH(10.dp)
                }
                T("OK on a channel to watch", size = 8.5.sp, color = C.dim)
            }
        }
    }
}
