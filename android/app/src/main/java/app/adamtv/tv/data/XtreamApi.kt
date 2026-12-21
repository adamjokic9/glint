package app.adamtv.tv.data

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class XtreamException(message: String) : IOException(message)

private val json = Json { ignoreUnknownKeys = true; isLenient = true }

fun JsonElement?.str(): String = when (this) {
    null, JsonNull -> ""
    is JsonPrimitive -> content
    else -> ""
}
fun JsonElement?.obj(): JsonObject? = this as? JsonObject
fun JsonObject?.s(key: String): String = this?.get(key).str()

class XtreamApi(input: Credentials) {
    val credentials: Credentials
    private val base: HttpUrl

    init {
        var server = input.server.trim()
        if (!server.lowercase().startsWith("http")) server = "http://$server"
        // People often paste a full player_api.php or get.php link; keep only scheme://host:port.
        val parsed = server.toHttpUrlOrNull() ?: throw XtreamException(
            "That server address doesn't look right. Include http:// and the port, e.g. http://example.com:8080"
        )
        base = HttpUrl.Builder().scheme(parsed.scheme).host(parsed.host).port(parsed.port).build()
        credentials = Credentials(base.toString().trimEnd('/'), input.username.trim(), input.password.trim())
    }

    val baseUrl: String get() = credentials.server

    companion object {
        val http: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
        var userAgent: String = "AdamTV/1.0"
    }

    private fun apiUrl(params: Map<String, String>): HttpUrl {
        val b = base.newBuilder().addPathSegment("player_api.php")
            .addQueryParameter("username", credentials.username)
            .addQueryParameter("password", credentials.password)
        params.toSortedMap().forEach { (k, v) -> b.addQueryParameter(k, v) }
        return b.build()
    }

    private fun request(url: HttpUrl) = Request.Builder().url(url).header("User-Agent", userAgent).build()

    private suspend fun <T> call(params: Map<String, String>, parse: (java.io.Reader) -> T): T =
        withContext(Dispatchers.IO) {
            cancelling(http.newCall(request(apiUrl(params)))) { call ->
                call.execute().use { resp ->
                    if (resp.code == 401 || resp.code == 403) throw XtreamException("The server rejected that username or password.")
                    if (!resp.isSuccessful) throw XtreamException("The server answered with an error (${resp.code}).")
                    val body = resp.body ?: throw XtreamException("The server sent an empty answer.")
                    parse(body.charStream())
                }
            }
        }

    /**
     * Runs a blocking [call], and drops the connection as soon as the coroutine is cancelled. Without
     * this, guide rows that had scrolled away kept downloading, and held up the rows on screen.
     */
    private suspend fun <T> cancelling(call: Call, block: (Call) -> T): T = coroutineScope {
        val finished = AtomicBoolean(false)
        val watcher = launch { try { awaitCancellation() } finally { if (!finished.get()) call.cancel() } }
        try { block(call) } finally { finished.set(true); watcher.cancel() }
    }

    private suspend fun element(params: Map<String, String>): JsonElement = call(params) { r ->
        val text = r.readText()
        if (text.isBlank()) JsonNull else try { json.parseToJsonElement(text) } catch (e: Exception) {
            throw XtreamException("The server sent something unexpected.")
        }
    }

    // MARK: Account

    suspend fun login(): AccountInfo {
        val root = element(emptyMap()).obj()
        val u = root?.get("user_info").obj() ?: throw XtreamException("The server rejected that username or password.")
        val info = AccountInfo(
            auth = u.s("auth") == "1" || u.s("auth") == "true",
            status = u.s("status"),
            expiry = u.s("exp_date").toLongOrNull()?.times(1000),
            maxConnections = u.s("max_connections").toIntOrNull() ?: 1,
        )
        if (!info.auth) throw XtreamException("The server rejected that username or password.")
        return info
    }

    /** For quick checks (ping, probe): gives up after 8 seconds. */
    private val quick = http.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()

    /** Round-trip time to the provider's API, in milliseconds. */
    suspend fun ping(): Long? = withContext(Dispatchers.IO) {
        val start = System.nanoTime()
        try {
            quick.newCall(request(apiUrl(emptyMap()))).execute().use { if (it.code >= 400) null else (System.nanoTime() - start) / 1_000_000 }
        } catch (e: Exception) { null }
    }

