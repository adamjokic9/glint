package app.adamtv.tv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.awt.Rectangle
import java.awt.Robot
import java.awt.event.KeyEvent
import java.io.File
import javax.imageio.ImageIO
import kotlin.system.exitProcess

/**
 * CI only (ADAMTV_SCREENSHOTS=<folder>): walks through the main screens with the keyboard, like
 * the remote would, and saves a screenshot of each, so a build can be checked by looking at it.
 */
object Tour {
    suspend fun run(window: java.awt.Window, dir: File): Unit = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val robot = Robot()
        fun shot(name: String) {
            val b = window.graphicsConfiguration.bounds  // the whole screen, so full screen shows as it is
            val img = robot.createScreenCapture(Rectangle(b.x, b.y, b.width, b.height))
            ImageIO.write(img, "png", File(dir, "$name.png"))
        }
        fun key(code: Int, times: Int = 1) = repeat(times) { robot.keyPress(code); robot.delay(40); robot.keyRelease(code); robot.delay(250) }
        window.toFront(); window.requestFocus()
        delay(14_000)
        shot("1-start")
        // Into the groups and channels, then the live preview's full screen.
        key(KeyEvent.VK_RIGHT); delay(1500); shot("2-groups")
        key(KeyEvent.VK_RIGHT); delay(1500); key(KeyEvent.VK_DOWN, 2); delay(3000); shot("3-channels")
        key(KeyEvent.VK_ENTER); delay(800); key(KeyEvent.VK_ENTER); delay(5000); shot("4-fullscreen")
        key(KeyEvent.VK_ENTER); delay(1500); shot("5-fullscreen-controls")
        key(KeyEvent.VK_ESCAPE); delay(600); key(KeyEvent.VK_ESCAPE); delay(2500); shot("6-back")
        // Other sections from the left menu (Esc back to the menu, ▼ and OK).
        key(KeyEvent.VK_ESCAPE); delay(800)
        for (name in listOf("7-movies", "8-series", "9-history", "10-settings")) {
            key(KeyEvent.VK_DOWN); key(KeyEvent.VK_ENTER); delay(3500); shot(name)
            key(KeyEvent.VK_ESCAPE); delay(600)
        }
        key(KeyEvent.VK_UP, 6); key(KeyEvent.VK_ENTER); delay(4000); shot("11-sports")
        exitProcess(0)
    }
}
