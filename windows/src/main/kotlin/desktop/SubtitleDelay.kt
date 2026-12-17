package app.adamtv.tv.player

import app.adamtv.tv.data.Prefs

/**
 * Subtitle and closed caption timing (same calls as the Fire Stick's SubtitleDelay). On Windows it
 * is mpv's own sub-delay: positive shows captions later, negative earlier.
 */
object SubtitleDelay {
    // Same key as the Fire Stick's Prefs.subtitleDelayMs (kept here so this builds before and after that lands).
    private var stored by Prefs.Pref("subtitleDelayMs", 0)

    const val STEP_MS = 250
    const val MAX_MS = 10_000

    val ms: Int get() = stored

    /** Sets the delay on every player and remembers it. Returns a short label for a toast. */
    fun set(ms: Int): String {
        val v = ms.coerceIn(-MAX_MS, MAX_MS)
        stored = v
        PlayerHost.allPlayers.toList().forEach { it.mpv?.set("sub-delay", (v / 1000.0).toString()) }
        return "Subtitle timing: ${label(v)}"
    }

    fun adjust(stepMs: Int) = set(ms + stepMs)

    /** "0.0 s", "+0.5 s (later)", "−1.25 s (earlier)". */
    fun label(ms: Int = this.ms): String {
        if (ms == 0) return "0.0 s"
        val s = Math.abs(ms) / 1000.0
        val num = if (ms % 100 == 0) "%.1f".format(s) else "%.2f".format(s)
        return if (ms > 0) "+$num s (later)" else "\u2212$num s (earlier)"
    }
}
