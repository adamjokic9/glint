package app.adamtv.tv.data

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Live channels, categories, now/next, ping and quality for one playlist. */
class LiveStore(val api: XtreamApi, private val scope: CoroutineScope) {
    val categories = mutableStateOf<List<Category>>(emptyList())
    val channels = mutableStateOf<List<Channel>>(emptyList())
    val loading = mutableStateOf(false)
    val error = mutableStateOf<String?>(null)
    val current = mutableStateOf<Channel?>(null)
    /** Set by Sports > Find channel; the Live TV Guide shows the matching channels. */
    val pendingSearch = mutableStateOf<String?>(null)
    val nowNext = mutableStateMapOf<String, List<Programme>>()

    val serverPing = mutableStateOf<Long?>(null)
    val probes = mutableStateMapOf<String, Long>() // channel id -> ms (-1 = no response)
    val scanning = mutableStateOf(false)
    val scanProgress = mutableStateOf(0f)
    var maxConnections = 1

    private var previous: Channel? = null
    private val epgInFlight = HashSet<String>()
    private val probeDates = HashMap<String, Long>()
    private var focusJob: Job? = null
    private var scanJob: Job? = null

    companion object {
        const val ALL = "__all"
        const val FAV = "__fav"
    }

    private val cacheKey get() = "live-${api.credentials.username}-${api.credentials.server}"

    suspend fun load(force: Boolean = false) {
        if (channels.value.isEmpty()) {
            DiskCache.read<CachedLive>(cacheKey)?.let { categories.value = it.categories; channels.value = it.channels }
        }
        val hadCache = channels.value.isNotEmpty()
        if (force || !hadCache || Prefs.refreshOnStart) {
            loading.value = channels.value.isEmpty()
            try {
                val c = scope.async { api.liveCategories() }
                val s = scope.async { api.liveStreams() }
                val (cats, chans) = c.await() to s.await()
                categories.value = cats
                channels.value = chans
                error.value = null
                DiskCache.write(cacheKey, CachedLive(cats, chans))
            } catch (e: Exception) {
                if (channels.value.isEmpty()) error.value = e.message ?: "Couldn't load channels."
            }
            loading.value = false
        }
    }

    fun visibleCategories(): List<Category> = Prefs.visible("live", categories.value)
    fun isLocked(c: Category) = Prefs.isLocked("live:${c.id}", c.name)

    private fun blockedIds(): Set<String> =
        categories.value.filter { Prefs.isHidden("live:${it.id}") || isLocked(it) }.map { it.id }.toSet()

