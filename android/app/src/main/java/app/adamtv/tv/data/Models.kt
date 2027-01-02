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

/** What movies and series share, so lists, sorting and chart matching are written once. */
interface VodTitle {
    val id: String
    val name: String
    val categoryId: String
    val rating: Double
    val year: Int
    val tmdb: String   // TMDB id, when the provider lists it
    /** When it was added or last updated (epoch seconds). */
    val updated: Long
}

@Serializable
data class Movie(
    override val id: String,
    override val name: String,
    val poster: String,
    override val categoryId: String,
    override val rating: Double,
    val container: String,
    val added: Long,
    override val year: Int,
    override val tmdb: String = "",
) : VodTitle {
    override val updated get() = added
}

@Serializable
data class Series(
    override val id: String,
    override val name: String,
    val cover: String,
    override val categoryId: String,
    val plot: String,
    override val rating: Double,
    val lastModified: Long,
    override val year: Int,
    override val tmdb: String = "",
) : VodTitle {
    override val updated get() = lastModified
}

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
            val rest = episodeTag.find(title)?.let { title.substring(it.range.last + 1).trim() }.orEmpty()
            return rest.ifEmpty { title.ifBlank { "Episode $episodeNum" } }
        }
}
private val episodeTag = Regex("""S\d{1,2}E\d{1,3}\s*[-–:]\s*""")

data class SeriesInfo(val seasons: Map<Int, List<Episode>>, val plot: String, val genre: String, val cast: String, val backdrop: String = "") {
    /** Every episode in watching order. */
    val all: List<Episode> get() = seasons.keys.sorted().flatMap { seasons[it].orEmpty() }.distinctBy { it.id }

    /** The episode after this one, going on to the next season. Null after the last one. */
    fun after(episodeId: String): Episode? {
        val list = all
        val i = list.indexOfFirst { it.id == episodeId }
        return if (i < 0) null else list.getOrNull(i + 1)
    }
}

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

private val anyYear = Regex("""(19|20)\d{2}""")
private val yearInParens = Regex("""\((19|20)\d{2}\)""")
private val yearAtEnd = Regex("""[-|]\s*((19|20)\d{2})\s*$""")

/** Release year from the provider fields, or "(2005)" in the title. 0 when unknown. */
fun parseYear(vararg candidates: String, title: String): Int {
    for (c in candidates) {
        if (c.isNotEmpty()) anyYear.find(c)?.let { return it.value.toInt() }
    }
    val t = yearInParens.find(title) ?: yearAtEnd.find(title)
    return t?.value?.filter { it.isDigit() }?.take(4)?.toIntOrNull() ?: 0
}
