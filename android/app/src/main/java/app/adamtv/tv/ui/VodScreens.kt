package app.adamtv.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.produceState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.adamtv.tv.data.Category
import app.adamtv.tv.data.Episode
import app.adamtv.tv.data.HistoryItem
import app.adamtv.tv.data.Library
import app.adamtv.tv.data.Movie
import app.adamtv.tv.data.MovieInfo
import app.adamtv.tv.data.Prefs
import app.adamtv.tv.data.Series
import app.adamtv.tv.data.SeriesInfo
import app.adamtv.tv.data.TitleMatch
import app.adamtv.tv.data.Trailers
import app.adamtv.tv.data.Trending
import app.adamtv.tv.data.VodStore
import app.adamtv.tv.data.VodTitle
import app.adamtv.tv.data.XtreamApi
import app.adamtv.tv.data.filterTitles
import app.adamtv.tv.data.sortOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val ALL = "__all"

/** Starts playback of a movie or episode (records history, asks about resume upstream). */
typealias PlayVod = (HistoryItem, url: String, startMs: Long) -> Unit

fun metaLine(year: Int, rating: Double): String = listOfNotNull(
    year.takeIf { it > 0 }?.toString(),
    rating.takeIf { it > 0 }?.let { "★ %.1f".format(it) },
).joinToString(" · ")

