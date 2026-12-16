package app.adamtv.tv.desktop

import androidx.compose.ui.window.WindowPlacement
import java.io.File

/** The app window: full screen for the players (and F11), restored afterwards. */
object WindowState {
    var state: androidx.compose.ui.window.WindowState? = null
    private var before: WindowPlacement? = null

    val isFullScreen get() = state?.placement == WindowPlacement.Fullscreen

    fun enterPlayerFullScreen() {
        val s = state ?: return
        if (!autoFullScreen) return
        if (s.placement != WindowPlacement.Fullscreen) { before = s.placement; s.placement = WindowPlacement.Fullscreen }
    }

    fun exitPlayerFullScreen() {
        val s = state ?: return
        before?.let { s.placement = it }
        before = null
    }

    fun toggle() {
        val s = state ?: return
        if (s.placement == WindowPlacement.Fullscreen) { s.placement = before ?: WindowPlacement.Floating; before = null }
        else { before = s.placement; s.placement = WindowPlacement.Fullscreen }
    }

    /** Full-screen players take over the whole screen (like the Fire Stick). */
    var autoFullScreen = true
}

/** "Play with another app": VLC (or mpv / PotPlayer) when installed. */
object ExternalPlayer {
    private fun candidates(): List<File> {
        val pf = listOfNotNull(System.getenv("ProgramFiles"), System.getenv("ProgramFiles(x86)"), System.getenv("LOCALAPPDATA")?.let { "$it\\Programs" })
        return pf.flatMap { listOf(File(it, "VideoLAN\\VLC\\vlc.exe"), File(it, "DAUM\\PotPlayer\\PotPlayerMini64.exe"), File(it, "mpv\\mpv.exe")) } +
            listOf(File("/usr/bin/vlc"), File("/usr/bin/mpv"))
    }

    fun open(url: String, title: String): Boolean {
        val exe = candidates().firstOrNull { it.exists() } ?: run {
            Toasts.show("No other player found. Install VLC, or set Settings > Player > Play with to ATV.")
            return false
        }
        val args = if (exe.name.startsWith("vlc", true)) listOf(exe.path, "--meta-title=$title", url) else listOf(exe.path, url)
        return runCatching { ProcessBuilder(args).start(); true }.getOrDefault(false)
    }
}
