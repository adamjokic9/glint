package app.adamtv.tv.data

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * A league in Sports. Scores come from ESPN's free public scoreboard feed (no key); OHL and
 * QMJHL, which ESPN doesn't cover, come from TheSportsDB ([tsdb] = its league id). Same list as the Mac app.
 */
data class League(val id: String, val name: String, val short: String, val sport: String, val path: String, val tsdb: String = "") {
    /** Words that identify this league's package groups in a playlist ("NHL Center Ice", "NBA League Pass"). */
    val packageKeys: List<String> get() = when (id) {
        "ncaab", "ncaaf", "ncaah" -> listOf("ncaa", "college")
        "epl" -> listOf("premierleague", "epl")
        "ucl" -> listOf("championsleague", "ucl")
        "uel" -> listOf("europaleague", "uel")
        "qmjhl" -> listOf("qmjhl", "lhjmq")
        else -> listOf(id)
    }

    /** Standings columns to show (ESPN stat names), per sport. */
    val standingsStats: List<String> get() = when (sport) {
        "Hockey" -> listOf("gamesPlayed", "wins", "losses", "otLosses", "points")
        "Basketball", "Baseball" -> listOf("wins", "losses", "winPercent", "gamesBehind")
        "Football" -> listOf("wins", "losses", "ties", "winPercent")
        else -> listOf("gamesPlayed", "wins", "ties", "losses", "points")
    }
}

val Leagues = listOf(
    League("nba", "NBA", "NBA", "Basketball", "basketball/nba"),
    League("nhl", "NHL", "NHL", "Hockey", "hockey/nhl"),
    League("nfl", "NFL", "NFL", "Football", "football/nfl"),
    League("mlb", "MLB", "MLB", "Baseball", "baseball/mlb"),
    League("ohl", "OHL", "OHL", "Hockey", "", tsdb = "5159"),
    League("qmjhl", "QMJHL", "QMJHL", "Hockey", "", tsdb = "5161"),
    League("ncaab", "College Basketball", "NCAAB", "Basketball", "basketball/mens-college-basketball"),
    League("ncaaf", "College Football", "NCAAF", "Football", "football/college-football"),
    League("ncaah", "College Hockey", "NCAAH", "Hockey", "hockey/mens-college-hockey"),
    League("wnba", "WNBA", "WNBA", "Basketball", "basketball/wnba"),
    League("mls", "MLS", "MLS", "Soccer", "soccer/usa.1"),
    League("epl", "Premier League", "EPL", "Soccer", "soccer/eng.1"),
    League("ucl", "Champions League", "UCL", "Soccer", "soccer/uefa.champions"),
    League("uel", "Europa League", "UEL", "Soccer", "soccer/uefa.europa"),
    League("laliga", "La Liga", "LIGA", "Soccer", "soccer/esp.1"),
    League("seriea", "Serie A", "SERIE A", "Soccer", "soccer/ita.1"),
    League("bundesliga", "Bundesliga", "BUND", "Soccer", "soccer/ger.1"),
    League("ligue1", "Ligue 1", "L1", "Soccer", "soccer/fra.1"),
)
val LeagueById = Leagues.associateBy { it.id }

@Serializable
data class SportsTeam(
    val abbr: String, val name: String, val record: String?, val score: String?, val logo: String?, val color: String?,
    /** Names to look for in channel names and guide titles ("Celtics", "Boston Celtics", "Blue Devils"). */
    val keywords: List<String> = emptyList(),
    val id: String = "",
    /** Score per period / quarter / half / inning. */
    val lines: List<String> = emptyList(),
)

/** Declared in display order: live, upcoming, finished. */
enum class GameState { Live, Pre, Final }

@Serializable
data class SportsGame(
    val id: String, val league: String, val start: Long, val state: GameState,
    /** ESPN's short status, e.g. "4:12 - 3rd", "Halftime", "Final/OT". */
    val detail: String,
    val away: SportsTeam, val home: SportsTeam, val networks: List<String>,
    val period: Int = 0,
    /** Seconds left in the period (elapsed seconds for soccer). */
    val clock: Double = 0.0,
) {
    val title get() = "${away.name} at ${home.name}"

    /**
     * A tight finish worth an alert: one goal late in hockey or soccer, a few points late in
     * basketball or football, one run from the 8th inning in baseball.
     */
    val isClose: Boolean get() {
        if (state != GameState.Live) return false
        val a = away.score?.toDoubleOrNull() ?: return false
        val h = home.score?.toDoubleOrNull() ?: return false
        val diff = kotlin.math.abs(a - h)
        return when (LeagueById[league]?.sport) {
            "Hockey" -> diff <= 1 && (period > 3 || (period == 3 && clock <= 300))
            "Basketball" -> { val last = if (league == "ncaab") 2 else 4; diff <= 5 && (period > last || (period == last && clock <= 300)) }
            "Football" -> diff <= 8 && (period > 4 || (period == 4 && clock <= 300))
            "Baseball" -> diff <= 1 && period >= 8
            "Soccer" -> diff <= 1 && period >= 2 && clock >= 75 * 60
            else -> false
        }
    }

    companion object {
        /** Live first, then upcoming by start time, then finished. */
        val order: Comparator<SportsGame> = compareBy({ it.state.ordinal }, { it.start })
    }
}