@Composable
private fun <T : VodTitle> VodBrowser(
    store: VodStore<T>,
    kindLabel: String,
    sort: String,
    onSort: (String) -> Unit,
    /** Null while the rows are still being worked out (shows "Loading…", not "none in your playlist"). */
    trending: List<Pair<String, List<T>>>? = emptyList(),
    /** What the preview at the top shows for a title. */
    preview: (T) -> PreviewTitle,
    poster: @Composable (T, rank: Int) -> Unit,
) {
    var category by rememberSaveable { mutableStateOf(ALL) }
    var search by rememberSaveable { mutableStateOf("") }
    var unlock by remember { mutableStateOf<Category?>(null) }
    var picking by remember { mutableStateOf(false) }
    val items by store.items
    val blocked = remember(store.categories.value, Prefs.hiddenCategories, Prefs.lockedCategories, Prefs.unlocked.value) { store.blockedIds() }
    // Worked out in the background: searching and sorting tens of thousands of titles between two
    // key presses froze the remote. The previous list stays up meanwhile; null = not worked out yet.
    val filtered by produceState<List<T>?>(null, items, category, search, sort, blocked) {
        value = withContext(Dispatchers.Default) {
            filterTitles(items, category.takeIf { it != ALL && search.isBlank() }, search, sort, blocked)
        }
    }
    val list = filtered.orEmpty()
    LaunchedEffect(Unit) { store.load() }
    val gridState = rememberLazyGridState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val firstFr = remember { FocusRequester() }
    var jump by remember { mutableStateOf(0) }
    // The poster the cursor rests on, and whether the cursor is in the grid at all (trailers stop when it leaves).
    var focused by remember { mutableStateOf<T?>(null) }
    var inGrid by remember { mutableStateOf(false) }
    // Which poster that is ("row:id", the same title can be in a chart row and in the grid). It outlives
    // opening a title, so coming back from its page lands on the poster you opened.
    var spot by rememberSaveable { mutableStateOf("") }
    val returnTo = remember { spot }
    val returnFr = remember { FocusRequester() }
    val track: @Composable (T, String, @Composable () -> Unit) -> Unit = { item, row, content ->
        val here = "$row:${item.id}"
        Box((if (here == returnTo) Modifier.focusRequester(returnFr) else Modifier)
            .onFocusChanged { if (it.hasFocus) { focused = item; spot = here } }) { content() }
    }
    LaunchedEffect(filtered != null) {
        if (returnTo.isNotEmpty() && filtered != null) { kotlinx.coroutines.delay(80); runCatching { returnFr.requestFocus() } }
    }
    LaunchedEffect(jump) {
        if (jump > 0) { kotlinx.coroutines.delay(120); runCatching { gridState.scrollToItem(0) }; kotlinx.coroutines.delay(80); runCatching { firstFr.requestFocus() } }
    }

    Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        CategorySidebar("Groups", store.visibleCategories(), category, ALL, null, null,
            isLocked = store::isLocked, onSelect = { category = it; jump++ }, onUnlock = { unlock = it },
            onMove = { id, d -> Prefs.moveCategory(store.kind, store.categories.value, id, d) },
            onPreview = { category = it; scope.launch { runCatching { gridState.scrollToItem(0) } } },
            onRight = {
                val firstVisible = gridState.firstVisibleItemIndex == 0
                if (!firstVisible) scope.launch { gridState.scrollToItem(0); kotlinx.coroutines.delay(60); runCatching { firstFr.requestFocus() } }
                firstVisible && runCatching { firstFr.requestFocus() }.isSuccess || !firstVisible
            })
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TvTextField(search, { search = it }, "Search $kindLabel", Modifier.weight(1f), leading = true)
                SpacerW(10.dp)
                Pill(sortOptions.first { it.first == sort }.second, { picking = true }, icon = Icons.AutoMirrored.Filled.Sort)
            }
            SpacerH(12.dp)
            val showPreview = Prefs.trailerPreviews && Trending.hasKey() && !store.loading.value && list.isNotEmpty()
            if (showPreview) {
                val f = focused ?: trending.orEmpty().firstOrNull { it.second.isNotEmpty() }?.second?.firstOrNull() ?: list.firstOrNull()
                PreviewHero(f?.let(preview), active = inGrid && focused != null)
                SpacerH(10.dp)
            }
            Box(Modifier.weight(1f).onFocusChanged { inGrid = it.hasFocus }) { when {
                store.loading.value || filtered == null -> Centered("Loading $kindLabel…")
                store.error.value != null -> Centered(store.error.value!!)
                list.isEmpty() -> Centered("Nothing here")
                else -> LazyVerticalGrid(
                    GridCells.Adaptive(POSTER_W), state = gridState,
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(4.dp),
                ) {
                    // "Trending in Canada" on top of the full list (All, no search).
                    val rows = trending.orEmpty().filter { it.second.isNotEmpty() }
                    val showRows = category == ALL && search.isBlank() && Prefs.showTrending
                    val rowFocus = showRows && rows.isNotEmpty()
                    if (showRows && rows.isEmpty()) item(key = "__trending", span = { GridItemSpan(maxLineSpan) }) {
                        TrendingRow(Trending.listTitle("top"), emptyList<T>(), null, { _, _ -> }, loading = trending == null)
                    }
                    if (rowFocus) rows.forEachIndexed { i, (title, row) ->
                        item(key = "__trending$i", span = { GridItemSpan(maxLineSpan) }) {
                            TrendingRow(title, row, if (i == 0) firstFr else null, poster = { item, rank -> track(item, "$i") { poster(item, rank) } })
                        }
                    }
                    if (showRows) item(key = "__all", span = { GridItemSpan(maxLineSpan) }) {
                        T("All $kindLabel", Modifier.padding(top = 4.dp), size = 15.sp, weight = FontWeight.SemiBold, color = C.label)
                    }
                    items(list, key = { it.id }) { item ->
                        Box(if (!rowFocus && item.id == list.first().id) Modifier.focusRequester(firstFr) else Modifier) { track(item, "all") { poster(item, 0) } }
                    }
                }
            } }
        }
    }
    if (picking) ChoiceDialog("Sort by", sortOptions, sort, onSort) { picking = false }
    unlock?.let { c ->
        PinDialog("Enter PIN to open ${c.name}") { pin ->
            if (pin != null && Prefs.checkPin(pin)) { Prefs.unlocked.value = true; category = c.id; jump++ }
            unlock = null
        }
    }
}

