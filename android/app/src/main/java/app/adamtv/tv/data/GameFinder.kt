package app.adamtv.tv.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * A channel that may be showing a game, best first. Score: 100 = the guide says it's this game;
 * 90 = a channel named after both teams; 70 = the guide names one team; below that = a league
 * package or TV network channel we couldn't confirm. Same rules as the Mac app.
 */
data class GameMatch(
    val channel: Channel, val score: Int, val programme: String?,
    /** Checked just now: true = the stream answers with video, false = it doesn't, null = not checked. */
    val streaming: Boolean? = null,
) {
    companion object { const val SURE = 70 }
}

private val probeClient by lazy {
    XtreamApi.http.newBuilder()
        .connectTimeout(3, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(3, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
        .build()
}

/**
 * True when the channel's stream answers right now and sends data (event and package channels
 * are often off the air outside game time). Opens one connection briefly, then closes it.
 */
suspend fun LiveStore.isStreaming(ch: Channel): Boolean = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    runCatching {
        val req = okhttp3.Request.Builder().url(api.liveUrl(ch))
            .header("User-Agent", Prefs.userAgent.ifBlank { "AdamTV/1.0" }).build()
        probeClient.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return@use false
            val src = r.body?.source() ?: return@use false
            // A few TS packets (or the start of an HLS playlist) means it's on the air.
            src.request(1880L) || src.buffer.size > 0
        }
    }.getOrDefault(false)
}

/**
 * Puts a channel that is actually streaming first: checks the likely channels in order (at most
 * four) and stops at the first one on the air. Channels found off the air move to the end.
 */
suspend fun LiveStore.verifyStreams(matches: List<GameMatch>): List<GameMatch> {
    val out = matches.toMutableList()
    var checked = 0
    for (i in out.indices) {
        if (checked >= 3) break
        val m = out[i]
        if (m.score < 40 && i > 0) break
        checked++
        val ok = isStreaming(m.channel)
        out[i] = m.copy(streaming = ok)
        if (ok) break
    }
    val (dead, rest) = out.partition { it.streaming == false }
    return rest + dead
}

private val sportsNetworks = listOf(
    "tsn", "sportsnet", "tvasports", "rds", "nbatv", "nhlnetwork", "mlbnetwork", "nflnetwork",
    "skysports", "tntsports", "dazn", "bein", "espn", "fs1", "foxsports", "cbssports", "nbcsports",
)
private val noise = setOf("us", "usa", "ca", "uk", "hd", "fhd", "uhd", "sd", "4k", "hevc", "backup", "raw", "east", "west")

private val wordSplit = Regex("[^\\p{L}\\p{N}]+")
private fun compact(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
private fun words(s: String) = s.lowercase().split(wordSplit).filter { it.isNotEmpty() }
private fun qualityRank(name: String): Int {
    val n = name.lowercase()
    return when { "fhd" in n || "1080" in n -> 3; "hd" in n -> 2; "4k" in n || "uhd" in n -> 1; else -> 0 }
}

private class NameMatches(
    val found: LinkedHashMap<String, GameMatch>,
    val candidates: List<Pair<Channel, Int>>,
    val order: Map<String, Int>,
    val hits: (String) -> Int,
)

/** Name matching over the whole playlist (pure, runs off the main thread). */
private fun matchNames(game: SportsGame, cats: List<Category>, locked: Set<String>, all: List<Channel>): NameMatches {
    val pool = all.filter { it.categoryId !in locked }.distinctBy { it.id }
    val keys = LeagueById[game.league]?.packageKeys.orEmpty()
    val packages = cats.filter { c ->
        val n = compact(c.name); val w = words(c.name)
        keys.any { k -> if (k.length <= 4) k in w else n.contains(k) }
    }.map { it.id }.toSet()
    val away = game.away.keywords.map(::compact).filter { it.length >= 4 }
    val home = game.home.keywords.map(::compact).filter { it.length >= 4 }
    val hits = { text: String ->
        val c = compact(text)
        (if (away.any { c.contains(it) }) 1 else 0) + (if (home.any { c.contains(it) }) 1 else 0)
    }
    val found = LinkedHashMap<String, GameMatch>()
    val a = game.away.abbr.lowercase(); val h = game.home.abbr.lowercase()
    val nets = game.networks.map(::compact).filter { it.length >= 2 }
    val candidates = ArrayList<Pair<Channel, Int>>()
    for (ch in pool) {
        val c = compact(ch.name)
        val inPackage = ch.categoryId in packages
        // "NBA 03: Boston Celtics vs New York Knicks", or in the league's package groups "NHL 05: TOR @ MTL".
        val bothTeams = (away.any { c.contains(it) } && home.any { c.contains(it) }) ||
            (inPackage && words(ch.name).let { w -> a in w && h in w })
        if (bothTeams) { found[ch.id] = GameMatch(ch, 90, null); continue }
        val n = nets.firstOrNull { c.contains(it) }
        when {
            inPackage -> candidates.add(ch to 40)
            n != null -> candidates.add(ch to (if (words(ch.name).filter { it !in noise }.joinToString("") == n) 30 else 20))
            sportsNetworks.any { c.contains(it) } -> candidates.add(ch to 0)
        }
    }
    return NameMatches(
        found, candidates.sortedByDescending { it.second }.take(60),
        pool.withIndex().associate { it.value.id to it.index }, hits,
    )
}

/**
 * Channels showing [game]: channels named after both teams (league package and event channels),
 * then channels whose guide lists the game (the league's package groups first, then its TV
 * networks and big sports channels). Looks up the guide for at most 60 channels. Hidden groups
 * are searched too; PIN-locked ones aren't. Never throws: any failure just means fewer matches.
 */
suspend fun LiveStore.findChannels(game: SportsGame): List<GameMatch> {
    val cats = categories.value
    val locked = cats.filter { isLocked(it) }.map { it.id }.toSet()
    val all = channels.value
    // Big playlists on a Fire TV take a while to scan, so keep it off the main thread.
    val m = runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { matchNames(game, cats, locked, all) } }
        .getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; return emptyList() }
    val found = m.found

    // When to look in the guide: now for a game that's on, shortly after the start otherwise.
    val at = if (game.state == GameState.Live) System.currentTimeMillis()
        else maxOf(System.currentTimeMillis(), game.start + 10 * 60_000L)
    runCatching {
        coroutineScope {
            for (batch in m.candidates.chunked(8)) {
                batch.map { (ch, base) ->
                    async {
                        val cached = nowNext[ch.id]
                        val list = if (cached != null && cached.any { it.start <= at && it.end > at }) cached
                            else runCatching { api.shortEpg(ch.id, 4, Prefs.epgShiftHours.toDouble()) }.getOrNull()
                        Triple(ch, base, list)
                    }
                }.awaitAll().forEach { (ch, base, list) ->
                    if (list != null && ch.id !in nowNext) nowNext[ch.id] = list
                    val p = list?.firstOrNull { it.start <= at && it.end > at }
                    val n = p?.let { m.hits(it.title + " " + it.description) } ?: 0
                    val score = when (n) { 2 -> 100; 1 -> 70; else -> base }
                    if (score > 0) found[ch.id] = GameMatch(ch, score, p?.title)
                }
            }
        }
    }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }

    return found.values.sortedWith(
        compareByDescending<GameMatch> { it.score }
            .thenByDescending { qualityRank(it.channel.name) }
            .thenBy { m.order[it.channel.id] ?: 0 }
    )
}
