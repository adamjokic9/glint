package app.adamtv.tv

import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.adamtv.tv.data.*
import app.adamtv.tv.player.PlayerHost
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NextEpisodeTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private fun log(s: String) { android.util.Log.i("NEXT", s) }
    private fun <T> main(f: () -> T): T { var r: T? = null; inst.runOnMainSync { r = f() }; @Suppress("UNCHECKED_CAST") return r as T }
    private fun find(n: AccessibilityNodeInfo?, t: String): Boolean {
        n ?: return false
        if (n.text?.contains(t) == true) return true
        return (0 until n.childCount).any { find(n.getChild(it), t) }
    }
    private fun node(n: AccessibilityNodeInfo?, t: String): AccessibilityNodeInfo? {
        n ?: return null
        if (n.text?.contains(t) == true) return n
        for (i in 0 until n.childCount) node(n.getChild(i), t)?.let { return it }
        return null
    }
    private fun click(t: String): Boolean {
        var n = node(inst.uiAutomation.rootInActiveWindow, t) ?: return false
        while (!n.isClickable) n = n.parent ?: return false
        return n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }
    private fun shows(t: String) = find(inst.uiAutomation.rootInActiveWindow, t)
    private fun until(what: String, ms: Long = 20_000, f: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (f()) { log("ok   $what"); return }; Thread.sleep(150) }
        shot("fail"); log("BAD  $what"); assertTrue(what, false)
    }
    private fun key(k: Int) { inst.sendKeyDownUpSync(k); Thread.sleep(300) }
    private val dir = java.io.File(inst.targetContext.getExternalFilesDir(null), "shots").apply { mkdirs() }
    private fun shot(name: String) {
        val b = inst.uiAutomation.takeScreenshot() ?: return
        val s = android.graphics.Bitmap.createScaledBitmap(b, 1280, 720, true)
        java.io.File(dir, "$name.jpg").outputStream().use { s.compress(android.graphics.Bitmap.CompressFormat.JPEG, 75, it) }
    }
    private fun playing(id: String) = main { PlayerHost.currentUrl.value?.contains("/$id.") == true && PlayerHost.playing.value && PlayerHost.position() > 300 }
    private fun seek(ms: Long) = main { PlayerHost.player.seekTo(ms) }
    private val button = "Play next episode"

    @Test fun nextEpisode() {
        main {
            Prefs.startupScreen = "history"
            Library.record(HistoryItem("episode", "901", "mp4", "Test Show · S1E1", "The Beginning", "", seriesId = "7"))
            Accounts.add(Account("t", "Test", Credentials("http://10.0.2.2:8099", "u", "p")))
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            until("history shows") { shows("Test Show") }
            Thread.sleep(800)
            until("click") { click("Test Show") }
            until("S1E1 plays") { playing("901") }
            assertTrue("no button in the middle", !shows(button))
            key(KeyEvent.KEYCODE_DPAD_CENTER); until("OK pauses in the middle") { main { !PlayerHost.playing.value } }
            key(KeyEvent.KEYCODE_DPAD_CENTER); until("OK plays again") { main { PlayerHost.playing.value } }
            seek(109_500)
            until("button near the end") { shows(button) }; Thread.sleep(400); shot("1-credits")
            key(KeyEvent.KEYCODE_BACK); until("Back hides it") { !shows(button) }
            until("button again once ended") { shows(button) && main { PlayerHost.player.playbackState == 4 } }; Thread.sleep(700); shot("2-ended")
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            until("S1E2 plays") { playing("902") }; shot("3-next")
            assertTrue("starts at the beginning", main { PlayerHost.position() } < 8_000)
            val h = main { Library.history.toList() }
            log(h.joinToString { "${it.key} ${it.title} ${it.progress}" })
            assertTrue("order", h[0].key == "ep.902" && h[0].title == "Test Show · S1E2" && h[1].key == "ep.901" && h[1].progress == 1f)
            Thread.sleep(1500); assertTrue("still playing", playing("902"))
            seek(109_500); until("button for season 2") { shows(button) && shows("S2E1") }
            val now = android.os.SystemClock.uptimeMillis()   // held OK
            for (r in 0..8) { inst.sendKeySync(KeyEvent(now, now + r * 50, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, r)); Thread.sleep(50) }
            inst.sendKeySync(KeyEvent(now, now + 500, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER, 0))
            until("S2E1 plays") { playing("903") }
            seek(113_000); until("last one ends") { main { PlayerHost.player.playbackState == 4 } }
            Thread.sleep(1200); assertTrue("no button after the last episode", !shows(button)); shot("4-last")
            key(KeyEvent.KEYCODE_BACK); until("Back closes") { main { PlayerHost.currentUrl.value == null } && shows("History") }
            Thread.sleep(500); shot("5-closed")
            log("ALL DONE")
        }
    }
}