@Composable
private fun <T : VodTitle> TrendingRow(title: String, items: List<T>, firstFr: FocusRequester?, poster: @Composable (T, Int) -> Unit, loading: Boolean = false) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Bottom) {
            T(title, size = 18.sp, weight = FontWeight.Bold)
            SpacerW(10.dp)
            T(if (items.isEmpty()) "" else "${items.size} you can watch", size = 12.sp, color = C.dim)
        }
        SpacerH(8.dp)
        if (items.isEmpty()) {
            T(if (loading && Trending.hasKey()) "Loading what's popular in ${Trending.regionName()}…" else Trending.emptyMessage(), Modifier.fillMaxWidth().card(radius = 12.dp).padding(14.dp), size = 13.sp, color = C.dim, maxLines = 2)
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)) {
                itemsIndexed(items, key = { _, it -> "t-" + it.id }) { i, item ->
                    Box(Modifier.width(POSTER_W).then(if (i == 0 && firstFr != null) Modifier.focusRequester(firstFr) else Modifier)) { poster(item, i + 1) }
                }
            }
        }
    }
}

/** Poster width on TV: five to six across next to the groups list. */
private val POSTER_W = 108.dp

/**
 * The Trending rows (title + the provider's titles on that TMDB chart today, in chart order).
 * Hidden and locked groups are left out.
 */
@Composable
private fun <T : VodTitle> rememberTrending(store: VodStore<T>): List<Pair<String, List<T>>>? {
    val kind = store.kind
    val items by store.items
    val charts by Trending.charts
    val on = Prefs.showTrending
    val key = Trending.apiKey()
    val region = Prefs.trendingRegion
    val services = Prefs.trendingServices
    val blocked = remember(store.categories.value, Prefs.hiddenCategories, Prefs.lockedCategories, Prefs.unlocked.value) { store.blockedIds() }
    LaunchedEffect(on, key, region, services) { if (on && key.isNotBlank()) Trending.ensure(kind) }
    val index by produceState<TitleMatch.Index<T>?>(null, items, blocked, on) {
        value = if (!on || items.isEmpty()) null else withContext(Dispatchers.Default) { TitleMatch.Index(items, blocked) }
    }
    return produceState<List<Pair<String, List<T>>>?>(null, index, charts, on, services) {
        // Still loading (playlist or today's chart not here yet): keep saying so instead of
        // flashing "none of today's popular titles are in your playlist".
        val ready = index
        val waiting = on && Trending.hasKey() &&
            (ready == null || Trending.enabledLists().none { !charts["$kind:$it"].isNullOrEmpty() }) &&
            !Trending.status.value.let { it.isNotEmpty() && !it.startsWith("Updated") }
        if (waiting) { value = null; return@produceState }
        value = if (!on || ready == null) emptyList() else withContext(Dispatchers.Default) {
            Trending.enabledLists().map { list -> Trending.listTitle(list, region) to ready.match(charts["$kind:$list"].orEmpty(), 40) }
        }
    }.value
}

@Composable
private fun Poster(title: String, image: String, meta: String, progress: Float, rank: Int = 0, onClick: () -> Unit) {
    Focusable(onClick, Modifier.fillMaxWidth(), radius = 14.dp, focusScale = 1.06f) { f ->
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp)).background(C.surfaceHigh)) {
                T(title, Modifier.align(Alignment.Center).padding(8.dp), size = 12.sp, color = C.dim, maxLines = 3)
                RemoteImage(image, Modifier.fillMaxSize(), ContentScale.Crop, sizePx = 300)
                if (progress > 0f) GradientBar(progress, Modifier.align(Alignment.BottomCenter).padding(6.dp), height = 3.dp)
                if (rank > 0) T("$rank", Modifier.align(Alignment.TopStart).padding(6.dp).clip(RoundedCornerShape(8.dp))
                    .background(C.gradient).padding(horizontal = 7.dp, vertical = 1.dp), size = 13.sp, weight = FontWeight.Bold, color = Color.White)
            }
            Column(Modifier.padding(horizontal = 6.dp, vertical = 6.dp)) {
                T(title, size = 13.sp, weight = FontWeight.SemiBold, color = if (f) C.text else C.text.copy(alpha = 0.85f))
                if (meta.isNotEmpty()) T(meta, size = 11.sp, color = C.dim)
            }
        }
    }
}