data class BoxScore(
    /** Period labels ("1", "2", "3", "OT"). */
    val periods: List<String> = emptyList(),
    /** Team stat rows: label, away, home. */
    val stats: List<Triple<String, String, String>> = emptyList(),
    /** Goals, touchdowns, runs: "P2 · 11:03 · TOR · Matthews (12) …". */
    val plays: List<String> = emptyList(),
    /** Game (or season, before kick-off) leaders: category, away, home ("A. Matthews · 2 G"). */
    val leaders: List<Triple<String, String, String>> = emptyList(),
    /** Player stat tables, away team's first. */
    val players: List<PlayerTable> = emptyList(),
    /** Venue, attendance, officials, season series. */
    val info: List<Pair<String, String>> = emptyList(),
    /** Home team's win chance, 0..1, when the feed has one. */
    val homeWin: Double? = null,
) {
    val isEmpty get() = stats.isEmpty() && plays.isEmpty() && leaders.isEmpty() && players.isEmpty() && info.isEmpty()
}

/** One player stat table ("Skaters", "Goalies", "Passing" …) for one team. */
data class PlayerTable(val team: String, val title: String, val labels: List<String>, val rows: List<PlayerRow>, val totals: List<String>)
data class PlayerRow(val name: String, val pos: String, val values: List<String>)

data class StandingsRow(val id: String, val abbr: String, val name: String, val logo: String?, val values: List<String>)
data class StandingsGroup(val name: String, val columns: List<String>, val rows: List<StandingsRow>)

private fun getJson(url: String): JSONObject =
    XtreamApi.http.newCall(Request.Builder().url(url).build()).execute().use { r ->
        if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
        JSONObject(r.body?.string().orEmpty())
    }

private fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

private fun str(v: Any?): String? = when (v) {
    null, JSONObject.NULL -> null
    is String -> v
    is Number -> v.toString().removeSuffix(".0")
    is JSONObject -> str(if (v.has("displayValue")) v.opt("displayValue") else v.opt("value"))
    else -> v.toString()
}

object Espn {
    /** ESPN serves the same feed from two addresses, and sometimes blocks a connection on only one of them. */
    internal var hosts = listOf("https://site.api.espn.com", "https://site.web.api.espn.com")
    /** The address that answered last; it is asked first. */
    @Volatile internal var host = 0

    /** Reads [path] from the address that last worked, or from the other one if that fails. */
    private fun get(path: String): JSONObject {
        val first = host
        return try { getJson(hosts[first] + path) } catch (e: Exception) {
            val other = (first + 1) % hosts.size
            getJson(hosts[other] + path).also { host = other }
        }
    }

    private fun base(l: League) = "/apis/site/v2/sports/${l.path}"

    /** Every team in a league, for picking My teams in Settings (ids match the score feed). */
    fun teams(league: League): List<SportsTeam> {
        if (league.tsdb.isNotEmpty()) return SportsDb.teams(league)
        val root = get(base(league) + "/teams?limit=1000")
        val lg = root.optJSONArray("sports")?.optJSONObject(0)?.optJSONArray("leagues")?.optJSONObject(0)
        return lg?.optJSONArray("teams").objects().mapNotNull { it.optJSONObject("team") }.mapNotNull { t ->
            val id = str(t.opt("id")) ?: return@mapNotNull null
            val abbr = t.optString("abbreviation")
            SportsTeam(abbr, t.optString("displayName").ifBlank { t.optString("shortDisplayName").ifBlank { abbr } }, null, null,
                t.optJSONArray("logos")?.optJSONObject(0)?.optString("href")?.ifBlank { null }, t.optString("color").ifBlank { null }, id = id)
        }.sortedBy { it.name.lowercase() }
    }

    /** League logos seen in the feeds (league id -> image URL). */
    val logos = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun scoreboard(league: League, day: String): List<SportsGame> {
        if (league.tsdb.isNotEmpty()) return SportsDb.day(league, day)
        val root = get(base(league) + "/scoreboard?dates=$day&limit=200")
        // The league's logo, the version made for dark backgrounds when there is one.
        root.optJSONArray("leagues")?.optJSONObject(0)?.optJSONArray("logos").objects().let { ls ->
            val dark = ls.firstOrNull { l -> l.optJSONArray("rel")?.let { r -> (0 until r.length()).any { r.optString(it) == "dark" } } == true }
            (dark ?: ls.firstOrNull())?.optString("href")?.takeIf { it.startsWith("http") }?.let { logos[league.id] = it }
        }
        return parse(root, league.id)
    }

    /** A team's coming games (next five). */
    fun teamSchedule(league: League, team: String): List<SportsGame> {
        if (league.tsdb.isNotEmpty()) return SportsDb.next(league, team)
        val after = System.currentTimeMillis() - 3 * 3_600_000L
        return parse(get(base(league) + "/teams/$team/schedule"), league.id)
            .filter { it.start > after && it.state != GameState.Final }.sortedBy { it.start }.take(5)
    }

