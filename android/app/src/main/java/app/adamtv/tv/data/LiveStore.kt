package app.adamtv.tv.data

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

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
            DiskCache.read<CachedLive>(cacheKey)?.let { c -> categories.value = c.categories; channels.value = c.channels.distinctBy { it.id } }
        }
        val hadCache = channels.value.isNotEmpty()
        if (force || !hadCache || Prefs.refreshOnStart) {
            loading.value = channels.value.isEmpty()
            try {
                val (newCats, chans) = both({ api.liveCategories() }, { api.liveStreams() })
                // A server having trouble can answer with an error page or an empty list: keep what we have.
                if (chans.isEmpty() && channels.value.isNotEmpty()) throw XtreamException("The server sent an empty channel list.")
                val cats = newCats.ifEmpty { categories.value }
                error.value = null
                // Usually nothing changed since the last start: then don't redraw the guide or write the file again.
                val old = CachedLive(categories.value, channels.value)
                val new = CachedLive(cats, chans)
                if (withContext(Dispatchers.Default) { old != new }) {
                    categories.value = cats
                    channels.value = chans
                    DiskCache.write(cacheKey, new)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (channels.value.isEmpty()) error.value = e.message ?: "Couldn't load channels."
            } finally { loading.value = false }
        }
    }

    fun visibleCategories(): List<Category> = Prefs.visible("live", categories.value)
    fun isLocked(c: Category) = Prefs.isLocked("live:${c.id}", c.name)

    private fun blockedIds(): Set<String> =
        categories.value.filter { Prefs.isHidden("live:${it.id}") || isLocked(it) }.map { it.id }.toSet()

    private fun compact(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /** Names without spaces and punctuation, worked out once per playlist, on the first search. */
    private var compactNames: Pair<List<Channel>, Map<String, String>>? = null
    private fun compactNames(): Map<String, String> {
        val all = channels.value
        compactNames?.let { if (it.first === all) return it.second }
        return all.associate { it.id to compact(it.name) }.also { compactNames = all to it }
    }

    fun list(category: String, search: String): List<Channel> {
        val blocked = blockedIds()
        var l = when (category) {
            ALL -> if (blocked.isEmpty()) channels.value else channels.value.filter { it.categoryId !in blocked }
            FAV -> {
                // Favorites in a group behind the PIN stay behind it too.
                val locked = categories.value.filter { isLocked(it) }.map { it.id }.toSet()
                channels.value.filter { Library.isFavorite(it.id) && it.categoryId !in locked }
            }
            else -> channels.value.filter { it.categoryId == category }
        }
        val q = search.trim()
        if (q.isNotEmpty()) {
            // Also match with spaces and punctuation ignored, so "ESPN2" finds "ESPN 2".
            val cq = compact(q)
            val names = if (cq.isEmpty()) emptyMap() else compactNames()
            l = l.filter { it.name.contains(q, ignoreCase = true) || (cq.isNotEmpty() && names[it.id].orEmpty().contains(cq)) }
        }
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

    fun loadEpg(ch: Channel) {
        val cached = nowNext[ch.id]
        if (cached != null && (cached.isEmpty() || cached.first().end > System.currentTimeMillis())) return
        if (!epgInFlight.add(ch.id)) return
        scope.launch {
            // A failed download isn't kept, so the channel is asked again next time it's shown.
            try { nowNext[ch.id] = api.shortEpg(ch.id, 4, Prefs.epgShiftHours.toDouble()) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) {}
            finally { epgInFlight.remove(ch.id) }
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
    /** Last measured response time per channel in ms (-1 = no response), one state each for the same reason. */
    private val probeStates = java.util.concurrent.ConcurrentHashMap<String, androidx.compose.runtime.MutableState<Long?>>()
    fun probe(id: String): Long? = probeStates.getOrPut(id) { mutableStateOf(null) }.value
    private val schedInFlight = HashSet<String>()
    /** Goes up when the guide is thrown away, so the rows on screen load again instead of staying on "Loading…". */
    val epgVersion = androidx.compose.runtime.mutableIntStateOf(0)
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
            if (have.isNullOrEmpty() && start >= now - 3_600_000L) {
                list = schedSlots.withPermit { runCatching { api.shortEpg(ch.id, 12, shift) }.getOrNull() }
                currentCoroutineContext().ensureActive()
            }
            if (list.isNullOrEmpty() || !covers(list, start, end)) {
                val full = schedSlots.withPermit { runCatching { api.fullEpg(ch.id, shift) }.getOrNull() }
                currentCoroutineContext().ensureActive()
                // Only an answer counts: after a failed download the row tries again next time it's shown.
                if (full != null) fullTried.add(ch.id)
                if (!full.isNullOrEmpty()) list = full
            }
            scheduleState(ch.id).value = list ?: have ?: emptyList()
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
        epgVersion.intValue++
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
        probeStates.getOrPut(ch.id) { mutableStateOf(null) }.value = ms ?: -1
        probeDates[ch.id] = System.currentTimeMillis()
    }
}

/**
 * Runs two downloads side by side. In its own scope: started on the screen's scope, one failed
 * download (server down, no network) cancelled the whole screen, not just the download.
 */
suspend fun <A, B> both(a: suspend () -> A, b: suspend () -> B): Pair<A, B> = coroutineScope {
    val x = async { a() }
    val y = async { b() }
    x.await() to y.await()
}

/** Movies or series lists for one playlist. */
class VodStore<T : VodTitle>(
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
    private val lock = Mutex()

    suspend fun load(force: Boolean = false): Unit = lock.withLock {
        if (loaded && !force) return
        if (items.value.isEmpty()) read(cacheKey)?.let { categories.value = it.first; items.value = it.second }
        loading.value = items.value.isEmpty()
        try {
            val fetched = fetch()
            // As for channels: an empty answer never replaces a list that was fine.
            if (fetched.second.isEmpty() && items.value.isNotEmpty()) throw XtreamException("The server sent an empty list.")
            val new = fetched.first.ifEmpty { categories.value } to fetched.second
            val old = categories.value to items.value
            if (withContext(Dispatchers.Default) { old != new }) {
                categories.value = new.first; items.value = new.second
                write(cacheKey, new.first, new.second)
            }
            error.value = null
            loaded = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (items.value.isEmpty()) error.value = e.message ?: "Couldn't load."
        } finally { loading.value = false }
    }

    fun visibleCategories() = Prefs.visible(kind, categories.value)
    fun isLocked(c: Category) = Prefs.isLocked("$kind:${c.id}", c.name)
    fun blockedIds() = categories.value.filter { Prefs.isHidden("$kind:${it.id}") || isLocked(it) }.map { it.id }.toSet()

    // Trending rows, kept with what they were matched from (lists compared by identity, not deeply), so
    // rows matched in the background at start show the moment the tab opens.
    private class Rows<T>(val items: List<T>, val charts: Map<String, List<TmdbTitle>>, val blocked: Set<String>, val sig: String, val rows: List<Pair<String, List<T>>>)
    @Volatile private var rows: Rows<T>? = null
    @Volatile private var index: Triple<List<T>, Set<String>, TitleMatch.Index<T>>? = null
    private fun trendingSig() = "${Prefs.trendingRegion}|${Prefs.trendingServices.sorted()}"

    /** The Trending rows already matched for exactly this list, these charts and hidden groups. */
    fun trendingCached(charts: Map<String, List<TmdbTitle>>, blocked: Set<String>): List<Pair<String, List<T>>>? {
        val r = rows ?: return null
        return if (r.items === items.value && r.charts === charts && r.blocked == blocked && r.sig == trendingSig()) r.rows else null
    }

    /** The enabled charts matched against the playlist, off the main thread (title index reused). */
    suspend fun matchTrending(charts: Map<String, List<TmdbTitle>>, blocked: Set<String>): List<Pair<String, List<T>>> {
        trendingCached(charts, blocked)?.let { return it }
        val list = items.value
        val sig = trendingSig()
        val region = Prefs.trendingRegion
        val result = withContext(Dispatchers.Default) {
            val idx = index?.takeIf { it.first === list && it.second == blocked }?.third
                ?: TitleMatch.Index(list, blocked).also { index = Triple(list, blocked, it) }
            Trending.enabledLists().map { l -> Trending.listTitle(l, region) to idx.match(charts["$kind:$l"].orEmpty(), 40) }
        }
        rows = Rows(list, charts, blocked, sig, result)
        return result
    }

    /** Loads the list and today's charts and matches them, so the tab opens with its Trending rows. */
    suspend fun prefetchTrending() {
        if (!Prefs.showTrending || !Trending.hasKey()) return
        load()
        Trending.ensure(kind)
        if (items.value.isNotEmpty()) matchTrending(Trending.charts.value, blockedIds())
    }
}

fun movieStore(api: XtreamApi) = VodStore<Movie>(
    "vod-${api.credentials.username}-${api.credentials.server}", "vod",
    fetch = { both({ api.vodCategories() }, { api.vodStreams() }) },
    read = { k -> DiskCache.read<CachedMovies>(k)?.let { c -> c.categories to c.items.distinctBy { it.id } } },
    write = { k, c, i -> DiskCache.write(k, CachedMovies(c, i)) },
)

fun seriesStore(api: XtreamApi) = VodStore<Series>(
    "series-${api.credentials.username}-${api.credentials.server}", "series",
    fetch = { both({ api.seriesCategories() }, { api.series() }) },
    read = { k -> DiskCache.read<CachedSeries>(k)?.let { c -> c.categories to c.items.distinctBy { it.id } } },
    write = { k, c, i -> DiskCache.write(k, CachedSeries(c, i)) },
)

val sortOptions = listOf(
    "default" to "Default order", "added" to "Recently added", "yearNew" to "Year (newest)",
    "yearOld" to "Year (oldest)", "rating" to "Rating (highest)", "az" to "Name A–Z", "za" to "Name Z–A",
)

fun <T : VodTitle> sortTitles(l: List<T>, sort: String): List<T> = when (sort) {
    "added" -> l.sortedByDescending { it.updated }
    "yearNew" -> l.sortedWith(compareBy<T> { it.year == 0 }.thenByDescending { it.year })
    "yearOld" -> l.sortedWith(compareBy<T> { it.year == 0 }.thenBy { it.year })
    "rating" -> l.sortedByDescending { it.rating }
    "az" -> l.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    "za" -> l.sortedWith(compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.name })
    else -> l
}

/** One group (or every group but [blocked] ones when [category] is null), searched and sorted. */
fun <T : VodTitle> filterTitles(items: List<T>, category: String?, search: String, sort: String, blocked: Set<String>): List<T> {
    val q = search.trim()
    return sortTitles(items.filter {
        (if (category == null) it.categoryId !in blocked else it.categoryId == category) && (q.isEmpty() || it.name.contains(q, true))
    }, sort)
}