/** One title as the browse preview needs it. */
data class PreviewTitle(
    val kind: String, val id: String, val tmdb: String, val name: String, val year: Int,
    val meta: String, val poster: String, val plot: String = "",
)

/**
 * Netflix-style preview above the grid: the title the cursor rests on, with its TMDB backdrop, and
 * after about 1.5 s on the same poster its trailer, muted unless Settings says otherwise. Moving the
 * cursor stops it at once; a quick scroll never starts one (nothing is fetched until it settles).
 */
@Composable
private fun PreviewHero(t: PreviewTitle?, active: Boolean) {
    val id = t?.let { it.kind + ":" + it.id }
    var info by remember(id) { mutableStateOf(t?.let { Trailers.cached(it.kind, it.id) }) }
    var videos by remember { mutableStateOf<List<String>?>(null) }
    var playing by remember { mutableStateOf(false) }
    LaunchedEffect(id, active) {
        videos = null; playing = false
        if (t == null) return@LaunchedEffect
        val t0 = System.currentTimeMillis()
        kotlinx.coroutines.delay(300)
        info = Trailers.lookup(t.kind, t.id, t.tmdb, t.name, t.year)
        if (!active) return@LaunchedEffect
        kotlinx.coroutines.delay((1500 - (System.currentTimeMillis() - t0)).coerceAtLeast(0))
        videos = info?.youtube?.takeIf { it.isNotEmpty() }
    }
    val videoAlpha by androidx.compose.animation.core.animateFloatAsState(if (playing && videos != null) 1f else 0f, label = "trailer")
    Box(Modifier.fillMaxWidth().height(HERO_H).clip(RoundedCornerShape(14.dp)).background(C.bg)) {
        // Right: the picture (backdrop, then the trailer once frames are showing).
        Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().aspectRatio(16f / 9f)) {
            TrailerSurface(videos, muted = !Prefs.trailerSound, Modifier.fillMaxSize()) { playing = it }
            val still = info?.backdrop.orEmpty()
            if (videoAlpha < 1f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - videoAlpha }.background(C.bg)) {
                if (still.isNotBlank()) RemoteImage(still, Modifier.fillMaxSize(), ContentScale.Crop, sizePx = 780)
                else if (t != null && t.poster.isNotBlank()) RemoteImage(t.poster, Modifier.align(Alignment.CenterEnd).fillMaxHeight().aspectRatio(2f / 3f), ContentScale.Crop, sizePx = 300)
            }
            // Fade the picture's left edge into the panel so the text stays readable.
            Box(Modifier.fillMaxHeight().width(120.dp).background(Brush.horizontalGradient(listOf(C.bg, Color.Transparent))))
        }
        if (t != null) Column(Modifier.fillMaxHeight().fillMaxWidth(0.55f).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.Center) {
            T(t.name, size = 20.sp, weight = FontWeight.Bold, maxLines = 2)
            if (t.meta.isNotEmpty()) { SpacerH(2.dp); T(t.meta, size = 12.sp, color = C.label) }
            SpacerH(6.dp)
            T(info?.overview.orEmpty().ifBlank { t.plot }, size = 12.sp, color = C.text.copy(alpha = 0.8f), maxLines = 4)
            if (playing && videos != null && !Prefs.trailerSound) { SpacerH(6.dp); T("Trailer · muted", size = 10.sp, color = C.dim) }
        }
    }
}

private val HERO_H = 160.dp

