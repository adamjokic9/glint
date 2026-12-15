package app.adamtv.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
            if (g.state != GameState.Pre) Sports.boxScore(g)?.let { box = it }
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
            Modifier.width(760.dp).heightIn(max = 500.dp).clip(RoundedCornerShape(20.dp)).background(C.panel)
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
            TeamRow(g, g.away, g.home, Modifier.focusRequester(first))
            SpacerH(4.dp)
            TeamRow(g, g.home, g.away, Modifier)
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
                    Pill("Watch", onWatch, icon = Icons.Filled.PlayArrow, primary = true)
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

            // Box score
            val b = box
            if (g.state != GameState.Pre) {
                SpacerH(16.dp)
                Caption("Box score")
                SpacerH(6.dp)
                when {
                    league?.tsdb?.isNotEmpty() == true -> T("Box scores aren't available for ${league.name}.", size = 12.sp, color = C.dim)
                    b == null -> T("Loading…", size = 12.sp, color = C.dim)
                    else -> BoxScoreView(g, b)
                }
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
        LaunchedEffect(Unit) { delay(100); runCatching { first.requestFocus() } }
    }
}

/** A team with its score; OK stars it (your teams are pinned first and get alerts). */
@Composable
private fun TeamRow(g: SportsGame, team: SportsTeam, other: SportsTeam, modifier: Modifier) {
    val fav = Sports.isFavorite(team, g.league)
    Focusable({ Sports.toggleFavorite(team, g.league) }, modifier.fillMaxWidth().height(44.dp), radius = 10.dp) { f ->
        Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { TeamLine(team, other, g) }
            SpacerW(12.dp)
            Icon(if (fav) Icons.Filled.Star else Icons.Filled.StarBorder, tint = if (fav) Gold else if (f) C.text else C.dim, size = 18.dp)
            if (f) { SpacerW(4.dp); T(if (fav) "Unstar" else "Star", size = 10.sp, color = C.dim) }
        }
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
        for (p in b.plays.takeLast(12)) T(p, size = 11.5.sp, maxLines = 2)
    }
    if (b.stats.isNotEmpty()) {
        SpacerH(10.dp)
        Row { T("Team stats", Modifier.weight(1f), size = 11.sp, weight = FontWeight.Bold, color = C.label)
            T(g.away.abbr, Modifier.width(80.dp), size = 11.sp, weight = FontWeight.Bold, color = C.label, align = TextAlign.End)
            T(g.home.abbr, Modifier.width(80.dp), size = 11.sp, weight = FontWeight.Bold, color = C.label, align = TextAlign.End) }
        for ((label, a, h) in b.stats) Row {
            T(label, Modifier.weight(1f), size = 11.5.sp, color = C.dim)
            T(a, Modifier.width(80.dp), size = 11.5.sp, align = TextAlign.End)
            T(h, Modifier.width(80.dp), size = 11.5.sp, align = TextAlign.End)
        }
    }
    if (b.periods.isEmpty() && b.plays.isEmpty() && b.stats.isEmpty()) T("No details yet.", size = 12.sp, color = C.dim)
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

/** League table by conference / division. OK on a team stars it. */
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
                            Focusable({
                                Sports.toggleFavorite(SportsTeam(r.abbr, r.name, null, null, r.logo, null, id = r.id), league.id)
                            }, mod.fillMaxWidth().height(30.dp), radius = 8.dp) {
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
