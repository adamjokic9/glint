package app.adamtv.tv.data

import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.text.Normalizer
import kotlin.math.abs

/** One title from TMDB's charts. */
@Serializable
data class TmdbTitle(
    val id: Int,
    val title: String,
    val original: String,
    val year: Int,
    val poster: String,   // full image URL or ""
    val rating: Double,
)

@Serializable
data class TrendingCache(val region: String, val fetched: Long, val items: List<TmdbTitle>)

/**
 * "Trending in Canada": TMDB's daily charts for movies and TV, refreshed at most once a day and
 * cached on disk. Needs the user's own free TMDB key (Settings > Movies & Series); nothing is
 * fetched without one. The same code runs on Fire Stick and Windows.
 */
object Trending {
    /** Country code to its name, and how the row heading says it ("Trending in the UK"). */
    val regions = listOf(
        "CA" to "Canada", "US" to "United States", "GB" to "United Kingdom", "AU" to "Australia", "IE" to "Ireland",
        "FR" to "France", "DE" to "Germany", "NL" to "Netherlands", "RS" to "Serbia", "HR" to "Croatia",
    )
    fun regionName(code: String = Prefs.trendingRegion) = when (code) {
        "US" -> "the US"; "GB" -> "the UK"; "NL" -> "the Netherlands"
        else -> regions.firstOrNull { it.first == code }?.second ?: code
    }

    /** The rows: "top" (Trending in <country>), then one per streaming service. */
    val lists = listOf("top", "netflix", "prime")
    /** TMDB watch-provider ids (Prime Video is 9 in some countries, 119 in others). */
    private val providers = mapOf("netflix" to "8", "prime" to "9%7C119")
    fun listTitle(list: String, region: String = Prefs.trendingRegion) = when (list) {
        "netflix" -> "Top on Netflix in ${regionName(region)}"
        "prime" -> "Top on Prime Video in ${regionName(region)}"
        else -> "Trending in ${regionName(region)}"
    }
    /** Key built into the app by CI (empty in local builds). A key typed in Settings wins. */
    var builtInKey = ""
    fun apiKey() = Prefs.tmdbKey.trim().ifEmpty { builtInKey }
    fun hasKey() = apiKey().isNotEmpty()

    /** What an empty Trending row says: why there's nothing to show. */
    fun emptyMessage(): String {
        val s = status.value
        return when {
            !hasKey() -> "See what's popular in ${regionName()} right now: add your free TMDB key in Settings > Movies & Series."
            s.isEmpty() -> "Loading what's popular in ${regionName()}…"
            !s.startsWith("Updated") -> s
            else -> "None of today's popular titles are in your playlist."
        }
    }

    /** Rows switched on in Settings. */
    fun enabledLists() = lists.filter { it == "top" || it in Prefs.trendingServices }

    /** Charts by "kind:list", e.g. "vod:netflix". */
    val charts = mutableStateOf<Map<String, List<TmdbTitle>>>(emptyMap())
    /** Last result shown in Settings: "" (never ran), a summary, or an error. */
    val status = mutableStateOf("")

    private const val DAY = 24 * 60 * 60 * 1000L
    private val lock = Mutex()

    /** Loads every enabled chart for "vod" or "series": from disk if under a day old, else from TMDB. */
    suspend fun ensure(kind: String, force: Boolean = false): Unit = lock.withLock {
        val key = apiKey()
        val region = Prefs.trendingRegion
        if (key.isEmpty() || !Prefs.showTrending) return@withLock
        for (list in enabledLists()) {
            val id = "$kind:$list"
            val cacheKey = "tmdb4-$kind-$list-$region"
            val cached = DiskCache.read<TrendingCache>(cacheKey)
            if (cached != null && charts.value[id].isNullOrEmpty()) charts.value = charts.value + (id to cached.items)
            if (!force && cached != null && System.currentTimeMillis() - cached.fetched < DAY) continue
            try {
                var items = fetch(kind, list, region, key)
                // Netflix publishes its real weekly Top 10 per country: put it first, then fill from TMDB.
                if (list == "netflix") items = netflixTop10(kind, region) + items
                if (items.isNotEmpty()) {
                    charts.value = charts.value + (id to items)
                    DiskCache.write(cacheKey, TrendingCache(region, System.currentTimeMillis(), items))
                }
                status.value = "Updated ${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date())}"
            } catch (e: Exception) {
                status.value = e.message ?: "Couldn't reach TMDB."
                if (e is TmdbException) break
            }
        }
        Unit
    }