// MARK: Movies

@Composable
fun MoviesScreen(api: XtreamApi, store: VodStore<Movie>, play: PlayVod) {
    var open by remember { mutableStateOf<Movie?>(null) }
    val trending = rememberTrending(store)
    val watched by remember {
        derivedStateOf { Library.history.filter { it.kind == "movie" && it.inProgress }.associate { it.streamId to it.progress } }
    }
    // Keeps the group, search and place in the list while a title's page is open.
    val saved = rememberSaveableStateHolder()
    open?.let { m -> MovieDetail(api, m, play) { open = null }; return }
    saved.SaveableStateProvider("browse") {
        VodBrowser(
            store, "movies", Prefs.movieSort, { Prefs.movieSort = it },
            trending = trending,
            preview = { PreviewTitle("vod", it.id, it.tmdb, it.name, it.year, metaLine(it.year, it.rating), it.poster) },
        ) { m, rank -> Poster(m.name, m.poster, metaLine(m.year, m.rating), watched[m.id] ?: 0f, rank) { open = m } }
    }
}

@Composable
private fun MovieDetail(api: XtreamApi, m: Movie, play: PlayVod, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    var info by remember { mutableStateOf<MovieInfo?>(null) }
    LaunchedEffect(m.id) { info = runCatching { api.movieInfo(m.id) }.getOrNull() }
    val key = "movie.${m.id}"
    val resume = Library.resumePosition(key)
    val item = HistoryItem("movie", m.id, m.container, m.name, metaLine(m.year, m.rating), m.poster)
    val fr = remember { FocusRequester() }
    Box(Modifier.fillMaxSize()) {
        info?.backdrop?.takeIf { it.isNotBlank() }?.let {
            RemoteImage(it, Modifier.fillMaxSize(), ContentScale.Crop, sizePx = 1280)
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(C.bg, C.bg.copy(alpha = 0.85f), C.bg.copy(alpha = 0.4f)))))
        }
        Row(Modifier.fillMaxSize().padding(40.dp)) {
            RemoteImage(m.poster, Modifier.width(220.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(16.dp)), ContentScale.Crop, sizePx = 440)
            SpacerW(32.dp)
            Column(Modifier.weight(1f)) {
                T(m.name, size = 28.sp, weight = FontWeight.Bold, maxLines = 2)
                SpacerH(6.dp)
                val i = info
                T(listOf(metaLine(m.year, m.rating), i?.genre.orEmpty(), i?.duration.orEmpty()).filter { it.isNotBlank() }.joinToString("  ·  "), size = 14.sp, color = C.label)
                SpacerH(14.dp)
                T(i?.plot.orEmpty().ifBlank { if (i == null) "Loading details…" else "" }, size = 15.sp, color = C.text.copy(alpha = 0.85f), maxLines = 6)
                if (!i?.cast.isNullOrBlank()) { SpacerH(10.dp); T("Cast: ${i!!.cast}", size = 13.sp, color = C.dim, maxLines = 2) }
                if (!i?.director.isNullOrBlank()) T("Director: ${i!!.director}", size = 13.sp, color = C.dim)
                SpacerH(24.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (resume > 0) {
                        Pill("Resume from ${clock(resume)}", { play(item, api.movieUrl(m), resume) }, Modifier.focusRequester(fr), icon = Icons.Filled.PlayArrow, primary = true)
                        Pill("Play from start", { play(item, api.movieUrl(m), 0) }, icon = Icons.Filled.Replay)
                    } else {
                        Pill("Play", { play(item, api.movieUrl(m), 0) }, Modifier.focusRequester(fr), icon = Icons.Filled.PlayArrow, primary = true)
                    }
                }
            }
        }
    }
    // On open, and again when the player closes: focus Play/Resume (it went to the side menu).
    val closed = Library.playerClosed.intValue
    LaunchedEffect(closed) { kotlinx.coroutines.delay(if (closed > 0) 150 else 0); runCatching { fr.requestFocus() } }
}