    /** Period scores, team stats and scoring plays for one game. */
    fun summary(g: SportsGame): BoxScore {
        val league = LeagueById[g.league] ?: return BoxScore()
        if (league.tsdb.isNotEmpty()) return BoxScore()
        val root = get(base(league) + "/summary?event=${g.id}")
        val n = maxOf(g.away.lines.size, g.home.lines.size)
        val reg = when {
            league.sport == "Hockey" -> 3
            league.sport == "Soccer" || league.id == "ncaab" -> 2
            league.sport == "Baseball" -> 9
            else -> 4
        }
        val periods = (0 until n).map { i ->
            when { i < reg || league.sport == "Baseball" -> "${i + 1}"; i == reg -> "OT"; else -> "OT${i - reg + 1}" }
        }
        val teams = root.optJSONObject("boxscore")?.optJSONArray("teams").objects()
        fun stats(abbr: String): List<Pair<String, String>> {
            val t = teams.firstOrNull { it.optJSONObject("team")?.optString("abbreviation") == abbr } ?: return emptyList()
            return t.optJSONArray("statistics").objects().mapNotNull { s ->
                val label = s.optString("label").ifBlank { s.optString("name") }.ifBlank { return@mapNotNull null }
                val v = str(s.opt("displayValue")) ?: return@mapNotNull null
                label to v
            }
        }
        val h = stats(g.home.abbr).toMap()
        val rows = stats(g.away.abbr).mapNotNull { (label, v) -> h[label]?.let { Triple(label, v, it) } }
        var plays = root.optJSONArray("scoringPlays").objects()
        if (plays.isEmpty()) plays = root.optJSONArray("keyEvents").objects().filter { it.optBoolean("scoringPlay") }
        val lines = plays.map { p ->
            val per = p.optJSONObject("period")?.optInt("number", 0)?.takeIf { it > 0 }?.let { "P$it" }.orEmpty()
            val clock = p.optJSONObject("clock")?.optString("displayValue").orEmpty()
            val team = p.optJSONObject("team")?.optString("abbreviation").orEmpty()
            listOf(per, clock, team, p.optString("text")).filter { it.isNotBlank() }.joinToString(" · ")
        }
        val (info, win) = gameInfo(root)
        return BoxScore(periods, rows, lines, leaders(root, g.away.abbr, g.home.abbr),
            playerTables(root, listOf(g.away.abbr, g.home.abbr), league.sport == "Hockey"), info, win)
    }

    private fun JSONObject.abbr() = optJSONObject("team")?.optString("abbreviation").orEmpty()
    private fun JSONArray?.strings(): List<String> =
        if (this == null) emptyList() else (0 until length()).map { str(opt(it)).orEmpty() }

    /** Top player per category for each team ("Goals", "Passing yards" …). */
    private fun leaders(root: JSONObject, away: String, home: String): List<Triple<String, String, String>> {
        val groups = root.optJSONArray("leaders").objects()
        fun cats(team: String): List<Pair<String, String>> {
            val g = groups.firstOrNull { it.abbr() == team } ?: return emptyList()
            return g.optJSONArray("leaders").objects().mapNotNull { c ->
                val label = c.optString("displayName").ifBlank { c.optString("name") }.ifBlank { return@mapNotNull null }
                val top = c.optJSONArray("leaders")?.optJSONObject(0) ?: return@mapNotNull null
                val a = top.optJSONObject("athlete")
                val who = a?.let { it.optString("shortName").ifBlank { it.optString("displayName") } }.orEmpty()
                val v = str(top.opt("displayValue")).orEmpty()
                if (who.isBlank() && v.isBlank()) null else label to listOf(who, v).filter { it.isNotBlank() }.joinToString(" · ")
            }
        }
        val a = cats(away)
        val h = cats(home)
        val hm = h.toMap()
        val out = a.map { (l, v) -> Triple(l, v, hm[l] ?: "–") }.toMutableList()
        for ((l, v) in h) if (a.none { it.first == l }) out.add(Triple(l, "–", v))
        return out
    }

    /** Per-player box score tables, grouped as the feed groups them (skaters / goalies, passing / rushing …). */
    /** Hockey tables have 20+ columns in an odd order (blocks first, goals tenth): keep the useful ones, most important first. */
    private val skaterCols = listOf("G", "A", "+/-", "S", "TOI", "SHFT", "HT", "BS", "TK", "GV", "FO%", "PIM", "PPTOI", "SHTOI")
    private val goalieCols = listOf("SA", "GA", "SV", "SV%", "TOI", "PIM", "ESSV", "PPSV", "SHSV")
    private val groupNames = mapOf("forwards" to "Forwards", "defenses" to "Defence", "goalies" to "Goalies", "skaters" to "Skaters")

    private fun reorder(t: PlayerTable, cols: List<String>): PlayerTable {
        val idx = cols.map { t.labels.indexOf(it) }.filter { it >= 0 }
        if (idx.isEmpty()) return t
        fun pick(v: List<String>) = idx.map { v.getOrElse(it) { "" } }
        return t.copy(labels = idx.map { t.labels[it] }, rows = t.rows.map { it.copy(values = pick(it.values)) },
            totals = if (t.totals.isEmpty()) emptyList() else pick(t.totals))
    }