    /** Drop the charts in memory (after the key or country changes) so the next load starts fresh. */
    fun reset() {
        charts.value = emptyMap(); status.value = ""
    }

    class TmdbException(msg: String) : Exception(msg)

    /**
     * Mixes several TMDB lists into one ranking. "Popular on streaming in <country>" counts most,
     * then today's trending titles and the country's popular list.
     */
    private suspend fun fetch(kind: String, list: String, region: String, key: String): List<TmdbTitle> = withContext(Dispatchers.IO) {
        val t = if (kind == "vod") "movie" else "tv"
        // News, talk, reality and soaps crowd the TV charts but aren't what people browse for.
        val skipGenres = setOf(10763, 10764, 10766, 10767)
        val provider = providers[list]
        // Plain "popularity" favours long-running shows and old favourites. Keep it to what's current:
        // shows with an episode out in the last ~2 months, movies released in the last ~18 months.
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        fun ago(days: Int) = day.format(java.util.Date(System.currentTimeMillis() - days * 86_400_000L))
        val recent = if (t == "tv") "&air_date.gte=${ago(60)}&without_genres=10763,10764,10766,10767"
            else "&primary_release_date.gte=${ago(540)}"
        val sources = if (provider != null) buildList {
            // Current titles on that service in the country. A negative weight only boosts titles already
            // found (here: the ones trending this week), so hyped new releases rise to the top.
            val base = "discover/$t?watch_region=$region&with_watch_providers=$provider&with_watch_monetization_types=flatrate" +
                "&sort_by=popularity.desc&include_adult=false"
            if (t == "tv") {
                // New shows (premiered in the last 2 years) count most; new seasons of older shows a bit.
                val fresh = "$base&first_air_date.gte=${ago(730)}$recent"
                add(Triple(fresh, 1, 1.0)); add(Triple(fresh, 2, 1.0))
                add(Triple("$base&air_date.gte=${ago(30)}&without_genres=10763,10764,10766,10767", 1, 0.4))
            } else {
                add(Triple("$base$recent", 1, 1.0)); add(Triple("$base$recent", 2, 1.0))
            }
            add(Triple("trending/$t/day", 1, -1.0))
            add(Triple("trending/$t/week", 1, -1.0)); add(Triple("trending/$t/week", 2, -1.0))
        } else buildList {
            val discover = "discover/$t?watch_region=$region&with_watch_monetization_types=flatrate%7Cfree%7Cads%7Crent" +
                "&sort_by=popularity.desc&include_adult=false$recent"
            // What people are watching today counts most, then this week, then what's popular on streaming.
            add(Triple("trending/$t/day", 1, 1.0)); add(Triple("trending/$t/day", 2, 1.0))
            add(Triple("trending/$t/week", 1, 0.8)); add(Triple("trending/$t/week", 2, 0.8))
            add(Triple(discover, 1, 0.7)); add(Triple(discover, 2, 0.7))
            if (t == "movie") add(Triple("movie/now_playing?region=$region", 1, 0.4))
        }
        val score = HashMap<Int, Double>()
        val byId = LinkedHashMap<Int, TmdbTitle>()
        for ((path, page, weight) in sources) {
            val results = fetchPage(path, page, key) ?: continue
            results.forEachIndexed { i, el ->
                val o = el as? JsonObject ?: return@forEachIndexed
                val genres = (o["genre_ids"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.toIntOrNull() }.orEmpty()
                if (genres.any { it in skipGenres }) return@forEachIndexed
                if (o.s("adult") == "true") return@forEachIndexed
                val id = o.s("id").toIntOrNull() ?: return@forEachIndexed
                if (weight < 0 && id !in byId) return@forEachIndexed
                val rank = (page - 1) * 20 + i
                score[id] = (score[id] ?: 0.0) + abs(weight) * (80.0 - rank.coerceAtMost(79)) / 80.0
                if (id !in byId) {
                    val title = o.s("title").ifEmpty { o.s("name") }
                    val original = o.s("original_title").ifEmpty { o.s("original_name") }
                    val date = o.s("release_date").ifEmpty { o.s("first_air_date") }
                    val poster = o.s("poster_path").takeIf { it.startsWith("/") }?.let { "https://image.tmdb.org/t/p/w342$it" }.orEmpty()
                    byId[id] = TmdbTitle(id, title, original, date.take(4).toIntOrNull() ?: 0, poster, o.s("vote_average").toDoubleOrNull() ?: 0.0)
                }
            }
        }
        byId.values.sortedByDescending { score[it.id] ?: 0.0 }
    }

    /**
     * Netflix's official weekly Top 10 for the country (tudum/top10 data file, updated Tuesdays), in rank
     * order. The titles have no TMDB id, so they match the playlist by name. Empty if it can't be read.
     */
    private suspend fun netflixTop10(kind: String, region: String): List<TmdbTitle> = withContext(Dispatchers.IO) {
        val want = if (kind == "vod") "Films" else "TV"
        val best = HashMap<Int, String>()   // rank -> title, for the newest week seen
        var week = ""
        try {
            val req = Request.Builder().url("https://www.netflix.com/tudum/top10/data/all-weeks-countries.tsv").build()
            XtreamApi.http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                val src = resp.body?.source() ?: return@withContext emptyList()
                val head = src.readUtf8Line()?.split('\t') ?: return@withContext emptyList()
                val cIso = head.indexOf("country_iso2"); val cWeek = head.indexOf("week"); val cCat = head.indexOf("category")
                val cRank = head.indexOf("weekly_rank"); val cTitle = head.indexOf("show_title")
                if (listOf(cIso, cWeek, cCat, cRank, cTitle).any { it < 0 }) return@withContext emptyList()
                while (true) {
                    val line = src.readUtf8Line() ?: break
                    if (!line.contains("\t$region\t") && !line.startsWith("$region\t")) continue   // cheap skip of other countries
                    val f = line.split('\t')
                    if (f.size <= maxOf(cIso, cWeek, cCat, cRank, cTitle)) continue
                    if (f[cIso] != region || !f[cCat].startsWith(want)) continue
                    val w = f[cWeek]
                    if (w > week) { week = w; best.clear() }
                    if (w == week) f[cRank].toIntOrNull()?.let { best[it] = f[cTitle] }
                }
            }
        } catch (_: Exception) { return@withContext emptyList() }
        best.toSortedMap().values.mapIndexed { i, t -> TmdbTitle(-(i + 1), t, t, 0, "", 0.0) }
    }