// MARK: Series

@Composable
fun SeriesScreen(api: XtreamApi, store: VodStore<Series>, play: PlayVod, openId: String?, onOpened: () -> Unit) {
    var open by remember { mutableStateOf<Series?>(null) }
    LaunchedEffect(openId, store.items.value) {
        if (openId != null) store.items.value.firstOrNull { it.id == openId }?.let { open = it; onOpened() }
    }
    val trending = rememberTrending(store)
    val saved = rememberSaveableStateHolder()
    open?.let { s -> SeriesDetail(api, s, play) { open = null }; return }
    saved.SaveableStateProvider("browse") {
        VodBrowser(
            store, "series", Prefs.seriesSort, { Prefs.seriesSort = it },
            trending = trending,
            preview = { PreviewTitle("series", it.id, it.tmdb, it.name, it.year, metaLine(it.year, it.rating), it.cover, it.plot) },
        ) { s, rank -> Poster(s.name, s.cover, metaLine(s.year, s.rating), 0f, rank) { open = s } }
    }
}

@Composable
private fun SeriesDetail(api: XtreamApi, s: Series, play: PlayVod, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    var info by remember { mutableStateOf<SeriesInfo?>(null) }
    var failed by remember { mutableStateOf(false) }
    var season by remember { mutableStateOf<Int?>(null) }
    var picking by remember { mutableStateOf(false) }
    LaunchedEffect(s.id) {
        info = runCatching { api.seriesInfo(s.id) }.getOrNull()
        failed = info == null
        val seasons = info?.seasons?.keys?.sorted().orEmpty()
        // Open on the season of the last watched episode, else the first.
        val last = Library.history.firstOrNull { it.seriesId == s.id }
        season = seasons.firstOrNull { sn -> info!!.seasons[sn]!!.any { it.id == last?.streamId } } ?: seasons.firstOrNull()
    }
    val fr = remember { FocusRequester() }
    Box(Modifier.fillMaxSize()) {
        Backdrop(info?.backdrop.orEmpty(), s.cover, Modifier.fillMaxWidth().height(300.dp))
        Column(Modifier.fillMaxSize().padding(start = 28.dp, end = 28.dp, top = 12.dp)) {
            // Title, details and plot over the backdrop.
            Column(Modifier.width(460.dp)) {
                T(s.name, size = 30.sp, weight = FontWeight.Bold, maxLines = 2)
                SpacerH(4.dp)
                val seasonsCount = info?.seasons?.size ?: 0
                T(listOf(metaLine(s.year, s.rating), info?.genre.orEmpty(), if (seasonsCount > 0) "$seasonsCount season${if (seasonsCount == 1) "" else "s"}" else "")
                    .filter { it.isNotBlank() }.joinToString("  ·  "), size = 13.sp, color = C.text.copy(alpha = 0.75f), maxLines = 1)
                SpacerH(6.dp)
                T(info?.plot?.ifBlank { s.plot } ?: s.plot, size = 12.sp, color = C.text.copy(alpha = 0.7f), maxLines = 3)
            }
            SpacerH(12.dp)
            val i = info
            when {
                failed -> Centered("Couldn't load episodes.")
                i == null -> Centered("Loading episodes…")
                i.seasons.isEmpty() -> Centered("No episodes")
                else -> {
                    val seasons = i.seasons.keys.sorted()
                    val all = seasons.flatMap { i.seasons[it].orEmpty() }
                    // Resume the last started episode, else the one after the last watched, else the first.
                    val last = Library.history.firstOrNull { it.seriesId == s.id }
                    val li = all.indexOfFirst { it.id == last?.streamId }
                    val nextEp = when {
                        li < 0 -> all.firstOrNull()
                        last!!.inProgress -> all[li]
                        else -> all[(li + 1).coerceAtMost(all.size - 1)]
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        nextEp?.let { e ->
                            val resumeAt = Library.resumePosition("ep.${e.id}")
                            val item = HistoryItem("episode", e.id, e.container, "${s.name} · S${e.season}E${e.episodeNum}", e.shortTitle, s.cover, seriesId = s.id)
                            Pill("${if (resumeAt > 0) "Resume" else "Play"} S${e.season} E${e.episodeNum}", { play(item, api.episodeUrl(e), resumeAt) },
                                Modifier.focusRequester(fr), icon = Icons.Filled.PlayArrow, primary = true)
                        }
                        Pill("Season ${season ?: seasons.first()}  (${seasons.size} seasons)", { picking = true }, icon = Icons.Filled.ArrowDropDown)
                    }
                    SpacerH(12.dp)
                    val eps = i.seasons[season].orEmpty().distinctBy { it.id }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                        items(eps, key = { it.id }) { e -> EpisodeRow(api, s, e, play) }
                    }
                    if (picking) ChoiceDialog("Season", seasons.map { it.toString() to "Season $it  ·  ${i.seasons[it]!!.size} episodes" },
                        season?.toString(), { season = it.toInt() }) { picking = false }
                    val closed = Library.playerClosed.intValue
                    LaunchedEffect(closed) { kotlinx.coroutines.delay(if (closed > 0) 150 else 0); runCatching { fr.requestFocus() } }
                }
            }
        }
    }
}