    private fun playerTables(root: JSONObject, order: List<String>, hockey: Boolean): List<PlayerTable> {
        val teams = root.optJSONObject("boxscore")?.optJSONArray("players").objects()
        val out = ArrayList<PlayerTable>()
        for (team in order) {
            val t = teams.firstOrNull { it.abbr() == team } ?: continue
            for (s in t.optJSONArray("statistics").objects()) {
                val labels = s.optJSONArray("labels").strings()
                if (labels.isEmpty()) continue
                val rows = s.optJSONArray("athletes").objects().mapNotNull { e ->
                    if (e.optBoolean("didNotPlay")) return@mapNotNull null
                    val vals = e.optJSONArray("stats").strings()
                    if (vals.isEmpty()) return@mapNotNull null
                    val a = e.optJSONObject("athlete") ?: JSONObject()
                    PlayerRow(a.optString("shortName").ifBlank { a.optString("displayName") },
                        a.optJSONObject("position")?.optString("abbreviation").orEmpty(), vals)
                }
                if (rows.isEmpty()) continue
                val raw = s.optString("text").ifBlank { s.optString("name") }.ifBlank { s.optString("type") }
                val title = groupNames[raw] ?: if (raw.isBlank()) "Players" else raw.replaceFirstChar { it.uppercase() }
                val table = PlayerTable(team, title, labels, rows, s.optJSONArray("totals").strings())
                out.add(if (hockey) reorder(table, if (raw == "goalies") goalieCols else skaterCols) else table)
            }
        }
        return out
    }

    /** Venue, attendance, officials, season series and the home team's win chance. */
    private fun gameInfo(root: JSONObject): Pair<List<Pair<String, String>>, Double?> {
        val info = ArrayList<Pair<String, String>>()
        val gi = root.optJSONObject("gameInfo") ?: JSONObject()
        gi.optJSONObject("venue")?.let { v ->
            val name = v.optString("fullName")
            if (name.isNotBlank()) {
                val ad = v.optJSONObject("address")
                val place = listOf(ad?.optString("city").orEmpty(), ad?.let { it.optString("state").ifBlank { it.optString("country") } }.orEmpty())
                    .filter { it.isNotBlank() }.joinToString(", ")
                info.add("Venue" to if (place.isEmpty()) name else "$name, $place")
            }
        }
        gi.optInt("attendance", 0).takeIf { it > 0 }?.let { info.add("Attendance" to String.format(Locale.getDefault(), "%,d", it)) }
        val refs = gi.optJSONArray("officials").objects().mapNotNull { o -> o.optString("displayName").ifBlank { o.optString("fullName") }.ifBlank { null } }
        if (refs.isNotEmpty()) info.add("Officials" to refs.take(4).joinToString(", "))
        root.optJSONArray("seasonseries")?.optJSONObject(0)?.optString("summary")?.takeIf { it.isNotBlank() }?.let { info.add("Season series" to it) }
        // Live win probability (NFL, NBA, college) or the pre-game projection.
        var win: Double? = root.optJSONArray("winprobability")?.let { it.optJSONObject(it.length() - 1) }
            ?.optDouble("homeWinPercentage")?.takeIf { !it.isNaN() }
        if (win == null) win = root.optJSONObject("predictor")?.optJSONObject("homeTeam")?.let { str(it.opt("gameProjection")) }
            ?.toDoubleOrNull()?.div(100)
        return info to win?.takeIf { it in 0.0..1.0 }
    }

    /** League table, by conference / division / group. */
    fun standings(league: League): List<StandingsGroup> {
        if (league.tsdb.isNotEmpty()) return emptyList()
        val root = get("/apis/v2/sports/${league.path}/standings")
        val out = ArrayList<StandingsGroup>()
        fun walk(node: JSONObject) {
            val entries = node.optJSONObject("standings")?.optJSONArray("entries").objects()
            if (entries.isNotEmpty()) {
                val columns = ArrayList<String>()
                val rows = entries.map { e ->
                    val t = e.optJSONObject("team") ?: JSONObject()
                    val stats = e.optJSONArray("stats").objects()
                    val vals = ArrayList<String>()
                    for (name in league.standingsStats) {
                        val s = stats.firstOrNull { it.optString("name") == name } ?: continue
                        val col = s.optString("abbreviation").ifBlank { name }
                        if (col !in columns) columns.add(col)
                        vals.add(s.optString("displayValue"))
                    }
                    StandingsRow(t.optString("id"), t.optString("abbreviation"),
                        t.optString("shortDisplayName").ifBlank { t.optString("displayName") },
                        t.optJSONArray("logos")?.optJSONObject(0)?.optString("href")?.ifBlank { null }, vals)
                }
                out.add(StandingsGroup(node.optString("name").ifBlank { league.name }, columns, rows))
            }
            node.optJSONArray("children").objects().forEach { walk(it) }
        }
        walk(root)
        return out
    }