    private fun fetchPage(path: String, page: Int, key: String): JsonArray? {
        val sep = if ('?' in path) "&" else "?"
        return tmdbJson("$path${sep}page=$page", key)?.get("results")?.jsonArray
    }

    /**
     * One TMDB v3 call (blocking; call off the main thread). A v4 "read access token" is a long JWT
     * and goes in a header; a v3 API key goes in the URL. Null on any failure but a rejected key.
     */
    fun tmdbJson(path: String, key: String = apiKey()): JsonObject? {
        val bearer = key.length > 60 && key.count { it == '.' } == 2
        val sep = if ('?' in path) "&" else "?"
        var url = "https://api.themoviedb.org/3/$path${sep}language=en-US"
        if (!bearer) url += "&api_key=$key"
        val req = Request.Builder().url(url.toHttpUrl()).header("Accept", "application/json")
            .apply { if (bearer) header("Authorization", "Bearer $key") }.build()
        XtreamApi.http.newCall(req).execute().use { resp ->
            if (resp.code == 401) throw TmdbException("TMDB didn't accept that key. Check it in Settings > Movies & Series.")
            if (!resp.isSuccessful) return null
            return storeJson.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
        }
    }

    private fun JsonObject.s(k: String): String = (this[k] as? JsonPrimitive)?.content ?: ""
}

