package app.adamtv.tv
import app.adamtv.tv.data.Espn
import app.adamtv.tv.data.Leagues
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
@RunWith(RobolectricTestRunner::class)
class LiveFeedTmpTest {
    @Test fun live() {
        val all = Espn.hosts
        for (h in all) { Espn.hosts = listOf(h); Espn.host = 0
            for (l in Leagues.filter { it.tsdb.isEmpty() }) for (d in listOf("20270101", "20270102"))
                System.err.println("LIVE $h ${l.id} $d " + runCatching { Espn.scoreboard(l, d).size.toString() + " games" }.getOrElse { it.toString() }) }
        Espn.hosts = all
    }
}
