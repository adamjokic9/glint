package app.adamtv.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Tv
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.adamtv.tv.data.BoxScore
import app.adamtv.tv.data.GameState
import app.adamtv.tv.data.League
import app.adamtv.tv.data.LeagueById
import app.adamtv.tv.data.Sports
import app.adamtv.tv.data.SportsAlert
import app.adamtv.tv.data.SportsGame
import app.adamtv.tv.data.SportsTeam
import app.adamtv.tv.data.StandingsGroup
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * One game: score, star your teams, Watch / Choose channel / Multiview / Remind me, the box
 * score (periods, scoring plays, team stats; refreshed every 30 s while live) and each team's
 * next games with a reminder bell.
 */
@Composable
fun GameDetailDialog(g: SportsGame, onWatch: () -> Unit, onChoose: () -> Unit, onDismiss: () -> Unit) {
    val league = LeagueById[g.league]
    val h24 = Fmt.is24()
    var box by remember(g.id) { mutableStateOf<BoxScore?>(null) }
    var next by remember(g.id) { mutableStateOf<Pair<List<SportsGame>, List<SportsGame>>?>(null) }
    LaunchedEffect(g.id) {
        while (true) {
            Sports.boxScore(g)?.let { box = it }
            if (g.state != GameState.Live) break
            delay(30_000)
        }
    }
    LaunchedEffect(g.id) {
        val l = league ?: return@LaunchedEffect
        val a = if (g.away.id.isNotEmpty()) Sports.schedule(l, g.away.id).orEmpty() else emptyList()
        val h = if (g.home.id.isNotEmpty()) Sports.schedule(l, g.home.id).orEmpty() else emptyList()
        next = a.filter { it.id != g.id }.take(5) to h.filter { it.id != g.id }.take(5)
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val first = remember { FocusRequester() }
        Column(
            Modifier.fillMaxWidth(0.86f).widthIn(max = 820.dp).heightIn(max = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.9f).dp).clip(RoundedCornerShape(20.dp)).background(C.panel)
                .verticalScroll(rememberScrollState()).padding(20.dp),
        ) {
            // Score
            Row(verticalAlignment = Alignment.CenterVertically) {
                T(league?.name.orEmpty(), Modifier.weight(1f), size = 11.sp, weight = FontWeight.Bold, color = C.label)
                val status = when (g.state) {
                    GameState.Pre -> SimpleDateFormat("EEE MMM d", Locale.getDefault()).format(Date(g.start)) + " · " + preText(g, h24)
                    else -> g.detail
                }
                T(status, size = 12.sp, weight = FontWeight.Bold, color = if (g.state == GameState.Live) LiveRed else C.dim)
            }
            SpacerH(8.dp)
            TeamRow(g, g.away, g.home)
            SpacerH(4.dp)
            TeamRow(g, g.home, g.away)
            if (g.networks.isNotEmpty()) {
                SpacerH(6.dp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Tv, tint = C.dim, size = 12.dp); SpacerW(5.dp)
                    T(g.networks.joinToString(", "), size = 11.sp, color = C.dim)
                }
            }
            SpacerH(12.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (g.state != GameState.Final) {
                    Pill("Watch", onWatch, Modifier.focusRequester(first), icon = Icons.Filled.PlayArrow, primary = true)
                    Pill("Choose channel", onChoose, icon = Icons.Filled.Tv)
                }
                if (g.state == GameState.Live || g.state == GameState.Pre) {
                    val inMulti = Sports.multi.any { it.id == g.id }
                    Pill(if (inMulti) "In Multiview" else "Add to Multiview", { Sports.toggleMulti(g) }, icon = Icons.Filled.GridView)
                }
                if (g.state == GameState.Pre) {
                    val on = Sports.hasReminder(g)
                    Pill(if (on) "Reminder on" else "Remind me", { Sports.toggleReminder(g) },
                        icon = if (on) Icons.Filled.NotificationsActive else Icons.Filled.Notifications)
                }
            }

            // Stats: a row of tabs (box score, team stats, leaders, each team's players, game info).
            val b = box
            SpacerH(16.dp)
            when {
                league?.tsdb?.isNotEmpty() == true -> {
                    if (g.state != GameState.Pre) T("Box scores aren't available for ${league.name}.", size = 12.sp, color = C.dim)
                }
                b == null -> if (g.state != GameState.Pre) T("Loading…", size = 12.sp, color = C.dim)
                // A finished game has no Watch button, so the focus starts on the stats tabs.
                else -> StatsTabs(g, b, if (g.state == GameState.Final) first else null)
            }

            // Next games
            val n = next
            if (n != null && (n.first.isNotEmpty() || n.second.isNotEmpty())) {
                SpacerH(16.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    for ((team, list) in listOf(g.away to n.first, g.home to n.second)) {
                        Column(Modifier.weight(1f)) {
                            Caption("${team.name}: next games")
                            SpacerH(6.dp)
                            if (list.isEmpty()) T("None listed", size = 12.sp, color = C.dim)
                            for (x in list) NextGameRow(x, team, h24)
                        }
                    }
                }
            }
        }
        LaunchedEffect(g.state == GameState.Final && box == null) { delay(100); runCatching { first.requestFocus() } }
    }
}