@Composable
private fun EpisodeRow(api: XtreamApi, s: Series, e: Episode, play: PlayVod) {
    val key = "ep.${e.id}"
    val h = Library.history.firstOrNull { it.key == key }
    val resume = Library.resumePosition(key)
    val item = HistoryItem("episode", e.id, e.container, "${s.name} · S${e.season}E${e.episodeNum}", e.shortTitle,
        s.cover, seriesId = s.id)
    var ask by remember { mutableStateOf(false) }
    Focusable({ if (resume > 0) ask = true else play(item, api.episodeUrl(e), 0) }, Modifier.fillMaxWidth().height(86.dp), radius = 14.dp) {
        Row(Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)).background(C.bg.copy(alpha = 0.6f)).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(118.dp).fillMaxHeight().clip(RoundedCornerShape(10.dp)).background(C.surfaceHigh), contentAlignment = Alignment.Center) {
                RemoteImage(e.image.ifBlank { s.cover }, Modifier.fillMaxSize(), ContentScale.Crop, sizePx = 260)
                T("S%02dE%02d".format(e.season, e.episodeNum), Modifier.align(Alignment.BottomStart).padding(4.dp)
                    .clip(RoundedCornerShape(4.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 4.dp, vertical = 1.dp),
                    size = 8.sp, weight = FontWeight.Bold, color = Color.White)
                if (h != null && h.progress >= 0.95f) T("✓", Modifier.align(Alignment.TopEnd).padding(4.dp).clip(RoundedCornerShape(50))
                    .background(C.good).padding(horizontal = 5.dp), size = 10.sp, weight = FontWeight.Bold, color = Color.White)
            }
            SpacerW(14.dp)
            Column(Modifier.weight(1f)) {
                T("${e.episodeNum}. ${e.shortTitle}", size = 15.sp, weight = FontWeight.SemiBold)
                if (e.plot.isNotBlank()) T(e.plot, size = 12.sp, color = C.dim, maxLines = 2)
                if (h != null && h.progress > 0f) { SpacerH(5.dp); GradientBar(h.progress, Modifier.width(220.dp)) }
            }
            if (e.durationSecs > 0) T("${e.durationSecs / 60} min", size = 12.sp, color = C.dim)
        }
    }
    if (ask) ChoiceDialog(
        e.shortTitle, listOf("resume" to "Resume from ${clock(resume)}", "start" to "Play from start"), "resume",
        { play(item, api.episodeUrl(e), if (it == "resume") resume else 0) },
    ) { ask = false }
}