    /** How long a channel takes to start sending video, in ms. Reads the first bytes, then closes. */
    suspend fun probe(ch: Channel): Long? = withContext(Dispatchers.IO) {
        val start = System.nanoTime()
        try {
            quick.newCall(Request.Builder().url(liveUrl(ch)).header("User-Agent", userAgent).build()).execute().use { resp ->
                    if (resp.code >= 400) return@use null
                    val src = resp.body?.source() ?: return@use null
                    src.request(1)
                    (System.nanoTime() - start) / 1_000_000
                }
        } catch (e: Exception) { null }
    }

    // MARK: Lists (some panels list the same stream twice; the app needs unique ids)

    private fun cats(r: java.io.Reader) = readFlatArray(r, setOf("category_id", "category_name")) {
        Category(it["category_id"].orEmpty(), it["category_name"].orEmpty())
    }.distinctBy { it.id }

    suspend fun liveCategories() = call(mapOf("action" to "get_live_categories"), ::cats)
    suspend fun vodCategories() = call(mapOf("action" to "get_vod_categories"), ::cats)
    suspend fun seriesCategories() = call(mapOf("action" to "get_series_categories"), ::cats)

    suspend fun liveStreams(): List<Channel> = call(mapOf("action" to "get_live_streams")) { r ->
        readFlatArray(r, setOf("stream_id", "num", "name", "stream_icon", "category_id", "epg_channel_id", "tv_archive")) {
            Channel(
                id = it["stream_id"].orEmpty(), num = it["num"].orEmpty(), name = it["name"].orEmpty().trim(),
                logo = it["stream_icon"].orEmpty(), categoryId = it["category_id"].orEmpty(),
                epgId = it["epg_channel_id"].orEmpty(), hasArchive = it["tv_archive"] == "1",
            )
        }.distinctBy { it.id }
    }

    suspend fun vodStreams(): List<Movie> = call(mapOf("action" to "get_vod_streams")) { r ->
        readFlatArray(r, setOf("stream_id", "name", "stream_icon", "category_id", "rating", "container_extension", "added", "year", "release_date", "releaseDate", "tmdb", "tmdb_id")) {
            val name = it["name"].orEmpty()
            Movie(
                id = it["stream_id"].orEmpty(), name = name, poster = it["stream_icon"].orEmpty(),
                categoryId = it["category_id"].orEmpty(), rating = it["rating"]?.toDoubleOrNull() ?: 0.0,
                container = it["container_extension"].orEmpty().ifBlank { "mp4" },
                added = it["added"]?.toLongOrNull() ?: 0,
                year = parseYear(it["year"].orEmpty(), it["release_date"].orEmpty(), it["releaseDate"].orEmpty(), title = name),
                tmdb = it["tmdb"].orEmpty().ifBlank { it["tmdb_id"].orEmpty() },
            )
        }.distinctBy { it.id }
    }

    suspend fun series(): List<Series> = call(mapOf("action" to "get_series")) { r ->
        readFlatArray(r, setOf("series_id", "name", "cover", "category_id", "plot", "rating", "last_modified", "year", "release_date", "releaseDate", "tmdb", "tmdb_id")) {
            val name = it["name"].orEmpty()
            Series(
                id = it["series_id"].orEmpty(), name = name, cover = it["cover"].orEmpty(),
                categoryId = it["category_id"].orEmpty(), plot = it["plot"].orEmpty(),
                rating = it["rating"]?.toDoubleOrNull() ?: 0.0,
                lastModified = it["last_modified"]?.toLongOrNull() ?: 0,
                year = parseYear(it["year"].orEmpty(), it["release_date"].orEmpty(), it["releaseDate"].orEmpty(), title = name),
                tmdb = it["tmdb"].orEmpty().ifBlank { it["tmdb_id"].orEmpty() },
            )
        }.distinctBy { it.id }
    }

    /** Panels send the wide picture as a list or as one address. */
    private fun backdrop(info: JsonObject?): String = info?.get("backdrop_path").let { (it as? JsonArray)?.firstOrNull() ?: it }.str()

    suspend fun movieInfo(id: String): MovieInfo {
        val info = element(mapOf("action" to "get_vod_info", "vod_id" to id)).obj()?.get("info").obj()
        return MovieInfo(
            plot = info.s("plot").ifEmpty { info.s("description") }, genre = info.s("genre"),
            duration = info.s("duration"), cast = info.s("cast").ifEmpty { info.s("actors") }, director = info.s("director"),
            backdrop = backdrop(info),
        )
    }

