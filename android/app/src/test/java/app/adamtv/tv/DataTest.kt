package app.adamtv.tv

import android.app.Application
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composition
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshots.Snapshot
import app.adamtv.tv.data.CachedMovies
import app.adamtv.tv.data.Category
import app.adamtv.tv.data.Channel
import app.adamtv.tv.data.Credentials
import app.adamtv.tv.data.DiskCache
import app.adamtv.tv.data.Episode
import app.adamtv.tv.data.Espn
import app.adamtv.tv.data.HistoryItem
import app.adamtv.tv.data.LeagueById
import app.adamtv.tv.data.LiveStore
import app.adamtv.tv.data.Movie
import app.adamtv.tv.data.Prefs
import app.adamtv.tv.data.SeriesInfo
import app.adamtv.tv.data.Sports
import app.adamtv.tv.data.TitleMatch
import app.adamtv.tv.data.TmdbTitle
import app.adamtv.tv.data.Trending
import app.adamtv.tv.data.XtreamApi
import app.adamtv.tv.data.both
import app.adamtv.tv.data.filterTitles
import app.adamtv.tv.data.parseYear
import app.adamtv.tv.data.readFlatArray
import app.adamtv.tv.ui.nextEpisodeDue
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import app.adamtv.tv.ui.MultiSize
import app.adamtv.tv.ui.audioAfterRemoving
import app.adamtv.tv.ui.tileRects
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/** Playlist, guide, search and cache behaviour, without a device or a real provider. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [33], manifest = Config.NONE)
class DataTest {
    @Before
    fun setUp() {
        val ctx = RuntimeEnvironment.getApplication()
        Prefs.init(ctx)
        DiskCache.init(ctx)
    }

    // MARK: A failed download must never take the screen down

    private object NoUi : AbstractApplier<Unit>(Unit) {
        override fun insertBottomUp(index: Int, instance: Unit) {}
        override fun insertTopDown(index: Int, instance: Unit) {}
        override fun move(from: Int, to: Int, count: Int) {}
        override fun remove(index: Int, count: Int) {}
        override fun onClear() {}
    }

    /** Runs a screen that loads something, then checks that it can still redraw. */
    private fun survives(load: suspend (CoroutineScope) -> Unit): Boolean = runBlocking {
        val clock = BroadcastFrameClock()
        val ui = CoroutineScope(coroutineContext + Job() + clock + CoroutineExceptionHandler { _, _ -> })
        val recomposer = Recomposer(ui.coroutineContext)
        val runner = ui.launch { recomposer.runRecomposeAndApplyChanges() }
        val value = mutableStateOf(0)
        var drawn = -1
        Composition(NoUi, recomposer).setContent {
            val scope = rememberCoroutineScope()
            LaunchedEffect(Unit) { load(scope) }
            drawn = value.value
        }
        suspend fun frames() = repeat(10) { Snapshot.sendApplyNotifications(); clock.sendFrame(System.nanoTime()); delay(10) }
        frames(); value.value = 7; frames()
        (drawn == 7 && runner.isActive).also { recomposer.cancel(); ui.coroutineContext[Job]!!.cancel() }
    }

    private val offline: suspend () -> List<Int> = { delay(5); throw IOException("offline") }

    @Test
    fun screenSurvivesAFailedDownload() {
        assertTrue(survives { try { both(offline, offline) } catch (_: IOException) {} })
        // Why [both] exists: the same downloads started on the screen's own scope stop the screen.
        assertFalse(survives { scope ->
            val a = scope.async { offline() }
            try { a.await() } catch (_: IOException) {}
        })
    }

    // MARK: Guide

    private fun server(answer: () -> MockResponse) = MockWebServer().apply {
        dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = answer() }
        start()
    }
    private fun api(s: MockWebServer) = XtreamApi(Credentials("http://${s.hostName}:${s.port}", "user", "pass"))
    private val espn = Channel("9", "1", "ESPN 2", "", "1", "", false)

    @Test
    fun guideIsAskedAgainOnlyAfterAFailure() = runBlocking {
        val calls = AtomicInteger()
        var up = false
        val now = System.currentTimeMillis()
        val s = server {
            calls.incrementAndGet()
            if (!up) MockResponse().setResponseCode(500) else MockResponse().setBody(
                """{"epg_listings":[{"id":"1","title":"TmV3cw==","description":"","start_timestamp":"${now / 1000 - 600}","stop_timestamp":"${now / 1000 + 90_000}"}]}""")
        }
        val live = LiveStore(api(s), this)
        live.loadSchedule(espn, now, now + 7_200_000)
        assertEquals(emptyList<Any>(), live.schedule("9"))
        up = true
        live.loadSchedule(espn, now, now + 7_200_000)
        assertEquals("News", live.schedule("9")?.single()?.title)
        val before = calls.get()
        live.loadSchedule(espn, now, now + 7_200_000)
        assertEquals(before, calls.get())
        s.shutdown()
    }

    // MARK: A server having trouble

    /** Panels under load answer 200 with an error page, {} or []: the lists we have must survive that. */
    @Test
    fun badAnswerKeepsTheChannels() = runBlocking {
        var body = ""
        val s = object {
            val web = MockWebServer().apply {
                dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest) = MockResponse().setBody(when {
                        body.isNotEmpty() -> body
                        "categories" in request.path.orEmpty() -> """[{"category_id":"1","category_name":"Sports"}]"""
                        else -> """[{"stream_id":"9","name":"ESPN 2","category_id":"1"}]"""
                    })
                }
                start()
            }
        }.web
        val live = LiveStore(api(s), this)
        val movies = app.adamtv.tv.data.movieStore(api(s))
        live.load(force = true); movies.load(force = true)
        assertEquals("ESPN 2", live.channels.value.single().name)
        assertEquals(1, movies.items.value.size)
        for (bad in listOf("<html>Too many connections</html>", "{}", "[]")) {
            body = bad
            live.load(force = true); movies.load(force = true)
            assertEquals(bad, "ESPN 2", live.channels.value.singleOrNull()?.name)
            assertEquals(bad, "Sports", live.categories.value.singleOrNull()?.name)
            assertEquals(bad, 1, movies.items.value.size)
        }
        // The saved copy is still the good one.
        body = "[]"
        val again = LiveStore(api(s), this)
        again.load(force = true)
        assertEquals(1, again.channels.value.size)
        s.shutdown()
    }

    @Test
    fun soundStaysOnItsScreen() {
        val f = ::audioAfterRemoving
        assertEquals(1, f(0, 2, 3))   // an earlier screen went away
        assertEquals(1, f(2, 1, 3))   // a later one did
        assertEquals(2, f(3, 3, 3))   // the one with the sound, last
        assertEquals(0, f(0, 0, 1))
    }

    @Test
    fun multiviewSizes() {
        // Larger: the small screen right under the big one, in the middle, covering nothing.
        val (b, s) = tileRects(2, MultiSize.Larger, 0, 4)
        assertEquals(b.y + b.h, s.y, 0.001f)
        assertEquals(1f, s.y + s.h, 0.001f)
        assertEquals(b.x + b.w / 2, s.x + s.w / 2, 0.001f)
        // Either screen can be the big one.
        assertEquals(listOf(s, b), tileRects(2, MultiSize.Larger, 1, 4))
        // Full: six different places for the small screen, all inside the picture.
        for (bigger in listOf(false, true)) {
            val spots = (0..5).map { tileRects(2, MultiSize.Full, 0, it, bigger)[1] }
            assertEquals(6, spots.toSet().size)
            assertTrue(spots.all { it.x > 0 && it.y > 0 && it.x + it.w < 1 && it.y + it.h < 1 })
        }
        assertTrue(tileRects(2, MultiSize.Full, 0, 4, true)[1].w > tileRects(2, MultiSize.Full, 0, 4)[1].w)
        // With three or four screens the sizes don't apply.
        assertEquals(tileRects(4, MultiSize.Equal, 0, 0), tileRects(3, MultiSize.Full, 1, 2))
    }

    @Test
    fun cancelledRequestLetsGoAtOnce() = runBlocking {
        val s = server { MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE) }
        val start = System.currentTimeMillis()
        val job = launch(Dispatchers.Default) { runCatching { api(s).shortEpg("9", 4, 0.0) } }
        delay(300)
        job.cancelAndJoin()
        assertTrue(System.currentTimeMillis() - start < 3_000)
        s.shutdown()
    }

    @Test
    fun channelSearchIgnoresSpaces() = runBlocking {
        val live = LiveStore(XtreamApi(Credentials("http://example.com:80", "user", "pass")), this)
        live.channels.value = listOf(espn)
        assertEquals(listOf(espn), live.list(LiveStore.ALL, "espn2"))
        assertEquals(listOf(espn), live.list(LiveStore.ALL, "ESPN 2"))
        assertEquals(emptyList<Channel>(), live.list(LiveStore.ALL, "espn3"))
    }

    // MARK: Lists

    @Test
    fun rowsAreReadOneByOne() {
        fun read(s: String) = readFlatArray(s.reader(), setOf("id", "n")) { it["id"] + ":" + it["n"] }
        assertEquals(listOf("1:a", "2:null", "3:"), read("""[{"id":1,"n":"a","x":{"y":1}},{"id":"2"},5,{"n":null,"id":3}]"""))
        assertEquals(emptyList<String>(), read("{}"))
    }

    @Test
    fun yearFromFieldsOrTitle() {
        assertEquals(2005, parseYear("", "2005-01-01", title = "x"))
        assertEquals(1999, parseYear("", title = "Film (1999)"))
        assertEquals(2011, parseYear("", title = "Film - 2011"))
        assertEquals(0, parseYear("", title = "2012"))
    }

    private fun movie(id: Int, name: String, cat: String, year: Int = 2000, tmdb: String = "") =
        Movie("$id", name, "", cat, 0.0, "mp4", id.toLong(), year, tmdb)

    @Test
    fun filterAndSort() {
        val all = listOf(movie(1, "Red Sea", "a"), movie(2, "blue", "a"), movie(3, "A red day", "b"), movie(4, "Red locked", "x"))
        assertEquals(listOf("3", "1"), filterTitles(all, null, " red ", "az", setOf("x")).map { it.id })
        assertEquals(listOf("2", "1"), filterTitles(all, "a", "", "added", emptySet()).map { it.id })
    }

    @Test
    fun chartsMatchThePlaylist() {
        val index = TitleMatch.Index(
            listOf(movie(1, "EN - Dune (2021)", "a", 2021), movie(2, "Dune (1984)", "a", 1984), movie(3, "Heat", "a", tmdb = "949"), movie(4, "Heat 2", "x", tmdb = "5")),
            blocked = setOf("x"),
        )
        val chart = listOf(TmdbTitle(949, "?", "?", 0, "", 0.0), TmdbTitle(1, "Dune", "Dune", 2021, "", 0.0), TmdbTitle(5, "Heat 2", "", 0, "", 0.0), TmdbTitle(949, "?", "?", 0, "", 0.0))
        assertEquals(listOf("3", "1"), index.match(chart, 40).map { it.id })
    }

    @Test
    fun netflixTopTenIsReadOnce() {
        fun row(c: String, week: String, cat: String, rank: Int, title: String) = "Name\t$c\t$week\t$cat\t$rank\t$title\tN/A\t1\n"
        val src = Buffer().writeUtf8(
            "country_name\tcountry_iso2\tweek\tcategory\tweekly_rank\tshow_title\tseason_title\tcumulative_weeks_in_top_10\n" +
                row("BR", "2026-12-13", "Films", 1, "Other") + row("CA", "2026-12-13", "Films", 2, "B") + row("CA", "2026-12-13", "Films", 1, "A") +
                row("CA", "2026-12-13", "TV", 1, "Show") + row("CA", "2026-12-06", "Films", 1, "Old") + "the rest of the file")
        val top = Trending.readTop10(src, "CA")!!
        assertEquals(listOf("A", "B"), top["vod"]!!.map { it.title })
        assertEquals(listOf("Show"), top["series"]!!.map { it.title })
        assertEquals("the rest of the file", src.readUtf8())   // stopped at the older week
    }

    @Test
    fun savedListsSurviveARoundTripAndDamage() = runBlocking {
        val saved = CachedMovies(listOf(Category("1", "Été")), listOf(movie(1, "É", "1")))
        DiskCache.write("t", saved)
        assertEquals(saved, DiskCache.read<CachedMovies>("t"))
        DiskCache.fileFor("t").writeText("{\"categories\":[")
        assertNull(DiskCache.read<CachedMovies>("t"))
    }

    /** Multiview mixes surround to stereo: the centre goes to both sides, each surround to its own. */
    @Test fun surroundBecomesStereo() {
        val mix = app.adamtv.tv.player.StereoMix()
        val pcm = androidx.media3.common.C.ENCODING_PCM_16BIT
        val out = mix.configure(androidx.media3.common.audio.AudioProcessor.AudioFormat(48000, 6, pcm))
        assertEquals(2, out.channelCount)
        mix.flush()
        val buf = java.nio.ByteBuffer.allocateDirect(24).order(java.nio.ByteOrder.nativeOrder())
        for (v in listOf(0, 0, 1000, 9000, 0, 0, 0, 0, 0, 0, 1000, 0)) buf.putShort(v.toShort())
        buf.flip()
        mix.queueInput(buf)
        val o = mix.output
        assertEquals(listOf(495, 495, 495, 0), List(4) { o.short.toInt() })
    }

    @Test fun hungChannelIsOpenedAgain() {
        val w = app.adamtv.tv.player.LiveWatch()
        val none = app.adamtv.tv.player.LiveWatch.Action.None
        val reopen = app.adamtv.tv.player.LiveWatch.Action.Reopen
        w.reset(0)
        // Never showed a picture (radio, offline): left alone.
        assertEquals(none, w.check(60_000, 0, true))
        // Playing: nothing to do.
        var f = 0
        for (t in 62_000L..80_000L step 2_000) { f += 100; assertEquals(none, w.check(t, f, true)) }
        // Hung: opened again after 12 seconds, then given 15 to start.
        assertEquals(none, w.check(90_000, f, true))
        assertEquals(reopen, w.check(92_000, f, true))
        w.reopened(92_000)
        assertEquals(none, w.check(104_000, 0, true))
        assertEquals(reopen, w.check(107_000, 0, true))
        w.reopened(107_000)
        // Back, then stopped on purpose: left alone.
        assertEquals(none, w.check(109_000, 50, true))
        assertEquals(none, w.check(130_000, 50, false))
        assertEquals(none, w.check(136_000, 50, true))
        // It gives up after five tries in a row.
        w.reset(0); w.check(1_000, 5, true)
        var now = 1_000L
        repeat(5) { now += 41_000; assertEquals(reopen, w.check(now, 0, true)); w.reopened(now) }
        assertEquals(app.adamtv.tv.player.LiveWatch.Action.GiveUp, w.check(now + 41_000, 0, true))
    }

    @Test fun onlyAFeedStartingOverIsOpenedAgain() {
        val restart = app.adamtv.tv.player.LiveWatch.Companion::isRestart
        assertTrue(restart(-130_000_000)); assertTrue(restart(-24_000_000)); assertTrue(restart(900_000_000))
        // Lost seconds, seen on a real channel: plays on.
        assertFalse(restart(5_200_000)); assertFalse(restart(10_400_000)); assertFalse(restart(-400_000))
    }

    @Test fun jumpingFeedIsOpenedAgainButNotForever() {
        val w = app.adamtv.tv.player.LiveWatch()
        assertTrue(w.mayReopenAfterJump(100_000))
        assertFalse(w.mayReopenAfterJump(103_000))
        assertTrue(w.mayReopenAfterJump(114_000))
        assertTrue(w.mayReopenAfterJump(125_000))
        assertFalse(w.mayReopenAfterJump(140_000))
        assertTrue(w.mayReopenAfterJump(170_000))
    }

    /** ESPN's first address refuses the connection: scores come from the second, which is then asked first. */
    @Test
    fun scoresFallBackToEspnsSecondAddress() {
        val blocked = MockWebServer().apply { dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(403).setBody("Access Denied") } }
        val works = MockWebServer().apply { dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setBody("""{"events":[{"id":"7","date":"2027-01-01T19:00Z",
                "competitions":[{"competitors":[{"homeAway":"home","team":{"id":"1","abbreviation":"PIT"}},{"homeAway":"away","team":{"id":"2","abbreviation":"MIN"}}]}]}]}""") } }
        val hosts = Espn.hosts
        val nhl = LeagueById.getValue("nhl")
        try {
            blocked.start(); works.start()
            Espn.hosts = listOf(blocked, works).map { it.url("/").toString().removeSuffix("/") }
            Espn.host = 0
            repeat(2) { assertEquals("7", Espn.scoreboard(nhl, "20270101").single().id) }
            assertEquals(1, blocked.requestCount)
            assertEquals(2, works.requestCount)
            // Both refuse: an error, not an empty day.
            Espn.hosts = List(2) { blocked.url("/").toString().removeSuffix("/") }
            assertTrue(runCatching { Espn.scoreboard(nhl, "20270101") }.isFailure)
        } finally { Espn.hosts = hosts; Espn.host = 0; blocked.shutdown(); works.shutdown() }
    }

    @Test
    fun failedScoresAreNotReportedAsNoGames() {
        val two = listOf("nhl", "nba").map { LeagueById.getValue(it) }
        try {
            assertNull(Sports.failure(two, 0))
            Sports.failed["0:nhl"] = true
            assertEquals("Couldn't load NHL scores. Trying again shortly.", Sports.failure(two, 0))
            Sports.failed["0:nba"] = true
            assertEquals("Couldn't load NHL, NBA scores. Trying again shortly.", Sports.failure(two, 0))
            assertNull(Sports.failure(two, 1))
            assertEquals("HTTP 403", Sports.reason(IOException("HTTP 403")))
        } finally { Sports.failed.clear() }
    }

    @Test fun nextEpisodeGoesOnToTheNextSeason() {
        fun ep(id: String, season: Int, num: Int) = Episode(id, "EN - Show - S0${season}E0$num - Title $id", num, season, "mkv", "", "", 0)
        val info = SeriesInfo(mapOf(2 to listOf(ep("c", 2, 1)), 1 to listOf(ep("a", 1, 1), ep("b", 1, 2), ep("b", 1, 2))), "", "", "")
        assertEquals(listOf("b", "c", null, null), listOf("a", "b", "c", "gone").map { info.after(it)?.id })

        val now = HistoryItem("episode", "b", "mp4", "Show · Part S1E1 · S1E2", "Title b", "cover", 5_000, 9_000, seriesId = "7")
        val next = now.forEpisode(info.after("b")!!)
        assertEquals("Show · Part S1E1 · S2E1", next.title)
        assertEquals(listOf("ep.c", "mkv", "Title c", "cover", "7"), listOf(next.key, next.ext, next.subtitle, next.image, next.seriesId))
        assertEquals(0L, next.position)
    }

    @Test fun nextEpisodeIsOfferedOnlyAtTheEnd() {
        val min = 60_000L
        assertEquals(false, nextEpisodeDue(0, 0, false))
        assertEquals(false, nextEpisodeDue(20 * min, 22 * min, false))
        assertEquals(true, nextEpisodeDue(22 * min - 30_000, 22 * min, false))
        assertEquals(true, nextEpisodeDue(22 * min, 22 * min, true))
        assertEquals(true, nextEpisodeDue(0, 0, true))              // length never known
        assertEquals(false, nextEpisodeDue(5 * min, 22 * min, true)) // stream broke off
    }
}
