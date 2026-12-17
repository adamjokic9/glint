package app.adamtv.tv

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.adamtv.tv.player.PlayerHost
import app.adamtv.tv.ui.PlayerSurface
import kotlinx.coroutines.delay
import androidx.compose.runtime.LaunchedEffect
import kotlin.system.exitProcess

/**
 * CI check (ADAMTV_SELFTEST=<video file>): plays the file through the real video path and checks
 * that frames arrive and aren't black. Prints SELFTEST PASS or SELFTEST FAIL.
 */
object SelfTest {
    fun run(file: String) = application {
        Window(onCloseRequest = ::exitApplication, title = "ATV self test", state = rememberWindowState(size = DpSize(960.dp, 540.dp))) {
            PlayerSurface(Modifier.fillMaxSize())
            LaunchedEffect(Unit) {
                PlayerHost.play(file, live = false)
                val mpv = PlayerHost.player.mpv
                if (mpv == null) { say("SELFTEST FAIL: libmpv not loaded"); exitProcess(1) }
                repeat(40) {
                    delay(500)
                    val frames = mpv.frames.longValue
                    val bright = mpv.withFrame { b -> b?.let { brightness(it) } ?: 0.0 }
                    if (frames > 10 && bright > 20) {
                        say("SELFTEST PASS frames=$frames brightness=${"%.1f".format(bright)} quality=${PlayerHost.quality.value}")
                        exitProcess(0)
                    }
                }
                say("SELFTEST FAIL frames=${mpv.frames.longValue} error=${PlayerHost.error.value}")
                exitProcess(1)
            }
        }
    }

    /** The packaged Windows app has no console, so results also go to ADAMTV_SELFTEST_LOG. */
    private fun say(line: String) {
        println(line)
        System.getenv("ADAMTV_SELFTEST_LOG")?.let { runCatching { java.io.File(it).appendText(line + "\n") } }
    }

    private fun brightness(b: org.jetbrains.skia.Bitmap): Double {
        var sum = 0.0; var n = 0
        val stepX = maxOf(1, b.width / 32); val stepY = maxOf(1, b.height / 18)
        var y = 0
        while (y < b.height) {
            var x = 0
            while (x < b.width) {
                val c = b.getColor(x, y)
                sum += ((c shr 16) and 0xff) * 0.3 + ((c shr 8) and 0xff) * 0.59 + (c and 0xff) * 0.11; n++
                x += stepX
            }
            y += stepY
        }
        return if (n == 0) 0.0 else sum / n
    }
}