    private fun parseDate(s: String): Long {
        for (f in listOf("yyyy-MM-dd'T'HH:mm'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")) {
            val fmt = SimpleDateFormat(f, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            runCatching { return fmt.parse(s)!!.time }
        }
        return System.currentTimeMillis()
    }

    fun parse(root: JSONObject, league: String): List<SportsGame> {
        val out = ArrayList<SportsGame>()
        for (ev in root.optJSONArray("events").objects()) {
            val comp = ev.optJSONArray("competitions")?.optJSONObject(0) ?: continue
            val cs = comp.optJSONArray("competitors").objects()
            if (cs.size < 2) continue
            val h = cs.firstOrNull { it.optString("homeAway") == "home" } ?: cs[0]
            val a = cs.firstOrNull { it.optString("homeAway") == "away" } ?: cs[1]
            // The scoreboard has the status on the event, team schedules on the competition.
            val status = ev.optJSONObject("status") ?: comp.optJSONObject("status") ?: JSONObject()
            val type = status.optJSONObject("type")
            val state = when (type?.optString("state")) { "in" -> GameState.Live; "post" -> GameState.Final; else -> GameState.Pre }
            val nets = LinkedHashSet<String>()
            for (b in comp.optJSONArray("broadcasts").objects()) {
                b.optJSONArray("names")?.let { n -> for (m in 0 until n.length()) n.optString(m).takeIf { it.isNotBlank() }?.let { nets.add(it) } }
                b.optJSONObject("media")?.optString("shortName")?.takeIf { it.isNotBlank() }?.let { nets.add(it) }
            }
            out.add(SportsGame(ev.optString("id"), league, parseDate(ev.optString("date")), state,
                type?.optString("shortDetail").orEmpty(), team(a), team(h), nets.toList(),
                status.optInt("period", 0), status.optDouble("clock", 0.0).takeIf { !it.isNaN() } ?: 0.0))
        }
        return out.sortedWith(SportsGame.order)
    }

    private fun team(c: JSONObject): SportsTeam {
        val t = c.optJSONObject("team") ?: JSONObject()
        val abbr = t.optString("abbreviation").ifBlank { "?" }
        val record = c.optJSONArray("records")?.optJSONObject(0)?.optString("summary")?.takeIf { it.isNotBlank() }
            ?: c.optJSONArray("record")?.optJSONObject(0)?.optString("displayValue")?.takeIf { it.isNotBlank() }
        val keywords = listOf("shortDisplayName", "displayName", "name").map { t.optString(it) }.filter { it.length >= 4 }.distinct()
        val logo = t.optString("logo").ifBlank { t.optJSONArray("logos")?.optJSONObject(0)?.optString("href").orEmpty() }
        val lines = c.optJSONArray("linescores").objects().mapNotNull { str(if (it.has("displayValue")) it.opt("displayValue") else it.opt("value")) }
        return SportsTeam(
            abbr, t.optString("shortDisplayName").ifBlank { t.optString("displayName").ifBlank { abbr } },
            record, str(c.opt("score")), logo.ifBlank { null }, t.optString("color").ifBlank { null }, keywords,
            str(t.opt("id")).orEmpty(), lines,
        )
    }
}

/**
 * TheSportsDB (thesportsdb.com), for OHL and QMJHL, which ESPN doesn't cover. The free key gives
 * at most a few games per league per day and no box scores or standings; a personal key from
 * Settings > Sports lifts that.
 */
object SportsDb {
    private val key get() = Prefs.sportsDbKey.trim().ifEmpty { "123" }

    /** Every team in an OHL / QMJHL league (ids match the games' idHomeTeam / idAwayTeam). */
    fun teams(league: League): List<SportsTeam> {
        val out = LinkedHashMap<String, SportsTeam>()
        // A personal key lists the whole league. The free key answers this with another league's
        // teams, so those are dropped and the teams come from this season's games instead.
        runCatching {
            getJson("https://www.thesportsdb.com/api/v1/json/$key/lookup_all_teams.php?id=${league.tsdb}").optJSONArray("teams").objects()
                .filter { it.optString("idLeague") == league.tsdb }
                .forEach { t ->
                    val id = t.optString("idTeam"); val name = t.optString("strTeam")
                    if (id.isNotBlank() && name.isNotBlank()) out[id] = SportsTeam(t.optString("strTeamShort").ifBlank { name.take(3).uppercase() },
                        name, null, null, t.optString("strBadge").ifBlank { null }, null, id = id)
                }
        }
        if (out.isEmpty()) {
            val season = runCatching {
                getJson("https://www.thesportsdb.com/api/v1/json/$key/lookupleague.php?id=${league.tsdb}")
                    .optJSONArray("leagues")?.optJSONObject(0)?.optString("strCurrentSeason").orEmpty()
            }.getOrDefault("")
            val paths = listOfNotNull(season.takeIf { it.isNotBlank() }?.let { "eventsseason.php?id=${league.tsdb}&s=$it" },
                "eventspastleague.php?id=${league.tsdb}", "eventsnextleague.php?id=${league.tsdb}")
            for (p in paths) for (e in runCatching { events(p) }.getOrDefault(emptyList())) for (side in listOf("Home", "Away")) {
                val id = e.optString("id${side}Team"); val name = e.optString("str${side}Team")
                if (id.isNotBlank() && name.isNotBlank() && id !in out)
                    out[id] = SportsTeam(name.take(3).uppercase(), name, null, null, e.optString("str${side}TeamBadge").ifBlank { null }, null, id = id)
            }
        }
        return out.values.sortedBy { it.name.lowercase() }
    }

