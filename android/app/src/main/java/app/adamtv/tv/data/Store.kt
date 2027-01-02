package app.adamtv.tv.data

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.File

val storeJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/** Lists cached on disk so the app opens instantly; refreshed from the server in the background. */
object DiskCache {
    private lateinit var dir: File
    fun init(ctx: Context) { dir = File(ctx.filesDir, "cache").apply { mkdirs() } }

    private fun file(key: String) = File(dir, key.hashCode().toUInt().toString(16) + ".json")

    // Read and written as a stream: a big playlist is several MB, and building it as one string first
    // doubled the memory needed at startup.
    @OptIn(ExperimentalSerializationApi::class)
    suspend inline fun <reified T> read(key: String): T? = withContext(Dispatchers.IO) {
        try { fileFor(key).inputStream().use { storeJson.decodeFromStream<T>(it) } } catch (_: Exception) { null }
    }

    /** Written next to the old file, then swapped in, so closing the app halfway never leaves a broken list. */
    @OptIn(ExperimentalSerializationApi::class)
    suspend inline fun <reified T> write(key: String, value: T) = withContext(Dispatchers.IO) {
        val file = fileFor(key)
        val tmp = File(file.path + ".tmp")
        try {
            tmp.outputStream().buffered().use { storeJson.encodeToStream(value, it) }
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        } catch (_: Exception) { tmp.delete() }
        Unit
    }

    fun fileFor(key: String) = file(key)
    fun clear() { dir.listFiles()?.forEach { it.delete() } }
    fun sizeBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0
}

@Serializable data class CachedLive(val categories: List<Category>, val channels: List<Channel>)
@Serializable data class CachedMovies(val categories: List<Category>, val items: List<Movie>)
@Serializable data class CachedSeries(val categories: List<Category>, val items: List<Series>)

/** Saved playlists (Xtream logins), kept in app-private storage. */
object Accounts {
    private lateinit var ctx: Context
    val list = mutableStateListOf<Account>()
    val active = mutableStateOf<Account?>(null)

    fun init(c: Context) {
        ctx = c
        val sp = c.getSharedPreferences("accounts", Context.MODE_PRIVATE)
        val saved = sp.getString("enc", null)?.let { Crypto.decrypt(it) }
        if (saved != null) runCatching { list.addAll(storeJson.decodeFromString<List<Account>>(saved)) }
        active.value = list.firstOrNull { it.id == Prefs.activeAccount } ?: list.firstOrNull()
    }

    private fun save() {
        ctx.getSharedPreferences("accounts", Context.MODE_PRIVATE).edit()
            .putString("enc", Crypto.encrypt(storeJson.encodeToString(list.toList()))).apply()
    }

    fun add(acc: Account) { list.add(acc); save(); switchTo(acc.id) }
    fun switchTo(id: String) {
        val a = list.firstOrNull { it.id == id } ?: return
        Prefs.activeAccount = id
        active.value = a
    }
    fun rename(id: String, name: String) {
        val i = list.indexOfFirst { it.id == id }
        if (i >= 0 && name.isNotBlank()) { list[i] = list[i].copy(name = name); save() }
    }
    fun remove(id: String) {
        list.removeAll { it.id == id }
        save()
        if (active.value?.id == id) {
            active.value = list.firstOrNull()
            Prefs.activeAccount = active.value?.id ?: ""
        }
        if (list.isEmpty()) DiskCache.clear()
    }
}

@Serializable
data class HistoryItem(
    val kind: String,          // live | movie | episode
    val streamId: String,
    val ext: String,
    val title: String,
    val subtitle: String,
    val image: String,
    val position: Long = 0,    // ms
    val duration: Long = 0,    // ms
    val date: Long = System.currentTimeMillis(),
    val seriesId: String = "",
) {
    val key get() = when (kind) { "live" -> "live.$streamId"; "movie" -> "movie.$streamId"; else -> "ep.$streamId" }
    val progress get() = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val inProgress get() = kind != "live" && position > 10_000 && progress < 0.95f

    /** The history entry for another episode of the same series. */
    fun forEpisode(e: Episode) = copy(
        streamId = e.id, ext = e.container, title = "${title.replace(episodeSuffix, "")} · S${e.season}E${e.episodeNum}",
        subtitle = e.shortTitle, position = 0, duration = 0,
    )
}
private val episodeSuffix = Regex(""" · S\d+E\d+$""")

/** Favorites, watch history and resume positions. */
object Library {
    private lateinit var ctx: Context
    val favorites = mutableStateOf(setOf<String>())
    val history = mutableStateListOf<HistoryItem>()
    private val sp get() = ctx.getSharedPreferences("library", Context.MODE_PRIVATE)

    fun init(c: Context) {
        ctx = c
        favorites.value = sp.getStringSet("favorites", emptySet())!!.toSet()
        sp.getString("history", null)?.let { s -> runCatching { history.addAll(storeJson.decodeFromString<List<HistoryItem>>(s)) } }
    }

    fun isFavorite(id: String) = id in favorites.value
    fun toggleFavorite(id: String) {
        favorites.value = if (id in favorites.value) favorites.value - id else favorites.value + id
        sp.edit().putStringSet("favorites", favorites.value).apply()
    }

    fun record(item: HistoryItem) {
        val old = history.firstOrNull { it.key == item.key }
        var it2 = item.copy(date = System.currentTimeMillis())
        if (old != null && item.position == 0L) it2 = it2.copy(position = old.position, duration = old.duration)
        history.removeAll { it.key == item.key }
        history.add(0, it2)
        while (history.size > 100) history.removeAt(history.size - 1)
        saveHistory()
    }

    fun updateProgress(key: String, position: Long, duration: Long) {
        val i = history.indexOfFirst { it.key == key }
        if (i < 0) return
        history[i] = history[i].copy(position = position, duration = duration)
        saveHistory()
    }

    /** Bumped on every resume change so screens that show a Resume button (Movie page) redraw. */
    private val resumeVersion = androidx.compose.runtime.mutableIntStateOf(0)
    /** Bumped when a movie/episode player closes, so the page under it can take focus back. */
    val playerClosed = androidx.compose.runtime.mutableIntStateOf(0)
    fun resumePosition(key: String): Long { resumeVersion.intValue; return sp.getLong("resume.$key", 0) }

    fun saveResume(key: String, position: Long, duration: Long) {
        updateProgress(key, position, duration)
        val e = sp.edit()
        if (duration > 0 && position.toFloat() / duration > 0.95f) e.remove("resume.$key")
        else if (position > 10_000) e.putLong("resume.$key", position)
        e.apply()
        resumeVersion.intValue++
    }

    fun remove(key: String) {
        history.removeAll { it.key == key }
        sp.edit().remove("resume.$key").apply()
        resumeVersion.intValue++
        saveHistory()
    }

    fun clearHistory() {
        val e = sp.edit()
        history.forEach { e.remove("resume.${it.key}") }
        e.apply()
        resumeVersion.intValue++
        history.clear()
        saveHistory()
    }

    private fun saveHistory() {
        sp.edit().putString("history", storeJson.encodeToString(history.toList())).apply()
    }

    /** Last measured stream quality per channel: "1080p · 50fps". */
    fun quality(id: String): String? = sp.getString("q.$id", null)
    fun setQuality(id: String, q: String) { if (q == quality(id)) return; sp.edit().putString("q.$id", q).apply(); qualityVersion.value++ }
    val qualityVersion = mutableStateOf(0)
}
