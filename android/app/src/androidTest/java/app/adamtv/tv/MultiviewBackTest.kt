package app.adamtv.tv

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.adamtv.tv.data.Account
import app.adamtv.tv.data.Accounts
import app.adamtv.tv.data.Credentials
import app.adamtv.tv.data.GameState
import app.adamtv.tv.data.Leagues
import app.adamtv.tv.data.Prefs
import app.adamtv.tv.data.Sports
import app.adamtv.tv.data.SportsGame
import app.adamtv.tv.data.SportsTeam
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import java.util.Collections
import kotlin.concurrent.thread

/**
 * Opens Multiview from Sports with real remote keys, goes Back while pressing other buttons at
 * different moments, and fails if anything throws on the main thread. Runs against a small
 * built-in Xtream server with a 17,000-channel playlist, so no login is needed.
 */
@RunWith(AndroidJUnit4::class)
class MultiviewBackTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val errors = Collections.synchronizedList(ArrayList<Throwable>())
    private val games = (0 until 30).map { i ->
        val league = if (i < 15) "nhl" else "nba"
        fun t(side: String) = SportsTeam("$side$i", "Team$side$i", null, "1", null, null, listOf("Team$side${i}x"), "$side$i")
        SportsGame("g$i", league, System.currentTimeMillis() - 3_600_000 + i * 1000, GameState.Live, "4:12 - 2nd", t("A"), t("H"), emptyList(), period = 2)
    }

    private fun log(s: String) {
        println("MVTEST $s"); android.util.Log.i("MVTEST", s)
        inst.sendStatus(0, Bundle().apply { putString("stream", "MVTEST $s\n") })
    }

    /** Keeps the main thread alive after an exception so every scenario gets its turn. */
    private fun catchMainThreadErrors() = Handler(Looper.getMainLooper()).post {
        while (true) try { Looper.loop() } catch (e: Throwable) {
            errors.add(e); android.util.Log.e("MVTEST", "main thread exception", e)
        }
    }

    private fun startServer(): Int {
        val clip = inst.context.assets.open("clip.ts").readBytes()
        val chans = buildString {
            append("[")
            for (g in games) append("""{"num":1,"name":"EVENT ${g.away.name}x vs ${g.home.name}x","stream_id":${1000 + g.id.drop(1).toInt()},"stream_icon":"","category_id":"1"},""")
            for (i in 0 until 17_000) append("""{"num":$i,"name":"Channel $i HD","stream_id":${10_000 + i},"stream_icon":"","category_id":"${2 + i % 20}"},""")
            setLength(length - 1); append("]")
        }
        val cats = (1..21).joinToString(",", "[", "]") { """{"category_id":"$it","category_name":"Group $it"}""" }
        val s = ServerSocket(0)
        thread(isDaemon = true) {
            while (true) {
                val c = s.accept()
                thread(isDaemon = true) {
                    runCatching {
                        c.use {
                            val r = it.getInputStream().bufferedReader()
                            val path = r.readLine().split(" ")[1]
                            while (r.readLine().isNotEmpty()) {}
                            val body = when {
                                "/live/" in path -> clip
                                "get_live_streams" in path -> chans.toByteArray()
                                "get_live_categories" in path -> cats.toByteArray()
                                "action=" in path -> "{}".toByteArray()
                                else -> """{"user_info":{"auth":1,"status":"Active","max_connections":"4"}}""".toByteArray()
                            }
                            it.getOutputStream().apply {
                                write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(body); flush()
                            }
                        }
                    }
                }
            }
        }
        return s.localPort
    }

    private fun main(f: () -> Unit) = inst.runOnMainSync(f)
    private fun key(k: Int) { runCatching { inst.sendKeyDownUpSync(k) }.onFailure { log("key failed: $it") } }

    private fun find(n: AccessibilityNodeInfo?, test: (String) -> Boolean): AccessibilityNodeInfo? {
        n ?: return null
        val label = (n.text ?: n.contentDescription)?.toString()
        if (label != null && test(label)) return n
        for (i in 0 until n.childCount) find(n.getChild(i), test)?.let { return it }
        return null
    }
    private fun waitFor(ms: Long = 20_000, test: (String) -> Boolean): AccessibilityNodeInfo? {
        val end = SystemClock.uptimeMillis() + ms
        while (SystemClock.uptimeMillis() < end) { find(inst.uiAutomation.rootInActiveWindow, test)?.let { return it }; Thread.sleep(80) }
        return null
    }
    private fun press(what: String, test: (String) -> Boolean): Boolean {
        var n = waitFor(test = test) ?: run { log("not found: $what"); return false }
        while (!n.isClickable) n = n.parent ?: return false
        return n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    @Suppress("UNCHECKED_CAST")
    private fun fakeScores() {
        val due = Sports::class.java.getDeclaredField("due").apply { isAccessible = true }.get(Sports) as HashMap<String, Long>
        for (l in listOf("nhl", "nba")) { due["0:$l"] = Long.MAX_VALUE; Sports.games["0:$l"] = games.filter { it.league == l } }
    }

    @Test
    fun backFromMultiviewToSports() {
        val port = startServer()
        catchMainThreadErrors()
        main {
            Prefs.startupScreen = "sports"
            Prefs.sportsOff = Leagues.map { it.id }.toSet() - setOf("nhl", "nba")
            Accounts.add(Account("t", "Test", Credentials("http://127.0.0.1:$port", "u", "p")))
            fakeScores()
        }
        val failed = ArrayList<String>()
        var ran = 0
        val none = 0
        for (last in listOf(1, 29)) for (k in listOf(none, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BACK))
            for (wait in if (k == none) listOf(0L) else listOf(0L, 60L, 200L, 500L)) {
                val name = "last=$last key=${KeyEvent.keyCodeToString(k)} wait=$wait"
                errors.clear()
                main { Sports.multi.clear(); Sports.lastGame = null; Sports.restoreFocus.value = false; Sports.focusedGame.value = null; Sports.lastLeague.value = "all" }
                ActivityScenario.launch(MainActivity::class.java).use {
                    waitFor { it.contains("TeamA0") }
                    Thread.sleep(700)
                    key(KeyEvent.KEYCODE_DPAD_RIGHT)
                    press("Multiview") { it == "Multiview" }
                    main { Sports.toggleMulti(games[0]); Sports.toggleMulti(games[last]); Sports.lastGame = games[last].let { it.league + "-" + it.id } }
                    if (!press("Open") { it.startsWith("Open Multiview (2)") } || waitFor { it.contains("OK: listen") } == null) {
                        log("SETUP FAILED $name errors=$errors"); return@use
                    }
                    if (errors.isNotEmpty()) log("error before Back: ${errors[0]}")
                    Thread.sleep(1500)
                    ran++
                    key(KeyEvent.KEYCODE_BACK)
                    if (k != none) { Thread.sleep(wait); repeat(3) { key(k); Thread.sleep(120) } }
                    Thread.sleep(2500)
                }
                Thread.sleep(500)
                if (errors.isEmpty()) log("ok $name")
                else {
                    failed.add(name)
                    log("CRASH $name: ${errors[0]}\n" + errors[0].stackTrace.take(22).joinToString("\n") { "    at $it" })
                }
            }
        log("ran $ran, crashed ${failed.size}")
        assertTrue("Only $ran scenarios ran", ran >= 20)
        assertTrue("Crashed: $failed", failed.isEmpty())
    }
}