    private fun events(path: String): List<JSONObject> =
        getJson("https://www.thesportsdb.com/api/v1/json/$key/$path").optJSONArray("events").objects()

    /** Games on a local day (yyyyMMdd). TheSportsDB dates are UTC, so evening games sit on the next UTC day. */
    fun day(league: League, day: String): List<SportsGame> {
        if (!Espn.logos.containsKey(league.id)) runCatching {
            getJson("https://www.thesportsdb.com/api/v1/json/$key/lookupleague.php?id=${league.tsdb}")
                .optJSONArray("leagues")?.optJSONObject(0)?.let { l ->
                    l.optString("strBadge").ifBlank { l.optString("strLogo") }.takeIf { it.startsWith("http") }?.let { Espn.logos[league.id] = it }
                }
        }
        val local = SimpleDateFormat("yyyyMMdd", Locale.US).parse(day) ?: return emptyList()
        val utc = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val out = ArrayList<SportsGame>()
        for (d in listOf(local.time, local.time + 86_400_000L)) {
            out += events("eventsday.php?d=${utc.format(d)}&l=${league.tsdb}").mapNotNull { parse(it, league.id) }
        }
        val start = local.time
        val end = Calendar.getInstance().apply { timeInMillis = start; add(Calendar.DAY_OF_YEAR, 1) }.timeInMillis
        return out.filter { it.start in start until end }.distinctBy { it.id }.sortedWith(SportsGame.order)
    }

    fun next(league: League, team: String): List<SportsGame> =
        events("eventsnext.php?id=$team").mapNotNull { parse(it, league.id) }.take(5)

    private fun abbr(name: String) = (name.split(' ').firstOrNull() ?: "?").take(3).uppercase()

    private fun team(e: JSONObject, side: String): SportsTeam {
        val name = e.optString("str${side}Team").ifBlank { "?" }
        val keywords = listOfNotNull(name, name.split(' ').last().takeIf { it.length >= 4 && it != name })
        return SportsTeam(abbr(name), name, null, str(e.opt("int${side}Score")),
            e.optString("str${side}TeamBadge").ifBlank { null }, null, keywords, e.optString("id${side}Team"))
    }

    fun parse(e: JSONObject, league: String): SportsGame? {
        val id = e.optString("idEvent").ifBlank { return null }
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val start = runCatching { fmt.parse(e.optString("strTimestamp").take(19))!!.time }.getOrDefault(System.currentTimeMillis())
        val status = e.optString("strStatus").let { if (it == "null") "" else it.trim() }
        val up = status.uppercase()
        val hasScore = str(e.opt("intHomeScore")) != null
        var detail = status
        val state = when {
            e.optString("strPostponed") == "yes" || up.startsWith("POST") || up == "PST" -> { detail = "Postponed"; GameState.Final }
            up in setOf("FT", "AOT", "AP", "AET", "PEN", "MATCH FINISHED", "FINISHED", "AWD") -> {
                detail = if (up == "FT" || up.contains("FINISH")) "Final" else "Final/${if (up == "AP") "SO" else "OT"}"
                GameState.Final
            }
            up.isEmpty() || up == "NS" || up == "TBD" || up == "NOT STARTED" ->
                if (start < System.currentTimeMillis() - 15 * 60_000L && hasScore) { detail = "Final"; GameState.Final } else GameState.Pre
            else -> {
                e.optString("strProgress").takeIf { it.isNotBlank() && it != "null" }?.let { detail = "$status $it" }
                GameState.Live
            }
        }
        return SportsGame("tsdb$id", league, start, state, detail, team(e, "Away"), team(e, "Home"), emptyList(),
            period = if (state == GameState.Live) up.take(1).toIntOrNull() ?: 0 else 0)
    }
}

/** A heads-up shown in any tab: a favourite team's game starting, a close game, or a reminder. */
data class SportsAlert(val title: String, val message: String, val game: SportsGame, val at: Long = System.currentTimeMillis())

/**
 * Scores for Sports. Only enabled leagues are downloaded. While Sports is open all of them
 * refresh; elsewhere only what alerts need (your teams' leagues, or every league when close-game
 * alerts are on for all). Each league refreshes on its own schedule: every 30 s while it has a
 * game on (60 s in the background), every minute when a game is about to start, otherwise every 10 minutes.
 */
object Sports {
    /** "day:league" (day 0 = today, 1 = tomorrow) -> games. */
    val games = mutableStateMapOf<String, List<SportsGame>>()
    val failed = mutableStateMapOf<String, Boolean>()
    /** Why a "day:league" failed, in a few words for the screen. */
    private val reasons = mutableStateMapOf<String, String>()
    val updated = mutableLongStateOf(0L)
    val dayOffset = mutableIntStateOf(0)
    /** League picked in Sports. Kept here so it survives a trip to full screen and back. */
    val lastLeague = androidx.compose.runtime.mutableStateOf("all")
    /** Game shown in the score bug and highlighted. Kept here so it survives a trip to full screen. */
    val focusedGame = androidx.compose.runtime.mutableStateOf<String?>(null)
    /** Game card last opened ("league-gameId"); Back from the game puts focus back on it. */
    var lastGame: String? by mutableStateOf(null)
    /** Set when returning from a game: Sports focuses [lastGame] instead of the league list. */
    val restoreFocus = androidx.compose.runtime.mutableStateOf(false)
    /** Sports is on screen. */
    val visible = mutableStateOf(false)
    val alert = mutableStateOf<SportsAlert?>(null)
    /** A game to watch as soon as Sports opens (from an alert). */
    val pendingWatch = mutableStateOf<SportsGame?>(null)
    /** Games picked for Multiview (up to 4). */
    val multi = mutableStateListOf<SportsGame>()