    suspend fun seriesInfo(id: String): SeriesInfo {
        val root = element(mapOf("action" to "get_series_info", "series_id" to id)).obj()
        val info = root?.get("info").obj()
        val seasons = HashMap<Int, List<Episode>>()
        fun ep(e: JsonElement): Episode? {
            val o = e.obj() ?: return null
            val i = o["info"].obj()
            return Episode(
                id = o.s("id"), title = o.s("title"), episodeNum = o.s("episode_num").toIntOrNull() ?: 0,
                season = o.s("season").toIntOrNull() ?: 0, container = o.s("container_extension").ifBlank { "mp4" },
                plot = i.s("plot"), image = i.s("movie_image"), durationSecs = i.s("duration_secs").toIntOrNull() ?: 0,
            )
        }
        when (val eps = root?.get("episodes")) {
            is JsonObject -> eps.forEach { (k, v) ->
                val list = (v as? JsonArray)?.mapNotNull(::ep) ?: emptyList()
                seasons[k.toIntOrNull() ?: list.firstOrNull()?.season ?: 0] = list.sortedBy { it.episodeNum }
            }
            is JsonArray -> eps.forEach { v ->
                val list = (v as? JsonArray)?.mapNotNull(::ep) ?: emptyList()
                list.firstOrNull()?.let { seasons[it.season] = list.sortedBy { e -> e.episodeNum } }
            }
            else -> {}
        }
        return SeriesInfo(seasons, info.s("plot"), info.s("genre"), info.s("cast"), backdrop(info))
    }

    // MARK: Guide

    private fun programmes(el: JsonElement, shiftHours: Double): List<Programme> {
        val list = el.obj()?.get("epg_listings") as? JsonArray ?: return emptyList()
        val shift = (shiftHours * 3_600_000).toLong()
        return list.mapNotNull { e ->
            val o = e.obj() ?: return@mapNotNull null
            val s = o.s("start_timestamp").toLongOrNull() ?: return@mapNotNull null
            val t = o.s("stop_timestamp").toLongOrNull() ?: return@mapNotNull null
            Programme(
                id = o.s("id") + "-" + s, title = b64(o.s("title")), description = b64(o.s("description")),
                start = s * 1000 + shift, end = t * 1000 + shift,
            )
        }.sortedBy { it.start }
    }

    // Decoding guide text (base64 for every programme) is real work: keep it off the main thread,
    // where it made fast scrolling in the guide drop frames on Fire TV.
    suspend fun shortEpg(streamId: String, limit: Int, shiftHours: Double): List<Programme> {
        val el = element(mapOf("action" to "get_short_epg", "stream_id" to streamId, "limit" to limit.toString()))
        return withContext(Dispatchers.Default) {
            val now = System.currentTimeMillis()
            programmes(el, shiftHours).filter { it.end > now }
        }
    }

    /** The channel's schedule from 3 hours ago to 2 days ahead (providers often send a week or more). */
    suspend fun fullEpg(streamId: String, shiftHours: Double): List<Programme> {
        val el = element(mapOf("action" to "get_simple_data_table", "stream_id" to streamId))
        return withContext(Dispatchers.Default) {
            val now = System.currentTimeMillis()
            programmes(el, shiftHours).filter { it.end > now - 3 * 3_600_000L && it.start < now + 48 * 3_600_000L }
        }
    }

    // MARK: Stream URLs

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    fun streamUrl(kind: String, id: String, ext: String) =
        "${credentials.server}/$kind/${enc(credentials.username)}/${enc(credentials.password)}/$id.$ext"

    fun liveUrl(ch: Channel, format: String = Prefs.streamFormat) = streamUrl("live", ch.id, if (format == "m3u8") "m3u8" else "ts")
    fun movieUrl(m: Movie) = streamUrl("movie", m.id, m.container)
    fun episodeUrl(e: Episode) = streamUrl("series", e.id, e.container)
}

/** Xtream sends EPG text base64-encoded. */
fun b64(s: String): String = try {
    val bytes = Base64.decode(s, Base64.DEFAULT)
    val t = String(bytes, Charsets.UTF_8)
    if (t.isNotEmpty() && t.none { it == '�' }) t else s
} catch (e: Exception) { s }
