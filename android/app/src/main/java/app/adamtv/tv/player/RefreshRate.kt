package app.adamtv.tv.player

import android.app.Activity
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import app.adamtv.tv.data.Prefs
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Refresh rate matching: switches the TV's HDMI output to a refresh rate that fits the video
 * (50 Hz for 25/50 fps channels, 59.94 Hz for 29.97/59.94, 23.976/24 Hz for films), so frames are
 * shown evenly instead of with judder. The resolution is never changed. Uses
 * WindowManager.LayoutParams.preferredDisplayModeId, which is how Fire TV documents mode switching.
 *
 * Setting (Prefs.matchFrameRate): "off", "fullscreen" (full-screen TV and movies, default) or
 * "always" (also the small preview in the guide). The TV goes black for a second or two when the
 * rate actually changes, so switching waits until a channel has settled, and going back to the
 * normal rate waits a few seconds so zapping doesn't flicker back and forth.
 */
object RefreshRate {
    private var activity: WeakReference<Activity>? = null
    private val main = Handler(Looper.getMainLooper())
    private var fullViews = 0
    private var fps = 0f
    private var requested = 0          // mode id we asked for (0 = none, system default)

    /** Standard broadcast/film rates; measured rates snap to the nearest of these. */
    private val standard = floatArrayOf(23.976f, 24f, 25f, 29.97f, 30f, 48f, 50f, 59.94f, 60f)

    fun attach(a: Activity) { activity = WeakReference(a) }

    /** A full-screen player (live or movie) appeared / went away. */
    fun enterFull() { fullViews++; schedule(SETTLE_MS) }
    fun exitFull() { fullViews = maxOf(0, fullViews - 1); schedule(RESTORE_MS) }

    /** The playing video's frame rate became known (0 = nothing playing / unknown). */
    fun onFrameRate(rate: Float) {
        val snapped = snap(rate)
        if (snapped == fps) return
        fps = snapped
        schedule(if (snapped > 0) SETTLE_MS else RESTORE_MS)
    }

    /** Playback stopped. */
    fun onStopped() { fps = 0f; schedule(RESTORE_MS) }

    /** The app went to the background: give the TV its normal mode back right away. */
    fun onAppStopped() { fps = 0f; main.removeCallbacksAndMessages(null); setMode(0) }

    /** Settings changed. */
    fun refresh() = schedule(0)

    fun snap(rate: Float): Float {
        if (rate < 10f || rate > 130f) return 0f
        val best = standard.minByOrNull { abs(it - rate) } ?: return 0f
        return if (abs(best - rate) / best < 0.012f) best else 0f
    }

    private fun schedule(delayMs: Long) {
        main.removeCallbacksAndMessages(null)
        main.postDelayed({ apply() }, delayMs)
    }

    private fun wanted(): Boolean = when (Prefs.matchFrameRate) {
        "always" -> fps > 0
        "fullscreen" -> fps > 0 && fullViews > 0
        else -> false
    }

    private fun apply() {
        if (!wanted()) { setMode(0); return }
        val a = activity?.get() ?: return
        @Suppress("DEPRECATION") val display: Display = a.windowManager.defaultDisplay ?: return
        val modeId = pick(display, fps) ?: return
        setMode(modeId)
    }

    /**
     * The best mode at the resolution the TV is set to now. Prefers an exact rate (23.976 stays
     * apart from 24, 59.94 from 60). Film (~24 fps) prefers 24 Hz itself; everything else prefers
     * 48–60 Hz (25 fps → 50 Hz, 29.97 → 59.94) so menus stay smooth. Null = no fitting mode.
     */
    private fun pick(display: Display, fps: Float): Int? {
        val cur = display.mode
        val modes = display.supportedModes.filter {
            it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight
        }
        val film = fps in 23.5f..24.5f
        data class Cand(val id: Int, val err: Float, val mult: Int, val rate: Float)
        val cands = modes.mapNotNull { m ->
            val r = m.refreshRate
            val k = (r / fps).roundToInt()
            if (k < 1) return@mapNotNull null
            val err = abs(r - k * fps) / r
            if (err > 0.0025f) null else Cand(m.modeId, err, k, r)
        }
        if (cands.isEmpty()) return null
        // Exact matches first (within 0.05%), then near ones (24 Hz for 23.976 if that's all there is).
        val exact = cands.filter { it.err < 0.0005f }.ifEmpty { cands }
        val best = exact.minWithOrNull(compareBy<Cand>(
            { if (film) 0 else if (it.rate in 47f..61f) 0 else 1 },
            { it.mult },
            { it.err },
        )) ?: return null
        // Already showing a fitting rate (e.g. a 50 fps channel on a 50 Hz TV): leave it alone.
        if (cands.any { it.id == cur.modeId } && exact.any { it.id == cur.modeId } &&
            (cur.refreshRate in 47f..61f || film)) return if (requested != 0) cur.modeId else null
        return best.id
    }

    private fun setMode(id: Int) {
        if (id == requested) return
        val a = activity?.get() ?: return
        if (Build.VERSION.SDK_INT < 23) return
        val w = a.window ?: return
        val lp = w.attributes
        lp.preferredDisplayModeId = id
        w.attributes = lp
        requested = id
    }

    private const val SETTLE_MS = 1200L
    private const val RESTORE_MS = 4000L
}
