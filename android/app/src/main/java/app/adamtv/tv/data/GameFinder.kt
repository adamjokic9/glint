package app.adamtv.tv.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * A channel that may be showing a game, best first. Score: 100 = the guide says it's this game;
 * 90 = a channel named after both teams; 70 = the guide names one team; below that = a league
 * package or TV network channel we couldn't confirm. Same rules as the Mac app.
 */
data class GameMatch(val channel: Channel, val score: Int, val programme: String?) {
    companion object { const val SURE = 70 }
}

private val sportsNetworks = listOf(
    "tsn", "sportsnet", "tvasports", "rds", "nbatv", "nhlnetwork", "mlbnetwork", "nflnetwork",
    "skysports", "tntsports", "dazn", "bein", "espn", "fs1", "foxsports", "cbssports", "nbcsports",
)
private val noise = setOf("us", "usa", "ca", "uk", "hd", "fhd", "uhd", "sd", "4k", "hevc", "backup", "raw", "east", "west")

private fun compact(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
private fun qualityRank(name: String): Int {
    val n = name.lowercase()
    return when { "fhd" in n || "1080" in n -> 3; "hd" in n -> 2; "4k" in n || "uhd" in n -> 1; else -> 0 }
}

/**
 * Channels showing [game]: channels named after both teams (league package and event channels),
 * then channels whose guide lists the game (the league's package groups first, then its TV
 * networks and big sports channels). Looks up the guide for at most 60 channels. Hidden groups
 * are searched too; PIN-locked ones aren't.
 */
suspend fun LiveStore.findChannels(game: SportsGame): List<GameMatch> = coroutineScope {
    val cats = categories.value
    val locked = cats.filter { isLocked(it) }.map { it.id }.toSet()
    val pool = channels.value.filter { it.categoryId !in locked }.distinctBy { it.id }
    val keys = LeagueById[game.league]?.packageKeys.orEmpty()
    val packages = cats.filter { c ->
        val n = compact(c.name); val w = words(c.name)
        keys.any { k -> if (k.length <= 4) k in w else n.contains(k) }
    }.map { it.id }.toSet()
    val away = game.away.keywords.map(::compact).filter { it.length >= 4 }
    val home = game.home.keywords.map(::compact).filter { it.length >= 4 }
    fun hits(text: String): Int {
        val c = compact(text)
        return (if (away.any { c.contains(it) }) 1 else 0) + (if (home.any { c.contains(it) }) 1 else 0)
    }

    val found = LinkedHashMap<String, GameMatch>()
    val a = game.away.abbr.lowercase(); val h = game.home.abbr.lowercase()
    for (ch in pool) {
        // "NBA 03: Boston Celtics vs New York Knicks", or in the league's package groups "NHL 05: TOR @ MTL".
        val w = words(ch.name)
        if (hits(ch.name) == 2 || (ch.categoryId in packages && a in w && h in w)) found[ch.id] = GameMatch(ch, 90, null)
    }

    val nets = game.networks.map(::compact).filter { it.length >= 2 }
    val candidates = pool.filter { it.id !in found }.mapNotNull { ch ->
        val c = compact(ch.name)
        val n = nets.firstOrNull { c.contains(it) }
        when {
            ch.categoryId in packages -> ch to 40
            n != null -> ch to (if (words(ch.name).filter { it !in noise }.joinToString("") == n) 30 else 20)
            sportsNetworks.any { c.contains(it) } -> ch to 0
            else -> null
        }
    }.sortedByDescending { it.second }.take(60)

    // When to look in the guide: now for a game that's on, shortly after the start otherwise.
    val at = if (game.state == GameState.Live) System.currentTimeMillis()
        else maxOf(System.currentTimeMillis(), game.start + 10 * 60_000L)
    for (batch in candidates.chunked(8)) {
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
            val n = p?.let { hits(it.title + " " + it.description) } ?: 0
            val score = when (n) { 2 -> 100; 1 -> 70; else -> base }
            if (score > 0) found[ch.id] = GameMatch(ch, score, p?.title)
        }
    }

    val order = pool.withIndex().associate { it.value.id to it.index }
    found.values.sortedWith(
        compareByDescending<GameMatch> { it.score }
            .thenByDescending { qualityRank(it.channel.name) }
            .thenBy { order[it.channel.id] ?: 0 }
    )
}
