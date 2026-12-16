package app.adamtv.tv.data

import kotlinx.coroutines.launch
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
    // With a one-stream account the check takes the only connection, and the provider then refuses
    // or delays the real stream (Watch got slow). Rely on the 15 s fallback instead.
    if (maxConnections <= 1) return matches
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
/** Words of a channel name without country and quality tags ("US: NBC HD" -> [nbc]). */
private fun cleanWords(s: String) = words(s).filter { it !in noise }
private fun qualityRank(name: String): Int {
    val n = name.lowercase()
    return when { "fhd" in n || "1080" in n -> 3; "hd" in n -> 2; "4k" in n || "uhd" in n -> 1; else -> 0 }
}

/**
 * A channel named after both teams. Placeholder event channels ("Next | Capitals vs Stars …",
 * replays) often show a slate, so they rank below the network on the card (95); PPV event
 * channels rank just below it too.
 */
private fun eventScore(name: String): Int {
    val w = words(name)
    return when {
        w.any { it == "next" || it == "replay" || it == "replays" || it == "upcoming" || it == "soon" } -> 35
        "ppv" in w -> 85
        else -> 90
    }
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
    // Streaming-only services ("ESPN+", "Peacock") aren't TV channels: never a sure match.
    val nets = game.networks.map { compact(it) to it.contains('+') }.filter { it.first.length >= 2 }
    val netHits = ArrayList<Pair<Channel, Int>>(); val pkgHits = ArrayList<Pair<Channel, Int>>(); val bigHits = ArrayList<Pair<Channel, Int>>()
    for (ch in pool) {
        val c = compact(ch.name)
        val inPackage = ch.categoryId in packages
        // "NBA 03: Boston Celtics vs New York Knicks", or in the league's package groups "NHL 05: TOR @ MTL".
        val bothTeams = (away.any { c.contains(it) } && home.any { c.contains(it) }) ||
            (inPackage && words(ch.name).let { w -> a in w && h in w })
        if (bothTeams) { found[ch.id] = GameMatch(ch, eventScore(ch.name), null); continue }
        // The network must start a word: "NBC 4 New York" is NBC, "CNBC" and "MSNBC" are not.
        val cw = cleanWords(ch.name); val joined = cw.joinToString("")
        val n = nets.firstOrNull { (k, _) -> cw.any { it.startsWith(k) } || joined.startsWith(k) }
        when {
            // The national network the game is listed on ("NBC", "US: NBC HD"): it's on there.
            n != null && !n.second && joined == n.first -> found[ch.id] = GameMatch(ch, 95, null)
            n != null -> netHits.add(ch to 20)
            inPackage -> pkgHits.add(ch to 40)
            sportsNetworks.any { c.contains(it) } -> bigHits.add(ch to 0)
        }
    }
    // A big league package group used to fill all 60 guide checks, so the game's network was never
    // looked at. Give each kind its own share.
    val candidates = netHits.take(24) + pkgHits.take(28)
    return NameMatches(
        found, candidates + bigHits.take(maxOf(0, 60 - candidates.size)),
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
    fun use(ch: Channel, base: Int, list: List<Programme>?) {
        if (list != null && ch.id !in nowNext) nowNext[ch.id] = list
        val p = list?.firstOrNull { it.start <= at && it.end > at }
        val n = p?.let { m.hits(it.title + " " + it.description) } ?: 0
        val score = when (n) { 2 -> 100; 1 -> 70; else -> base }
        if (score > (found[ch.id]?.score ?: 0)) found[ch.id] = GameMatch(ch, score, p?.title)
    }
    val lookups = ArrayList<Pair<Channel, Int>>()
    for ((ch, base) in m.candidates) {
        val cached = nowNext[ch.id]
        if (cached != null && cached.any { it.start <= at && it.end > at }) use(ch, base, cached) else lookups.add(ch to base)
    }
    // Guide lookups: 12 at a time and at most 5 seconds in all (batches of 8 one after another
    // made Watch take 10+ seconds). Results are used as they arrive.
    val slots = kotlinx.coroutines.sync.Semaphore(12)
    val results = java.util.concurrent.ConcurrentLinkedQueue<Triple<Channel, Int, List<Programme>?>>()
    runCatching {
        kotlinx.coroutines.withTimeoutOrNull(5_000) {
            coroutineScope {
                for ((ch, base) in lookups) launch {
                    slots.acquire()
                    try { results.add(Triple(ch, base, runCatching { api.shortEpg(ch.id, 4, Prefs.epgShiftHours.toDouble()) }.getOrNull())) }
                    finally { slots.release() }
                }
            }
        }
    }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
    val done = HashSet<String>()
    for ((ch, base, list) in results) { use(ch, base, list); done.add(ch.id) }
    // Channels never looked up (time ran out) still count by name.
    for ((ch, base) in lookups) if (ch.id !in done && base > 0 && ch.id !in found) found[ch.id] = GameMatch(ch, base, null)

    return found.values.sortedWith(
        compareByDescending<GameMatch> { it.score }
            .thenByDescending { qualityRank(it.channel.name) }
            .thenBy { m.order[it.channel.id] ?: 0 }
    )
}

// ---- Horse racing ----

private val racingKeys = listOf("fanduelracing", "fandueltv", "racingtv", "skysportsracing", "attheraces",
    "horseracing", "hrtv", "racinguk", "woodbine", "equidia", "skyracing", "racingcom", "tvgnetwork", "tvg2")

/** Is this a horse racing channel name (TVG, FanDuel TV, Racing TV, Sky Sports Racing…)? */
fun isRacingName(name: String): Boolean {
    val c = compact(name)
    if (racingKeys.any { c.contains(it) }) return true
    // "TVG" on its own word, so "TVGuide" isn't racing.
    return words(name).any { it == "tvg" }
}

/**
 * Horse racing channels in the playlist and every channel in a "Horse Racing" group. No free feed
 * has North American racecards, so Racing in Sports is built from the channels and their guide.
 */
suspend fun LiveStore.racingChannels(): List<Channel> {
    val cats = categories.value
    val locked = cats.filter { isLocked(it) }.map { it.id }.toSet()
    val all = channels.value
    return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        val groups = cats.filter { val n = it.name.lowercase(); "horse" in n || "racing tv" in n || "turf" in n }.map { it.id }.toSet()
        val seen = HashSet<String>()
        val out = ArrayList<Channel>()
        for (ch in all) {
            if (ch.categoryId in locked) continue
            if (ch.categoryId !in groups && !isRacingName(ch.name)) continue
            if (seen.add(compact(ch.name))) out.add(ch)
            if (out.size >= 60) break
        }
        out
    }
}