    private val due = HashMap<String, Long>()
    private var today = dayKey(0)
    private val alerted = HashSet<String>()

    fun enabled() = Leagues.filter { it.id !in Prefs.sportsOff }

    /** League logos (league id -> URL), kept between runs so the sidebar has them at once. */
    val leagueLogos = mutableStateMapOf<String, String>().apply {
        for (e in Prefs.sportsLeagueLogos) { val i = e.indexOf('|'); if (i > 0) put(e.substring(0, i), e.substring(i + 1)) }
    }
    private fun syncLogos() {
        var changed = false
        for ((k, v) in Espn.logos) if (leagueLogos[k] != v) { leagueLogos[k] = v; changed = true }
        if (changed) Prefs.sportsLeagueLogos = leagueLogos.map { "${it.key}|${it.value}" }.toSet()
    }

    fun dayMillis(offset: Int): Long = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, offset) }.timeInMillis
    fun dayKey(offset: Int): String = SimpleDateFormat("yyyyMMdd", Locale.US).format(dayMillis(offset))

    fun games(league: String, day: Int = dayOffset.intValue): List<SportsGame> = games["$day:$league"].orEmpty()
    fun isLoaded(league: String): Boolean = games.containsKey("${dayOffset.intValue}:$league")
    fun hasFailed(league: String): Boolean = failed["${dayOffset.intValue}:$league"] == true

    /** What to say instead of "no games" when scores for some of [leagues] didn't load; null when they all did. */
    fun failure(leagues: List<League>, day: Int = dayOffset.intValue): String? {
        val bad = leagues.filter { failed["$day:${it.id}"] == true }
        if (bad.isEmpty()) return null
        val why = bad.firstNotNullOfOrNull { reasons["$day:${it.id}"] }?.let { " ($it)" }.orEmpty()
        return when {
            bad.size <= 3 -> "Couldn't load ${bad.joinToString(", ") { it.name }} scores"
            bad.size == leagues.size -> "Couldn't load scores"
            else -> "Couldn't load scores for ${bad.size} of your ${leagues.size} leagues"
        } + "$why. Trying again shortly."
    }

    internal fun reason(e: Throwable): String = when (e) {
        is java.net.UnknownHostException -> "address not found"
        is java.net.SocketTimeoutException -> "no answer in time"
        is javax.net.ssl.SSLException -> "secure connection failed; check the device's date and time"
        is org.json.JSONException -> "unreadable answer"
        else -> e.message?.takeIf { it.startsWith("HTTP ") } ?: e.javaClass.simpleName
    }

    // Favourites and reminders

    fun isFavorite(t: SportsTeam, league: String) = t.id.isNotEmpty() && "$league:${t.id}" in Prefs.sportsFavorites
    fun isFavorite(g: SportsGame) = isFavorite(g.away, g.league) || isFavorite(g.home, g.league)
    fun toggleFavorite(t: SportsTeam, league: String) {
        if (t.id.isEmpty()) return
        val k = "$league:${t.id}"
        Prefs.sportsFavorites = if (k in Prefs.sportsFavorites) Prefs.sportsFavorites - k else Prefs.sportsFavorites + k
    }

    val reminders = mutableStateListOf<SportsGame>().apply {
        runCatching { addAll(storeJson.decodeFromString<List<SportsGame>>(Prefs.sportsReminders.ifEmpty { "[]" })) }
    }
    fun hasReminder(g: SportsGame) = reminders.any { it.id == g.id }
    fun toggleReminder(g: SportsGame) {
        if (hasReminder(g)) reminders.removeAll { it.id == g.id } else reminders.add(g)
        saveReminders()
    }
    private fun saveReminders() { Prefs.sportsReminders = storeJson.encodeToString(reminders.toList()) }

    fun toggleMulti(g: SportsGame) {
        if (multi.any { it.id == g.id }) multi.removeAll { it.id == g.id } else if (multi.size < 4) multi.add(g)
    }

    /** Favourite teams' games first, then the usual order. */
    fun sortedForYou(list: List<SportsGame>) = list.sortedWith(compareBy<SportsGame> { if (isFavorite(it)) 0 else 1 }.then(SportsGame.order))

    /** Today's games for the ticker: your teams, then live, finished, upcoming. */
    fun ticker(): List<SportsGame> {
        val rank = { s: GameState -> when (s) { GameState.Live -> 0; GameState.Final -> 1; GameState.Pre -> 2 } }
        return enabled().flatMap { games(it.id, 0) }
            .sortedWith(compareBy({ if (isFavorite(it)) 0 else 1 }, { rank(it.state) }, { it.start }))
    }

    /** Runs for as long as the app is open. */
    suspend fun run() {
        while (true) {
            val k = dayKey(0)
            if (k != today) { today = k; games.clear(); failed.clear(); due.clear(); alerted.clear() }
            checkReminders()
            refreshDue()
            delay(5_000)
        }
    }

    suspend fun refreshNow() { due.clear(); refreshDue() }

    /** Leagues to keep fresh right now. */
    private fun wanted(): List<League> {
        if (visible.value) return enabled()
        return when (Prefs.sportsAlerts) {
            "off" -> emptyList()
            "all" -> enabled()
            else -> {
                val favLeagues = Prefs.sportsFavorites.map { it.substringBefore(':') }.toSet()
                enabled().filter { it.id in favLeagues }
            }
        }
    }

    suspend fun refreshDue() = coroutineScope {
        val now = System.currentTimeMillis()
        val vis = visible.value
        // Today always (the ticker and alerts), plus the day being viewed.
        val days = if (vis) setOf(0, dayOffset.intValue) else setOf(0)
        val jobs = days.flatMap { d -> wanted().filter { (due["$d:${it.id}"] ?: 0L) <= now }.map { d to it } }
        if (jobs.isEmpty()) return@coroutineScope
        jobs.map { (d, l) ->
            val key = dayKey(d)
            async(Dispatchers.IO) { Triple(d, l, runCatching { Espn.scoreboard(l, key) }) }
        }.awaitAll().forEach { (d, l, loaded) ->
            val k = "$d:${l.id}"
            val result = loaded.getOrNull()
            loaded.exceptionOrNull()?.let { reasons[k] = reason(it); android.util.Log.w("Sports", "${l.id} scores failed", it) }
            if (result != null) {
                games[k] = result; failed.remove(k)
                if (d == 0) checkAlerts(result)
            } else failed[k] = true
            var wait = interval(result)
            if (!vis) wait = maxOf(wait, 60_000L)
            due[k] = System.currentTimeMillis() + wait
        }
        syncLogos()
        updated.longValue = System.currentTimeMillis()
    }

    private fun interval(list: List<SportsGame>?): Long = when {
        list == null -> 60_000L
        list.any { it.state == GameState.Live } -> 30_000L
        list.any { it.state == GameState.Pre && it.start - System.currentTimeMillis() < 15 * 60_000L } -> 60_000L
        else -> 600_000L
    }

    // Alerts

    private fun checkAlerts(list: List<SportsGame>) {
        val mode = Prefs.sportsAlerts
        if (mode == "off") return
        for (g in list) {
            if (g.state != GameState.Live) continue
            val fav = isFavorite(g)
            // Kick-off: a favourite's game that started in the last 15 minutes.
            if (fav && alerted.add("k" + g.id) && g.start > System.currentTimeMillis() - 15 * 60_000L) {
                alert.value = SportsAlert("${g.title} has started", g.networks.firstOrNull()?.let { "On $it" } ?: "Live now", g)
            }
            if (g.isClose && (fav || mode == "all") && alerted.add("c" + g.id)) {
                alert.value = SportsAlert("Close game: ${g.away.abbr} ${g.away.score.orEmpty()} – ${g.home.abbr} ${g.home.score.orEmpty()}",
                    "${g.detail} · ${LeagueById[g.league]?.short.orEmpty()}", g)
            }
        }
    }

    /** Reminders fire five minutes before the start. */
    private fun checkReminders() {
        val now = System.currentTimeMillis()
        val fire = reminders.filter { it.start - now <= 5 * 60_000L }
        if (fire.isEmpty()) return
        reminders.removeAll { r -> fire.any { it.id == r.id } }
        saveReminders()
        fire.lastOrNull { it.start > now - 30 * 60_000L }?.let { g ->
            alert.value = SportsAlert("Starting soon: ${g.title}", "Starts in a few minutes" + (g.networks.firstOrNull()?.let { " · $it" } ?: ""), g)
        }
    }

    // On-demand data for the game and standings screens (run off the main thread).

    suspend fun boxScore(g: SportsGame): BoxScore? = withContext(Dispatchers.IO) { runCatching { Espn.summary(g) }.getOrNull() }
    suspend fun standings(l: League): List<StandingsGroup>? = withContext(Dispatchers.IO) { runCatching { Espn.standings(l) }.getOrNull() }
    suspend fun schedule(l: League, team: String): List<SportsGame>? =
        withContext(Dispatchers.IO) { runCatching { Espn.teamSchedule(l, team) }.getOrNull() }
}
