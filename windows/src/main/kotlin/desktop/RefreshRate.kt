package app.adamtv.tv.player

import app.adamtv.tv.desktop.WindowState

/**
 * On the Fire Stick this matches the TV's refresh rate to the video. On Windows the full-screen
 * players use it to put the window into real full screen, and to restore it afterwards.
 */
object RefreshRate {
    private var fullViews = 0
    fun enterFull() { if (fullViews++ == 0) WindowState.enterPlayerFullScreen() }
    fun exitFull() { fullViews = maxOf(0, fullViews - 1); if (fullViews == 0) WindowState.exitPlayerFullScreen() }
    fun onFrameRate(rate: Float) {}
    fun onStopped() {}
    fun onAppStopped() {}
    fun refresh() {}
}