/**
 * A team with its score, and a star if it's one of your teams. Not pressable: holding OK to open
 * a game used to star the first team by accident, so My teams are picked in Settings > Sports.
 */
@Composable
private fun TeamRow(g: SportsGame, team: SportsTeam, other: SportsTeam) {
    val fav = Sports.isFavorite(team, g.league)
    Row(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { TeamLine(team, other, g) }
        if (fav) { SpacerW(12.dp); Icon(Icons.Filled.Star, tint = Gold, size = 18.dp) }
    }
}

private enum class StatTab { Box, Team, Leaders, Away, Home, Info }

@Composable
private fun StatsTabs(g: SportsGame, b: BoxScore, focus: FocusRequester? = null) {
    val tabs = buildList {
        if (g.state != GameState.Pre) add(StatTab.Box)
        if (b.stats.isNotEmpty() || b.homeWin != null) add(StatTab.Team)
        if (b.leaders.isNotEmpty()) add(StatTab.Leaders)
        if (b.players.any { it.team == g.away.abbr }) add(StatTab.Away)
        if (b.players.any { it.team == g.home.abbr }) add(StatTab.Home)
        if (b.info.isNotEmpty()) add(StatTab.Info)
    }
    if (tabs.isEmpty()) return
    var tab by remember(g.id) { mutableStateOf(tabs.first()) }
    if (tab !in tabs) tab = tabs.first()
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((i, t) in tabs.withIndex()) {
            val label = when (t) {
                StatTab.Box -> "Box score"
                StatTab.Team -> "Team stats"
                StatTab.Leaders -> if (g.state == GameState.Pre) "Season leaders" else "Leaders"
                StatTab.Away -> "${g.away.abbr} players"
                StatTab.Home -> "${g.home.abbr} players"
                StatTab.Info -> "Game info"
            }
            Pill(label, { tab = t }, if (i == 0 && focus != null) Modifier.focusRequester(focus) else Modifier, primary = t == tab)
        }
    }
    SpacerH(10.dp)
    when (tab) {
        StatTab.Box -> BoxScoreView(g, b)
        StatTab.Team -> TeamStatsView(g, b)
        StatTab.Leaders -> {
            StatHeader("", g.away.abbr, g.home.abbr)
            for ((label, a, h) in b.leaders) StatLine {
                T(label, Modifier.width(150.dp), size = 11.5.sp, color = C.dim)
                T(a, Modifier.weight(1f), size = 11.5.sp)
                T(h, Modifier.weight(1f), size = 11.5.sp)
            }
        }
        StatTab.Away -> for (t in b.players.filter { it.team == g.away.abbr }) PlayerTableView(t)
        StatTab.Home -> for (t in b.players.filter { it.team == g.home.abbr }) PlayerTableView(t)
        StatTab.Info -> for ((k, v) in b.info) StatLine {
            T(k, Modifier.width(150.dp), size = 11.5.sp, color = C.dim)
            T(v, Modifier.weight(1f), size = 11.5.sp)
        }
    }
}