/** Finds the provider's copy of each chart title: by TMDB id first, then by cleaned-up title and year. */
object TitleMatch {
    private val bracketPrefix = Regex("""^\s*[\[(|]\s*[^\])|]{1,12}\s*[\])|]\s*[-:|]?\s*""")
    private val plainPrefix = Regex("""^\s*[A-Z0-9][A-Z0-9+]{1,5}(?:\s[A-Z0-9+]{2,5})?\s*[-|–]\s+""")
    private val langColon = Regex("""^\s*[A-Z]{2}:\s+""")
    private val yearParen = Regex("""[(\[]\s*(19|20)\d{2}\s*[)\]]""")
    private val yearTail = Regex("""\s[-–|]\s*(19|20)\d{2}\s*$""")
    private val brackets = Regex("""\[[^\]]*]""")
    private val tags = Regex("""\b(4k|uhd|fhd|hd|sd|hevc|h265|x265|1080p|720p|2160p|multi|multisub|vostfr|subbed|dubbed|imax)\b""")
    private val marks = Regex("""\p{Mn}+""")
    private val nonWord = Regex("""[^a-z0-9]+""")

    fun norm(raw: String): String {
        var s = raw
        repeat(2) { s = s.replace(bracketPrefix, "").replace(plainPrefix, "").replace(langColon, "") }
        s = s.replace(yearParen, " ").replace(yearTail, " ").replace(brackets, " ")
        s = Normalizer.normalize(s, Normalizer.Form.NFD).replace(marks, "").lowercase()
        s = s.replace("&", " and ").replace(tags, " ").replace(nonWord, " ").trim()
        if (s.startsWith("the ")) s = s.substring(4)
        return s
    }

    /** Chart titles the provider has, in chart order, at most [limit]. Each provider item is used once. */
    fun <T> match(
        chart: List<TmdbTitle>, items: List<T>, limit: Int,
        id: (T) -> String, tmdb: (T) -> String, name: (T) -> String, year: (T) -> Int, allowed: (T) -> Boolean,
    ): List<T> {
        if (chart.isEmpty() || items.isEmpty()) return emptyList()
        val byTmdb = HashMap<String, MutableList<T>>()
        val byName = HashMap<String, MutableList<T>>()
        for (x in items) {
            if (!allowed(x)) continue
            val t = tmdb(x).trim()
            if (t.isNotEmpty() && t != "0") byTmdb.getOrPut(t) { ArrayList(2) }.add(x)
            byName.getOrPut(norm(name(x))) { ArrayList(2) }.add(x)
        }
        val used = HashSet<String>()
        val out = ArrayList<T>()
        for (c in chart) {
            if (out.size >= limit) break
            var cands: List<T> = byTmdb[c.id.toString()].orEmpty()
            if (cands.isEmpty()) {
                val keys = setOf(norm(c.title), norm(c.original)).filter { it.isNotEmpty() }
                cands = keys.flatMap { byName[it].orEmpty() }.filter { c.year == 0 || year(it) == 0 || abs(year(it) - c.year) <= 1 }
                // Prefer an exact year, so a remake doesn't stand in for the original.
                cands = cands.sortedBy { if (year(it) == c.year) 0 else 1 }
            }
            val pick = cands.firstOrNull { id(it) !in used } ?: continue
            used += id(pick)
            out += pick
        }
        return out
    }
}
