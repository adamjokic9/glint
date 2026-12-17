package app.adamtv.tv.data

import kotlinx.serialization.Serializable

@Serializable
data class Credentials(val server: String, val username: String, val password: String)

@Serializable
data class Account(val id: String, val name: String, val credentials: Credentials)

@Serializable
data class Category(val id: String, val name: String)

@Serializable
data class Channel(
    val id: String,
    val num: String,
    val name: String,
    val logo: String,
    val categoryId: String,
    val epgId: String,
    val hasArchive: Boolean,
)

@Serializable
data class Movie(
    val id: String,
    val name: String,
    val poster: String,
    val categoryId: String,
    val rating: Double,
    val container: String,
    val added: Long,
    val year: Int,
    val tmdb: String = "",   // TMDB id, when the provider lists it
)

@Serializable
data class Series(
    val id: String,
    val name: String,
    val cover: String,
    val categoryId: String,
    val plot: String,
    val rating: Double,
    val lastModified: Long,
    val year: Int,
    val tmdb: String = "",
)

data class Episode(
    val id: String,
    val title: String,
    val episodeNum: Int,
    val season: Int,
    val container: String,
    val plot: String,
    val image: String,
    val durationSecs: Int,
) {
    /** Providers often name episodes "EN - Show (2005) - S01E01 - Title". Show just "Title". */
    val shortTitle: String
        get() {
            val m = Regex("""S\d{1,2}E\d{1,3}\s*[-–:]\s*""").find(title)
            if (m != null) {
                val rest = title.substring(m.range.last + 1).trim()
                if (rest.isNotEmpty()) return rest
            }
            return title.ifBlank { "Episode $episodeNum" }
        }
}

data class SeriesInfo(val seasons: Map<Int, List<Episode>>, val plot: String, val genre: String, val cast: String, val backdrop: String = "")

data class MovieInfo(val plot: String, val genre: String, val duration: String, val cast: String, val director: String, val backdrop: String)

data class Programme(val id: String, val title: String, val description: String, val start: Long, val end: Long) {
    /** Epoch millis. */
    fun progress(now: Long = System.currentTimeMillis()): Float {
        val total = end - start
        if (total <= 0) return 0f
        return ((now - start).toFloat() / total).coerceIn(0f, 1f)
    }
    fun isNow(now: Long = System.currentTimeMillis()) = now in start until end
}

data class AccountInfo(val auth: Boolean, val status: String, val expiry: Long?, val maxConnections: Int)

/** Release year from the provider fields, or "(2005)" in the title. 0 when unknown. */
fun parseYear(vararg candidates: String, title: String): Int {
    for (c in candidates) {
        val m = Regex("""(19|20)\d{2}""").find(c)
        if (m != null) return m.value.toInt()
    }
    val t = Regex("""\((19|20)\d{2}\)""").find(title) ?: Regex("""[-|]\s*((19|20)\d{2})\s*$""").find(title)
    return t?.value?.filter { it.isDigit() }?.take(4)?.toIntOrNull() ?: 0
}