/** A row you can move onto with the remote, so long tables scroll a line at a time. */
@Composable
private fun StatLine(height: androidx.compose.ui.unit.Dp = 26.dp, content: @Composable RowScope.() -> Unit) {
    Focusable({}, Modifier.fillMaxWidth().height(height), radius = 6.dp) {
        Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) { content() }
    }
}

@Composable
private fun StatHeader(first: String, away: String, home: String) {
    Row(Modifier.padding(horizontal = 8.dp)) {
        T(first, Modifier.width(150.dp), size = 11.sp, weight = FontWeight.Bold, color = C.label)
        T(away, Modifier.weight(1f), size = 11.sp, weight = FontWeight.Bold, color = C.label)
        T(home, Modifier.weight(1f), size = 11.sp, weight = FontWeight.Bold, color = C.label)
    }
}

/** Every team stat, side by side, with a bar showing who's ahead. */
@Composable
private fun TeamStatsView(g: SportsGame, b: BoxScore) {
    val ac = g.away.color?.let { parseHex(it) } ?: C.violet
    val hc = g.home.color?.let { parseHex(it) } ?: C.text.copy(alpha = 0.5f)
    b.homeWin?.let { w ->
        if (g.state != GameState.Final) {
            T(if (g.state == GameState.Pre) "Projected win chance" else "Win probability", size = 11.sp, weight = FontWeight.Bold, color = C.label)
            SpacerH(4.dp)
            Row {
                T("${g.away.abbr} ${((1 - w) * 100).roundToInt()}%", Modifier.weight(1f), size = 12.sp, weight = FontWeight.Bold)
                T("${(w * 100).roundToInt()}% ${g.home.abbr}", size = 12.sp, weight = FontWeight.Bold)
            }
            SpacerH(4.dp)
            CompareBar((1 - w).toFloat(), ac, hc, 8.dp)
            SpacerH(10.dp)
        }
    }
    if (b.stats.isEmpty()) return
    Row(Modifier.padding(horizontal = 8.dp)) {
        T(g.away.abbr, Modifier.width(110.dp), size = 11.sp, weight = FontWeight.Bold, color = C.label)
        Box(Modifier.weight(1f))
        T(g.home.abbr, Modifier.width(110.dp), size = 11.sp, weight = FontWeight.Bold, color = C.label, align = TextAlign.End)
    }
    for ((label, a, h) in b.stats) {
        Focusable({}, Modifier.fillMaxWidth().height(34.dp), radius = 6.dp) {
            Column(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalArrangement = Arrangement.Center) {
                Row {
                    T(a, Modifier.width(110.dp), size = 11.5.sp)
                    T(label, Modifier.weight(1f), size = 11.5.sp, color = C.dim, align = TextAlign.Center)
                    T(h, Modifier.width(110.dp), size = 11.5.sp, align = TextAlign.End)
                }
                val x = statNumber(a); val y = statNumber(h)
                if (x != null && y != null && x + y > 0) { SpacerH(3.dp); CompareBar((x / (x + y)).toFloat(), ac, hc, 3.dp) }
            }
        }
    }
}

/** Two-colour bar: the away share from the left, the rest is home. */
@Composable
private fun CompareBar(away: Float, ac: Color, hc: Color, height: androidx.compose.ui.unit.Dp) {
    Row(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(50)).background(hc)) {
        if (away > 0f) Box(Modifier.fillMaxWidth(away.coerceIn(0f, 1f)).fillMaxHeight().background(ac))
    }
}

/** "34", "52.3%", "32:10" as a number; values like "3-10" aren't compared. */
internal fun statNumber(s: String): Double? {
    val v = s.trim().removeSuffix("%")
    if (':' in v) {
        val p = v.split(':').mapNotNull { it.toDoubleOrNull() }
        return if (p.size == 2) p[0] * 60 + p[1] else null
    }
    return v.toDoubleOrNull()?.takeIf { it >= 0 }
}

