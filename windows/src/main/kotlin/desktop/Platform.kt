package app.adamtv.tv.desktop

import androidx.compose.ui.window.WindowPlacement
import java.io.File

/**
 * The app window: full screen for the players (and F11), restored afterwards. On Windows this is
 * borderless full screen done on the window itself (title bar and frame removed, then covering the
 * monitor), because Java's own full screen keeps the title bar on decorated windows.
 */
object WindowState {
    var state: androidx.compose.ui.window.WindowState? = null
    var window: java.awt.Window? = null
    private val windows = System.getProperty("os.name").startsWith("Windows")
    private var fullScreen = false
    private var auto = false
    private var savedStyle = 0
    private var savedRect: com.sun.jna.platform.win32.WinDef.RECT? = null
    private var before: WindowPlacement? = null

    val isFullScreen get() = fullScreen

    fun enterPlayerFullScreen() { if (autoFullScreen && !fullScreen) { set(true); auto = true } }
    fun exitPlayerFullScreen() { if (auto) set(false); auto = false }
    fun toggle() { set(!fullScreen); auto = false }

    /** Full-screen players take over the whole screen (like the Fire Stick). */
    var autoFullScreen = true

    private fun set(on: Boolean) {
        if (on == fullScreen) return
        val w = window
        if (windows && w != null && runCatching { win32(w, on) }.isSuccess) { fullScreen = on; return }
        val s = state ?: return
        if (on) { before = s.placement; s.placement = WindowPlacement.Fullscreen }
        else { s.placement = before ?: WindowPlacement.Floating; before = null }
        fullScreen = on
    }

    private fun win32(w: java.awt.Window, on: Boolean) {
        val u = com.sun.jna.platform.win32.User32.INSTANCE
        val hwnd = com.sun.jna.platform.win32.WinDef.HWND(com.sun.jna.Native.getWindowPointer(w))
        val GWL_STYLE = -16
        val WS_CAPTION = 0x00C00000; val WS_THICKFRAME = 0x00040000
        val SWP_NOZORDER = 0x0004; val SWP_FRAMECHANGED = 0x0020; val SWP_NOOWNERZORDER = 0x0200
        if (on) {
            savedStyle = u.GetWindowLong(hwnd, GWL_STYLE)
            savedRect = com.sun.jna.platform.win32.WinDef.RECT().also { u.GetWindowRect(hwnd, it) }
            u.SetWindowLong(hwnd, GWL_STYLE, savedStyle and (WS_CAPTION or WS_THICKFRAME).inv())
            // The monitor the window is on, in physical pixels.
            val mon = u.MonitorFromWindow(hwnd, com.sun.jna.platform.win32.WinUser.MONITOR_DEFAULTTONEAREST)
            val info = com.sun.jna.platform.win32.WinUser.MONITORINFO()
            u.GetMonitorInfo(mon, info)
            val r = info.rcMonitor
            u.SetWindowPos(hwnd, null, r.left, r.top, r.right - r.left, r.bottom - r.top, SWP_NOZORDER or SWP_NOOWNERZORDER or SWP_FRAMECHANGED)
        } else {
            u.SetWindowLong(hwnd, GWL_STYLE, savedStyle)
            val r = savedRect ?: return
            u.SetWindowPos(hwnd, null, r.left, r.top, r.right - r.left, r.bottom - r.top, SWP_NOZORDER or SWP_NOOWNERZORDER or SWP_FRAMECHANGED)
        }
    }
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
