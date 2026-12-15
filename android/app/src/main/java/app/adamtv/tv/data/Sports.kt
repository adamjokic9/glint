package app.adamtv.tv.data

import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import okhttp3.Request
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** A league in Sports. Scores come from ESPN's free public scoreboard feed (no key). Same list as the Mac app. */
data class League(val id: String, val name: String, val short: String, val sport: String, val path: String) {
    /** Words that identify this league's package groups in a playlist ("NHL Center Ice", "NBA League Pass"). */
    val packageKeys: List<String> get() = when (id) {
        "ncaab", "ncaaf" -> listOf("ncaa", "college")
        "epl" -> listOf("premierleague", "epl")
        "ucl" -> listOf("championsleague", "ucl")
        "uel" -> listOf("europaleague", "uel")
        else -> listOf(id)
    }
}

val Leagues = listOf(
    League("nba", "NBA", "NBA", "Basketball", "basketball/nba"),
    League("nhl", "NHL", "NHL", "Hockey", "hockey/nhl"),
    League("nfl", "NFL", "NFL", "Football", "football/nfl"),
    League("mlb", "MLB", "MLB", "Baseball", "baseball/mlb"),
    League("ncaab", "College Basketball", "NCAAB", "Basketball", "basketball/mens-college-basketball"),
    League("ncaaf", "College Football", "NCAAF", "Football", "football/college-football"),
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

data class SportsTeam(
    val abbr: String, val name: String, val record: String?, val score: String?, val logo: String?, val color: String?,
    /** Names to look for in channel names and guide titles ("Celtics", "Boston Celtics", "Blue Devils"). */
    val keywords: List<String> = emptyList(),
)

/** Declared in display order: live, upcoming, finished. */
enum class GameState { Live, Pre, Final }

data class SportsGame(
    val id: String, val league: String, val start: Long, val state: GameState,
    /** ESPN's short status, e.g. "4:12 - 3rd", "Halftime", "Final/OT". */
    val detail: String,
    val away: SportsTeam, val home: SportsTeam, val networks: List<String>,
)

object Espn {
    fun scoreboard(league: League, day: String): List<SportsGame> {
        val url = "https://site.api.espn.com/apis/site/v2/sports/${league.path}/scoreboard?dates=$day&limit=200"
        XtreamApi.http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
            return parse(r.body?.string().orEmpty(), league.id)
        }
    }

    private fun parseDate(s: String): Long {
        for (f in listOf("yyyy-MM-dd'T'HH:mm'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'")) {
            val fmt = SimpleDateFormat(f, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            runCatching { return fmt.parse(s)!!.time }
        }
        return System.currentTimeMillis()
    }

    fun parse(json: String, league: String): List<SportsGame> {
        val events = JSONObject(json).optJSONArray("events") ?: return emptyList()
        val out = ArrayList<SportsGame>()
        for (i in 0 until events.length()) {
            val ev = events.optJSONObject(i) ?: continue
            val comp = ev.optJSONArray("competitions")?.optJSONObject(0) ?: continue
            val cs = comp.optJSONArray("competitors") ?: continue
            if (cs.length() < 2) continue
            var home: JSONObject? = null
            var away: JSONObject? = null
            for (j in 0 until cs.length()) {
                val c = cs.optJSONObject(j) ?: continue
                when (c.optString("homeAway")) { "home" -> home = c; "away" -> away = c }
            }
            val h = home ?: cs.getJSONObject(0)
            val a = away ?: cs.getJSONObject(1)
            val type = ev.optJSONObject("status")?.optJSONObject("type")
            val state = when (type?.optString("state")) { "in" -> GameState.Live; "post" -> GameState.Final; else -> GameState.Pre }
            val nets = LinkedHashSet<String>()
            comp.optJSONArray("broadcasts")?.let { b ->
                for (k in 0 until b.length()) b.optJSONObject(k)?.optJSONArray("names")?.let { n ->
                    for (m in 0 until n.length()) n.optString(m).takeIf { it.isNotBlank() }?.let { nets.add(it) }
                }
            }
            out.add(SportsGame(ev.optString("id"), league, parseDate(ev.optString("date")), state,
                type?.optString("shortDetail").orEmpty(), team(a), team(h), nets.toList()))
        }
        return out.sortedWith(compareBy({ it.state.ordinal }, { it.start }))
    }

    private fun team(c: JSONObject): SportsTeam {
        val t = c.optJSONObject("team") ?: JSONObject()
        val abbr = t.optString("abbreviation").ifBlank { "?" }
        val score = if (c.has("score") && !c.isNull("score")) c.get("score").toString().takeIf { it.isNotBlank() } else null
        val record = c.optJSONArray("records")?.optJSONObject(0)?.optString("summary")?.takeIf { it.isNotBlank() }
        val keywords = listOf("shortDisplayName", "displayName", "name").map { t.optString(it) }.filter { it.length >= 4 }.distinct()
        return SportsTeam(
            abbr, t.optString("shortDisplayName").ifBlank { t.optString("displayName").ifBlank { abbr } },
            record, score, t.optString("logo").ifBlank { null }, t.optString("color").ifBlank { null }, keywords,
        )
    }
}

/**
 * Scores for Sports. Only enabled leagues are downloaded, and only while Sports is open. Each
 * league refreshes on its own schedule: every 30 s while a game is on, every minute when one is
 * about to start, otherwise every 10 minutes.
 */
object Sports {
    /** "day:league" (day 0 = today, 1 = tomorrow) -> games. */
    val games = mutableStateMapOf<String, List<SportsGame>>()
    val failed = mutableStateMapOf<String, Boolean>()
    val updated = mutableLongStateOf(0L)
    val dayOffset = mutableIntStateOf(0)
    private val due = HashMap<String, Long>()
    private var today = dayKey(0)

    fun enabled() = Leagues.filter { it.id !in Prefs.sportsOff }

    fun dayMillis(offset: Int): Long = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, offset) }.timeInMillis
    fun dayKey(offset: Int): String = SimpleDateFormat("yyyyMMdd", Locale.US).format(dayMillis(offset))

    fun games(league: String, day: Int = dayOffset.intValue): List<SportsGame> = games["$day:$league"].orEmpty()
    fun isLoaded(league: String): Boolean = games.containsKey("${dayOffset.intValue}:$league")
    fun hasFailed(league: String): Boolean = failed["${dayOffset.intValue}:$league"] == true

    /** Today's games for the ticker: live, then finished, then upcoming. */
    fun ticker(): List<SportsGame> {
        val rank = { s: GameState -> when (s) { GameState.Live -> 0; GameState.Final -> 1; GameState.Pre -> 2 } }
        return enabled().flatMap { games(it.id, 0) }.sortedWith(compareBy({ rank(it.state) }, { it.start }))
    }

    /** Runs while Sports is on screen (cancelled when you leave). */
    suspend fun run() {
        while (true) {
            val k = dayKey(0)
            if (k != today) { today = k; games.clear(); failed.clear(); due.clear() }
            refreshDue()
            delay(5_000)
        }
    }

    suspend fun refreshNow() { due.clear(); refreshDue() }

    suspend fun refreshDue() = coroutineScope {
        val now = System.currentTimeMillis()
        val days = setOf(0, dayOffset.intValue)
        val jobs = days.flatMap { d -> enabled().filter { (due["$d:${it.id}"] ?: 0L) <= now }.map { d to it } }
        if (jobs.isEmpty()) return@coroutineScope
        jobs.map { (d, l) ->
            val key = dayKey(d)
            async(Dispatchers.IO) { Triple(d, l, runCatching { Espn.scoreboard(l, key) }.getOrNull()) }
        }.awaitAll().forEach { (d, l, result) ->
            val k = "$d:${l.id}"
            if (result != null) { games[k] = result; failed.remove(k) } else failed[k] = true
            due[k] = System.currentTimeMillis() + interval(result)
        }
        updated.longValue = System.currentTimeMillis()
    }

    private fun interval(list: List<SportsGame>?): Long = when {
        list == null -> 60_000L
        list.any { it.state == GameState.Live } -> 30_000L
        list.any { it.state == GameState.Pre && it.start - System.currentTimeMillis() < 15 * 60_000L } -> 60_000L
        else -> 600_000L
    }
}