/** One player table (skaters, goalies, passing …): up to 14 columns to fit the TV screen. */
@Composable
private fun PlayerTableView(t: app.adamtv.tv.data.PlayerTable) {
    val n = minOf(t.labels.size, 14)
    SpacerH(6.dp)
    Row(Modifier.padding(horizontal = 8.dp)) {
        T(t.title.uppercase(), Modifier.width(160.dp), size = 11.sp, weight = FontWeight.Bold, color = C.label)
        for (i in 0 until n) T(t.labels[i], Modifier.width(40.dp), size = 10.5.sp, weight = FontWeight.Bold, color = C.label, align = TextAlign.End)
    }
    for (r in t.rows) StatLine {
        Row(Modifier.width(160.dp), verticalAlignment = Alignment.CenterVertically) {
            T(r.name, Modifier.weight(1f, fill = false), size = 11.5.sp, weight = FontWeight.SemiBold)
            if (r.pos.isNotEmpty()) { SpacerW(4.dp); T(r.pos, size = 9.5.sp, color = C.dim) }
        }
        for (i in 0 until n) T(r.values.getOrElse(i) { "" }, Modifier.width(40.dp), size = 11.sp, align = TextAlign.End)
    }
    if (t.totals.any { it.isNotBlank() }) StatLine {
        T("Team", Modifier.width(160.dp), size = 11.5.sp, weight = FontWeight.Bold)
        for (i in 0 until n) T(t.totals.getOrElse(i) { "" }, Modifier.width(40.dp), size = 11.sp, weight = FontWeight.Bold, align = TextAlign.End)
    }
}

@Composable
private fun BoxScoreView(g: SportsGame, b: BoxScore) {
    if (b.periods.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().card(radius = 10.dp).padding(10.dp)) {
            @Composable
            fun line(label: String, cells: List<String>, total: String, bold: Boolean) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T(label, Modifier.width(70.dp), size = 12.sp, weight = FontWeight.Bold, color = if (bold) C.text else C.dim)
                    for (c in cells) T(c, Modifier.width(34.dp), size = 12.sp, color = if (bold) C.text else C.dim, align = TextAlign.Center)
                    T(total, Modifier.width(40.dp), size = 12.sp, weight = FontWeight.Bold, color = if (bold) C.text else C.dim, align = TextAlign.Center)
                }
            }
            line("", b.periods, "T", false)
            line(g.away.abbr, b.periods.indices.map { g.away.lines.getOrElse(it) { "-" } }, g.away.score.orEmpty(), true)
            line(g.home.abbr, b.periods.indices.map { g.home.lines.getOrElse(it) { "-" } }, g.home.score.orEmpty(), true)
        }
    }
    if (b.plays.isNotEmpty()) {
        SpacerH(10.dp)
        Caption("Scoring")
        SpacerH(4.dp)
        for (p in b.plays) StatLine(40.dp) { T(p, size = 11.5.sp, maxLines = 2) }
    }
    if (b.periods.isEmpty() && b.plays.isEmpty()) T("No details yet.", size = 12.sp, color = C.dim)
}

@Composable
private fun NextGameRow(x: SportsGame, team: SportsTeam, h24: Boolean) {
    val opp = if (x.home.id == team.id) "vs ${x.away.name}" else "at ${x.home.name}"
    val on = Sports.hasReminder(x)
    Focusable({ Sports.toggleReminder(x) }, Modifier.fillMaxWidth().height(36.dp), radius = 8.dp) { f ->
        Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                T(opp, size = 12.sp, weight = FontWeight.SemiBold)
                T(SimpleDateFormat("EEE MMM d", Locale.getDefault()).format(Date(x.start)) + " · " + Fmt.time(x.start, h24), size = 10.sp, color = C.dim)
            }
            Icon(if (on) Icons.Filled.NotificationsActive else Icons.Filled.Notifications,
                tint = if (on) Gold else if (f) C.text else C.dim, size = 16.dp)
        }
    }
}

