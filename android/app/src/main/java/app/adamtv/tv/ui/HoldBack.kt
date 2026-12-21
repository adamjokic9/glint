package app.adamtv.tv.ui

/**
 * Holding Back on the remote. MainActivity passes every Back press through here before the screen
 * sees it, so a hold works wherever the cursor is, even when nothing has focus.
 *
 * The whole rest of the press belongs to the hold once [action] has run. It used to be handled by
 * the focused view: full screen opened and took focus while Back was still down, so letting go
 * counted as a Back press there and closed it again straight away.
 */
object HoldBack {
    /** What a hold does on the current screen; returns false if there's nothing to do. */
    var action: (() -> Boolean)? = null
    private var fired = false

    /** Returns true if this Back event is part of a hold and must go no further. */
    fun onBack(down: Boolean, repeat: Int): Boolean {
        if (down && repeat == 0) { fired = false; return false }
        if (down) { if (!fired) fired = action?.invoke() ?: false; return fired }
        return fired.also { fired = false }
    }
}