    private fun compact(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    fun list(category: String, search: String): List<Channel> {
        val blocked = blockedIds()
        var l = when (category) {
            ALL -> if (blocked.isEmpty()) channels.value else channels.value.filter { it.categoryId !in blocked }
            FAV -> channels.value.filter { Library.isFavorite(it.id) }
            else -> channels.value.filter { it.categoryId == category }
        }
        val q = search.trim()
        if (q.isNotEmpty()) {
            // Also match with spaces and punctuation ignored, so "ESPN2" finds "ESPN 2".
            val cq = compact(q)
            l = l.filter { it.name.contains(q, ignoreCase = true) || (cq.isNotEmpty() && compact(it.name).contains(cq)) }
        }
        // Some panels list the same stream twice; lists need unique ids.
        l = l.distinctBy { it.id }
        return when (Prefs.channelSort) {
            "name" -> l.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            "number" -> l.sortedBy { it.num.toIntOrNull() ?: Int.MAX_VALUE }
            else -> l
        }
    }

    fun play(ch: Channel) {
        if (ch.id == current.value?.id) return
        Prefs.lastChannel = ch.id
        previous = current.value
        current.value = ch
        loadEpg(ch)
        Library.record(HistoryItem("live", ch.id, "ts", ch.name, "", ch.logo))
    }

    fun step(delta: Int, list: List<Channel>) {
        if (list.isEmpty()) return
        val idx = list.indexOfFirst { it.id == current.value?.id }.let { if (it < 0) -delta else it }
        play(list[(idx + delta + list.size * 2) % list.size])
    }

    fun lastChannel() { previous?.let { play(it) } }
    fun stop() { current.value = null }

    fun autoplayChannel(): Channel? =
        if (Prefs.autoplayLast) channels.value.firstOrNull { it.id == Prefs.lastChannel } else null

    fun resetEpg() = refreshEpg()

    fun loadEpg(ch: Channel) {
        val cached = nowNext[ch.id]
        if (cached != null && (cached.isEmpty() || cached.first().end > System.currentTimeMillis())) return
        if (!epgInFlight.add(ch.id)) return
        scope.launch {
            val l = try { api.shortEpg(ch.id, 4, Prefs.epgShiftHours.toDouble()) } catch (e: Exception) { emptyList() }
            nowNext[ch.id] = l
            epgInFlight.remove(ch.id)
        }
    }

    /**
     * Schedules for the guide grid, loaded as rows come into view. One state per channel: a guide
     * row reads only its own, so a schedule arriving redraws that row alone. (With one shared map,
     * every schedule that arrived while scrolling redrew every visible row.)
     */
    private val scheduleStates = java.util.concurrent.ConcurrentHashMap<String, androidx.compose.runtime.MutableState<List<Programme>?>>()
    private fun scheduleState(id: String) = scheduleStates.getOrPut(id) { mutableStateOf(null) }
    fun schedule(id: String): List<Programme>? = scheduleState(id).value
    /** Last measured response time per channel, one state each for the same reason. */
    private val probeStates = java.util.concurrent.ConcurrentHashMap<String, androidx.compose.runtime.MutableState<Long?>>()
    fun probe(id: String): Long? = probeStates.getOrPut(id) { mutableStateOf(null) }.value
    private val schedInFlight = HashSet<String>()
    /** Channels whose full schedule has been asked for (so it isn't asked for again). */
    private val fullTried = HashSet<String>()
    /** At most 6 guide downloads at once, so scrolling a long guide doesn't flood the Fire TV. */
    private val schedSlots = Semaphore(6)

    /**
     * Loads what a guide row needs to show [start]..[end]. Runs in the row's own coroutine, so a row
     * that scrolls away stops waiting and its slot goes to the rows on screen.
     *
     * The guide usually shows "now", which the short guide (next 12 programmes, a few KB) covers.
     * The full schedule (often a week of programmes, 50–200 KB per channel) was fetched and parsed
     * for every row before, which made rows slow to fill in and kept the Fire TV busy while scrolling.
     * It's only fetched now when you move the guide past what the short one covers.
     */
    suspend fun loadSchedule(ch: Channel, start: Long, end: Long) {
        val have = scheduleStates[ch.id]?.value
        if (have != null && (covers(have, start, end) || ch.id in fullTried)) return
        if (!schedInFlight.add(ch.id)) return
        try {
            val shift = Prefs.epgShiftHours.toDouble()
            val now = System.currentTimeMillis()
            var list: List<Programme>? = null
            if (have == null && start >= now - 3_600_000L) {
                list = schedSlots.withPermit { runCatching { api.shortEpg(ch.id, 12, shift) }.getOrNull() }
                currentCoroutineContext().ensureActive()
            }
            if (list.isNullOrEmpty() || !covers(list, start, end)) {
                val full = schedSlots.withPermit { runCatching { api.fullEpg(ch.id, shift) }.getOrNull() }
                currentCoroutineContext().ensureActive()
                fullTried.add(ch.id)
                if (!full.isNullOrEmpty()) list = full
            }
            scheduleState(ch.id).value = list ?: emptyList()
        } finally { schedInFlight.remove(ch.id) }
    }

    /** True when [l] has programmes from [start] (or now, whichever is later) through [end]. */
    private fun covers(l: List<Programme>, start: Long, end: Long): Boolean {
        if (l.isEmpty()) return false
        val from = maxOf(start, System.currentTimeMillis())
        return l.first().start <= from && l.last().end >= end
    }

    /** Throws away guide data so it's fetched fresh (automatic EPG update, time shift change). */
    fun refreshEpg() {
        nowNext.clear(); fullTried.clear()
        scheduleStates.values.forEach { it.value = null }
        current.value?.let { loadEpg(it) }
    }

    suspend fun guide(ch: Channel): List<Programme> {
        val shift = Prefs.epgShiftHours.toDouble()
        val full = try { api.fullEpg(ch.id, shift) } catch (e: Exception) { emptyList() }
        if (full.isNotEmpty()) return full
        return try { api.shortEpg(ch.id, 20, shift) } catch (e: Exception) { emptyList() }
    }

    // Ping and probes

    /** Probing opens a second connection. Skip it when the account allows one and something is playing. */
    val canProbe get() = current.value == null || maxConnections > 1

    fun refreshPing() { scope.launch { serverPing.value = api.ping() } }

    /** Focusing a channel measures its response time after a short pause. */
    fun focusProbe(ch: Channel) {
        focusJob?.cancel()
        if (scanning.value || !canProbe || isFresh(ch.id)) return
        focusJob = scope.launch {
            delay(600)
            probe(ch)
        }
    }

    fun scan(list: List<Channel>) {
        if (!canProbe) return
        scanJob?.cancel()
        val targets = list.take(60)
        scanning.value = true; scanProgress.value = 0f
        scanJob = scope.launch {
            for ((i, ch) in targets.withIndex()) {
                if (!isActive || !canProbe) break
                probe(ch)
                scanProgress.value = (i + 1f) / targets.size
            }
            scanning.value = false
        }
    }

    fun stopScan() { scanJob?.cancel(); scanning.value = false }

    private fun isFresh(id: String) = (probeDates[id] ?: 0L) > System.currentTimeMillis() - 120_000

    private suspend fun probe(ch: Channel) {
        val ms = api.probe(ch)
        probes[ch.id] = ms ?: -1
        probeStates.getOrPut(ch.id) { mutableStateOf(null) }.value = ms ?: -1
        probeDates[ch.id] = System.currentTimeMillis()
    }
}

/** Movies or series lists for one playlist. */
class VodStore<T>(
    private val cacheKey: String,
    val kind: String,                         // vod | series
    private val fetch: suspend () -> Pair<List<Category>, List<T>>,
    private val read: suspend (String) -> Pair<List<Category>, List<T>>?,
    private val write: suspend (String, List<Category>, List<T>) -> Unit,
) {
    val categories = mutableStateOf<List<Category>>(emptyList())
    val items = mutableStateOf<List<T>>(emptyList())
    val loading = mutableStateOf(false)
    val error = mutableStateOf<String?>(null)
    private var loaded = false

    suspend fun load(force: Boolean = false) {
        if (loaded && !force) return
        if (items.value.isEmpty()) read(cacheKey)?.let { categories.value = it.first; items.value = it.second }
        loading.value = items.value.isEmpty()
        try {
            val (c, i) = fetch()
            categories.value = c; items.value = i
            write(cacheKey, c, i)
            error.value = null
            loaded = true
        } catch (e: Exception) {
            if (items.value.isEmpty()) error.value = e.message ?: "Couldn't load."
        }
        loading.value = false
    }

    fun visibleCategories() = Prefs.visible(kind, categories.value)
    fun isLocked(c: Category) = Prefs.isLocked("$kind:${c.id}", c.name)
    fun blockedIds() = categories.value.filter { Prefs.isHidden("$kind:${it.id}") || isLocked(it) }.map { it.id }.toSet()
}

fun movieStore(api: XtreamApi, scope: CoroutineScope) = VodStore<Movie>(
    "vod-${api.credentials.username}-${api.credentials.server}", "vod",
    fetch = {
        val c = scope.async { api.vodCategories() }; val i = scope.async { api.vodStreams() }
        c.await() to i.await()
    },
    read = { k -> DiskCache.read<CachedMovies>(k)?.let { it.categories to it.items } },
    write = { k, c, i -> DiskCache.write(k, CachedMovies(c, i)) },
)

fun seriesStore(api: XtreamApi, scope: CoroutineScope) = VodStore<Series>(
    "series-${api.credentials.username}-${api.credentials.server}", "series",
    fetch = {
        val c = scope.async { api.seriesCategories() }; val i = scope.async { api.series() }
        c.await() to i.await()
    },
    read = { k -> DiskCache.read<CachedSeries>(k)?.let { it.categories to it.items } },
    write = { k, c, i -> DiskCache.write(k, CachedSeries(c, i)) },
)

val sortOptions = listOf(
    "default" to "Default order", "added" to "Recently added", "yearNew" to "Year (newest)",
    "yearOld" to "Year (oldest)", "rating" to "Rating (highest)", "az" to "Name A–Z", "za" to "Name Z–A",
)

fun sortMovies(l: List<Movie>, sort: String): List<Movie> = when (sort) {
    "added" -> l.sortedByDescending { it.added }
    "yearNew" -> l.sortedWith(compareBy<Movie> { it.year == 0 }.thenByDescending { it.year })
    "yearOld" -> l.sortedWith(compareBy<Movie> { it.year == 0 }.thenBy { it.year })
    "rating" -> l.sortedByDescending { it.rating }
    "az" -> l.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    "za" -> l.sortedWith(compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.name })
    else -> l
}

fun sortSeries(l: List<Series>, sort: String): List<Series> = when (sort) {
    "added" -> l.sortedByDescending { it.lastModified }
    "yearNew" -> l.sortedWith(compareBy<Series> { it.year == 0 }.thenByDescending { it.year })
    "yearOld" -> l.sortedWith(compareBy<Series> { it.year == 0 }.thenBy { it.year })
    "rating" -> l.sortedByDescending { it.rating }
    "az" -> l.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    "za" -> l.sortedWith(compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.name })
    else -> l
}