/** League table by conference / division (stars show My teams, set in Settings > Sports). */
@Composable
fun StandingsDialog(league: League, onDismiss: () -> Unit) {
    var groups by remember(league.id) { mutableStateOf<List<StandingsGroup>?>(null) }
    var failed by remember(league.id) { mutableStateOf(false) }
    LaunchedEffect(league.id) { val r = Sports.standings(league); if (r == null) failed = true else groups = r }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val first = remember { FocusRequester() }
        Column(Modifier.width(720.dp).heightIn(max = 500.dp).clip(RoundedCornerShape(20.dp)).background(C.panel).padding(20.dp)) {
            T("${league.name} standings", size = 19.sp, weight = FontWeight.Bold)
            T("OK on a team adds it to My teams.", size = 11.sp, color = C.dim)
            SpacerH(10.dp)
            val gs = groups
            when {
                failed -> T("Couldn't load standings.", size = 13.sp, color = C.dim)
                gs == null -> T("Loading…", size = 13.sp, color = C.dim)
                gs.isEmpty() -> T("No standings for ${league.name}.", size = 13.sp, color = C.dim)
                else -> Column(Modifier.verticalScroll(rememberScrollState())) {
                    var firstSet = false
                    for (grp in gs) {
                        Row(Modifier.padding(top = 8.dp, bottom = 4.dp)) {
                            T(grp.name, Modifier.weight(1f), size = 11.sp, weight = FontWeight.Bold, color = C.label)
                            for (c in grp.columns) T(c, Modifier.width(52.dp), size = 11.sp, weight = FontWeight.Bold, color = C.label, align = TextAlign.End)
                        }
                        grp.rows.forEachIndexed { i, r ->
                            val fav = "${league.id}:${r.id}" in app.adamtv.tv.data.Prefs.sportsFavorites
                            val mod = if (!firstSet) { firstSet = true; Modifier.focusRequester(first) } else Modifier
                            // Rows can take focus so the remote scrolls the table; stars are set in Settings > Sports.
                            Focusable({}, mod.fillMaxWidth().height(30.dp), radius = 8.dp) {
                                Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    T("${i + 1}", Modifier.width(22.dp), size = 11.sp, color = C.dim)
                                    Box(Modifier.size(18.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.92f))) {
                                        r.logo?.let { RemoteImage(it, Modifier.fillMaxSize().padding(2.dp), sizePx = 48) }
                                    }
                                    SpacerW(8.dp)
                                    T(r.name, Modifier.weight(1f), size = 12.5.sp, weight = FontWeight.SemiBold)
                                    if (fav) { Icon(Icons.Filled.Star, tint = Gold, size = 13.dp); SpacerW(6.dp) }
                                    for (v in r.values) T(v, Modifier.width(52.dp), size = 12.sp, align = TextAlign.End)
                                }
                            }
                        }
                    }
                }
            }
        }
        LaunchedEffect(groups) { if (groups?.isNotEmpty() == true) { delay(100); runCatching { first.requestFocus() } } }
    }
}

/** Heads-up in any tab: a favourite's game starting, a close game, a reminder. Hides after 25 s. */
@Composable
fun SportsAlertBanner(a: SportsAlert, watchModifier: Modifier, onWatch: () -> Unit, onDismiss: () -> Unit) {
    LaunchedEffect(a.at) { delay(25_000); onDismiss() }
    Row(
        Modifier.width(520.dp).card(radius = 16.dp, highlighted = true).background(C.panel.copy(alpha = 0.6f)).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(LiveRed))
        SpacerW(10.dp)
        Column(Modifier.weight(1f)) {
            T(a.title, size = 14.sp, weight = FontWeight.Bold)
            T(a.message, size = 11.5.sp, color = C.dim)
        }
        SpacerW(8.dp)
        Pill("Watch", onWatch, watchModifier, icon = Icons.Filled.PlayArrow, primary = true)
        SpacerW(6.dp)
        Pill("Dismiss", onDismiss)
    }
}
