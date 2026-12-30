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
class MultiviewSizeTest {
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
        val clip2 = inst.context.assets.open("clip2.ts").readBytes()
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
                                "/live/" in path -> { log("open $path"); if ("1001" in path) clip2 else clip }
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

    private val dir = java.io.File(inst.targetContext.getExternalFilesDir(null), "shots").apply { mkdirs() }
    private fun shot(name: String) {
        val b = inst.uiAutomation.takeScreenshot() ?: return log("no screenshot $name")
        val s = android.graphics.Bitmap.createScaledBitmap(b, 960, 540, true)
        java.io.File(dir, "$name.jpg").outputStream().use { s.compress(android.graphics.Bitmap.CompressFormat.JPEG, 60, it) }
        log("shot $name")
    }
    private val ok = KeyEvent.KEYCODE_DPAD_CENTER
    private val dn = KeyEvent.KEYCODE_DPAD_DOWN
    private fun keys(vararg k: Int) = k.forEach { key(it); Thread.sleep(350) }
    private fun menu(down: Int, name: String? = null) {
        key(KeyEvent.KEYCODE_MENU); Thread.sleep(900)
        repeat(down) { keys(dn) }
        name?.let { shot(it) }
        keys(ok)
    }

    @Test
    fun sizes() {
        val port = startServer()
        catchMainThreadErrors()
        main {
            Prefs.startupScreen = "sports"
            Prefs.sportsOff = Leagues.map { it.id }.toSet() - setOf("nhl", "nba")
            Accounts.add(Account("t", "Test", Credentials("http://127.0.0.1:$port", "u", "p")))
            fakeScores()
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor { it.contains("TeamA0") }
            Thread.sleep(700)
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            press("Multiview") { it == "Multiview" }
            main { Sports.toggleMulti(games[0]); Sports.toggleMulti(games[1]) }
            press("Open") { it.startsWith("Open Multiview (2)") }
            assertTrue("not open", waitFor { it.contains("OK: listen") } != null)
            Thread.sleep(8000)
            shot("01-equal")
            menu(2, "02-menu"); Thread.sleep(2500); shot("03-larger")
            log("-- full")
            menu(3); Thread.sleep(2500); shot("04-full")
            keys(KeyEvent.KEYCODE_DPAD_LEFT); shot("05-small-focused")
            menu(4, "06-menu-full"); Thread.sleep(900); shot("07-move")
            keys(KeyEvent.KEYCODE_DPAD_RIGHT); shot("08-move-right")
            log("spot ${Prefs.multiSmallSpot} (want 5)"); if (Prefs.multiSmallSpot != 5) errors.add(AssertionError("spot 5"))
            keys(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_LEFT)
            if (Prefs.multiSmallSpot != 0) errors.add(AssertionError("spot 0"))
            keys(ok); Thread.sleep(1000); shot("09-top-left")
            log("-- swap")
            keys(KeyEvent.KEYCODE_DPAD_DOWN); menu(3); Thread.sleep(9000); shot("10-swapped")
            Thread.sleep(2000); shot("11-swapped-later")
            log("-- larger, then equal")
            menu(2); Thread.sleep(2000); shot("12-larger-other")
            menu(1); Thread.sleep(2000); shot("13-equal-again")
            key(KeyEvent.KEYCODE_BACK); Thread.sleep(2500); shot("14-back")
        }
        log("errors: $errors")
        errors.firstOrNull()?.let { throw it }
    }
}
