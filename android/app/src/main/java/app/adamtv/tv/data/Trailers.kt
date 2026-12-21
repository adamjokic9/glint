package app.adamtv.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URLEncoder
import kotlin.math.abs

/** What the browse preview shows for one title: a wide image, a short plot and its YouTube trailers. */
data class TrailerInfo(
    val backdrop: String,       // full TMDB image URL or ""
    val overview: String,
    val youtube: List<String>,  // YouTube video ids, best first (the next is tried if one won't embed)
)

/**
 * Netflix-style previews while browsing Movies and Series: looks up the title on TMDB (by the
 * provider's TMDB id, else by name and year) and picks its trailer. Uses the same key as Trending.
 * Results live in a small in-memory cache, so going back over a row costs nothing.
 */
object Trailers {
    private val cache = object : LinkedHashMap<String, TrailerInfo>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TrailerInfo>?) = size > 300
    }
    private val none = TrailerInfo("", "", emptyList())

    fun cached(kind: String, id: String): TrailerInfo? = synchronized(cache) { cache["$kind:$id"] }

    /** [kind] is "vod" or "series". Never throws; a title TMDB doesn't know gives an empty result. */
    suspend fun lookup(kind: String, id: String, tmdbId: String, name: String, year: Int): TrailerInfo {
        cached(kind, id)?.let { return it }
        if (!Trending.hasKey()) return none
        val info = withContext(Dispatchers.IO) {
            try {
                val t = if (kind == "vod") "movie" else "tv"
                val tid = tmdbId.trim().takeIf { it.isNotEmpty() && it != "0" && it.all(Char::isDigit) }
                    ?: search(t, name, year) ?: return@withContext none
                val o = Trending.tmdbJson("$t/$tid?append_to_response=videos&include_video_language=en,null") ?: return@withContext none
                val backdrop = o.s("backdrop_path").takeIf { it.startsWith("/") }?.let { "https://image.tmdb.org/t/p/w780$it" }.orEmpty()
                val videos = ((o["videos"] as? JsonObject)?.get("results") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                    .filter { it.s("site") == "YouTube" && it.s("key").isNotBlank() }
                // Trailers first, then teasers; official and English ones before fan uploads and dubs.
                fun rank(v: JsonObject): Int {
                    val type = when (v.s("type")) { "Trailer" -> 0; "Teaser" -> 1; "Clip" -> 3; "Featurette" -> 4; else -> 5 }
                    val official = if (v.s("official") == "true") 0 else 1
                    val lang = if (v.s("iso_639_1").let { it == "en" || it.isEmpty() || it == "null" }) 0 else 1
                    return type * 4 + lang * 2 + official
                }
                TrailerInfo(backdrop, o.s("overview"), videos.sortedBy(::rank).map { it.s("key") }.distinct().take(4))
            } catch (_: Exception) { null }
        } ?: return none   // no answer (network): try again next time instead of remembering "nothing"
        synchronized(cache) { cache["$kind:$id"] = info }
        return info
    }

    /** TMDB id for a playlist title: the first search hit within a year of the playlist's year. */
    private fun search(t: String, name: String, year: Int): String? {
        val q = TitleMatch.norm(name).ifBlank { return null }
        val enc = URLEncoder.encode(q, "UTF-8")
        val yearParam = if (year > 0) (if (t == "movie") "&year=$year" else "&first_air_date_year=$year") else ""
        fun hits(extra: String) = (Trending.tmdbJson("search/$t?query=$enc&include_adult=false$extra")?.get("results") as? JsonArray)
            .orEmpty().mapNotNull { it as? JsonObject }
        var results = hits(yearParam)
        if (results.isEmpty() && yearParam.isNotEmpty()) results = hits("")   // the playlist's year is sometimes off
        val pick = results.firstOrNull { r ->
            val y = (r.s("release_date").ifEmpty { r.s("first_air_date") }).take(4).toIntOrNull() ?: 0
            year == 0 || y == 0 || abs(y - year) <= 1
        } ?: results.firstOrNull()
        return pick?.s("id")?.takeIf { it.isNotEmpty() }
    }

    private fun JsonObject.s(k: String): String = (this[k] as? JsonPrimitive)?.content ?: ""
}
