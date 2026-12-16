package app.adamtv.tv.player

import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.io.File

/** The parts of libmpv's C API that ATV uses (client.h + render.h, software rendering). */
@Suppress("FunctionName")
interface MpvLib : Library {
    fun mpv_create(): Pointer?
    fun mpv_initialize(h: Pointer): Int
    fun mpv_terminate_destroy(h: Pointer)
    fun mpv_set_option_string(h: Pointer, name: String, value: String): Int
    fun mpv_set_property_string(h: Pointer, name: String, value: String): Int
    fun mpv_get_property_string(h: Pointer, name: String): Pointer?
    fun mpv_free(p: Pointer)
    fun mpv_command(h: Pointer, args: Array<String?>): Int
    fun mpv_command_async(h: Pointer, reply: Long, args: Array<String?>): Int
    fun mpv_observe_property(h: Pointer, reply: Long, name: String, format: Int): Int
    fun mpv_wait_event(h: Pointer, timeout: Double): Pointer
    fun mpv_wakeup(h: Pointer)
    fun mpv_error_string(error: Int): String

    fun mpv_render_context_create(res: PointerByReference, h: Pointer, params: Pointer): Int
    fun mpv_render_context_set_update_callback(ctx: Pointer, cb: UpdateCallback?, data: Pointer?)
    fun mpv_render_context_update(ctx: Pointer): Long
    fun mpv_render_context_render(ctx: Pointer, params: Pointer): Int
    fun mpv_render_context_free(ctx: Pointer)

    fun interface UpdateCallback : Callback { fun invoke(data: Pointer?) }

    companion object {
        const val FORMAT_FLAG = 3
        const val FORMAT_INT64 = 4
        const val FORMAT_DOUBLE = 5

        const val EVENT_SHUTDOWN = 1
        const val EVENT_START_FILE = 6
        const val EVENT_END_FILE = 7
        const val EVENT_FILE_LOADED = 8
        const val EVENT_VIDEO_RECONFIG = 17
        const val EVENT_PLAYBACK_RESTART = 21
        const val EVENT_PROPERTY_CHANGE = 22

        const val END_EOF = 0
        const val END_ERROR = 4

        const val RENDER_INVALID = 0
        const val RENDER_API_TYPE = 1
        const val RENDER_SW_SIZE = 17
        const val RENDER_SW_FORMAT = 18
        const val RENDER_SW_STRIDE = 19
        const val RENDER_SW_POINTER = 20
        const val RENDER_UPDATE_FRAME = 1L

        /** null when libmpv is missing (the error shows in the player). */
        val lib: MpvLib? by lazy {
            // Packaged app: libmpv-2.dll sits in the app's resources folder.
            System.getProperty("compose.application.resources.dir")?.let { dir ->
                System.setProperty("jna.library.path", listOfNotNull(System.getProperty("jna.library.path"), dir).joinToString(File.pathSeparator))
            }
            val names = if (System.getProperty("os.name").startsWith("Windows")) listOf("libmpv-2", "mpv-2", "mpv") else listOf("mpv")
            names.firstNotNullOfOrNull { n -> runCatching { Native.load(n, MpvLib::class.java) }.getOrNull() }
        }
    }
}

/**
 * Builds a C array of mpv_render_param { int type; void* data; } entries, ended by INVALID.
 * Each entry takes 16 bytes on 64-bit Windows/Linux.
 */
private class RenderParams(vararg entries: Pair<Int, Pointer?>) {
    val mem = Memory(16L * (entries.size + 1)).apply { clear() }
    init {
        entries.forEachIndexed { i, (type, data) ->
            mem.setInt(16L * i, type)
            mem.setPointer(16L * i + 8, data)
        }
    }
}

/**
 * One mpv instance drawing into memory (mpv's software renderer). Frames are rendered on a
 * thread of their own straight into a Skia bitmap at the size the screen shows them, then
 * handed to Compose, so menus and overlays draw on top of the video like on the Fire Stick.
 */
class Mpv(light: Boolean, options: Map<String, String>) {
    private val lib = MpvLib.lib ?: throw IllegalStateException("libmpv not found")
    val handle: Pointer = lib.mpv_create() ?: throw IllegalStateException("mpv_create failed")
    private var render: Pointer? = null
    @Volatile private var alive = true

    // Frames: rendered into `back`, then swapped with `front` under the lock.
    private val lock = Object()
    private var front: Bitmap? = null
    private var back: Bitmap? = null
    @Volatile private var wantW = 0
    @Volatile private var wantH = 0
    @Volatile private var dirty = false
    private val wake = Object()
    /** Bumped after each new frame; the video view redraws when it changes. */
    val frames = androidx.compose.runtime.mutableLongStateOf(0L)

    /** mpv events, on mpv's event thread. */
    var onEvent: (id: Int, err: Int, data: Pointer?) -> Unit = { _, _, _ -> }

    private val updateCb = MpvLib.UpdateCallback { synchronized(wake) { dirty = true; (wake as Object).notifyAll() } }

    init {
        val base = mapOf(
            "vo" to "libmpv",
            "hwdec" to "auto-copy",
            "config" to "no",
            "terminal" to "no",
            "osc" to "no",
            "input-default-bindings" to "no",
            "input-vo-keyboard" to "no",
            "load-scripts" to "no",
            "ytdl" to "no",
            "idle" to "yes",
            "keep-open" to "no",
            "audio-client-name" to "ATV",
            "network-timeout" to "20",
            "cache" to "yes",
            "demuxer-max-back-bytes" to "8MiB",
            "demuxer-max-bytes" to if (light) "16MiB" else "150MiB",
            "video-sync" to "audio",
            "sub-auto" to "no",
        )
        for ((k, v) in base + options) lib.mpv_set_option_string(handle, k, v)
        check(lib.mpv_initialize(handle) >= 0) { "mpv_initialize failed" }

        val api = Memory(3).apply { setString(0, "sw", "ASCII") }
        val params = RenderParams(MpvLib.RENDER_API_TYPE to api)
        val ref = PointerByReference()
        check(lib.mpv_render_context_create(ref, handle, params.mem) >= 0) { "mpv render context failed" }
        render = ref.value
        lib.mpv_render_context_set_update_callback(render!!, updateCb, null)

        Thread({ eventLoop() }, "mpv-events").apply { isDaemon = true; start() }
        Thread({ renderLoop() }, "mpv-render").apply { isDaemon = true; priority = Thread.MAX_PRIORITY - 1; start() }
    }

    private fun eventLoop() {
        while (alive) {
            val ev = lib.mpv_wait_event(handle, 1.0)
            val id = ev.getInt(0)
            if (id == 0) continue
            if (id == MpvLib.EVENT_SHUTDOWN) break
            runCatching { onEvent(id, ev.getInt(4), ev.getPointer(16)) }
        }
    }

    private val swFormat = Memory(5).apply { setString(0, "bgr0", "ASCII") }
    private val swSize = Memory(8)
    private val swStride = Memory(8)

    private val renderLock = Object()

    private fun renderLoop() {
        while (alive) {
            synchronized(wake) {
                while (alive && !dirty) (wake as Object).wait(250)
                dirty = false
            }
            synchronized(renderLock) { if (alive) renderOnce() }
        }
    }

    private fun renderOnce() {
        val ctx = render ?: return
        val flags = lib.mpv_render_context_update(ctx)
        val w = wantW; val h = wantH
        val sizeChanged = w > 0 && h > 0 && (back == null || back!!.width != w || back!!.height != h)
        if (flags and MpvLib.RENDER_UPDATE_FRAME == 0L && !sizeChanged) return
        if (w <= 0 || h <= 0) {
            // No view on screen: still let mpv go through its frames, but at a postage-stamp size.
            renderInto(ctx, scratch, 16, 16)
            return
        }
        if (sizeChanged) {
            back?.close()
            // Rows padded to 64 bytes for mpv's fast path.
            back = Bitmap().apply { allocPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.OPAQUE), (w * 4 + 63) / 64 * 64) }
        }
        val b = back!!
        renderInto(ctx, b, w, h)
        b.notifyPixelsChanged()
        synchronized(lock) { val t = front; front = b; back = t }
        frames.longValue = frames.longValue + 1
    }

    private val scratch: Bitmap by lazy { Bitmap().apply { allocPixels(ImageInfo(16, 16, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)) } }

    private fun renderInto(ctx: Pointer, b: Bitmap, w: Int, h: Int) {
        val addr = b.peekPixels()?.addr ?: return
        swSize.setInt(0, w); swSize.setInt(4, h)
        swStride.setLong(0, b.rowBytes.toLong())
        val params = RenderParams(
            MpvLib.RENDER_SW_SIZE to swSize,
            MpvLib.RENDER_SW_FORMAT to swFormat,
            MpvLib.RENDER_SW_STRIDE to swStride,
            MpvLib.RENDER_SW_POINTER to Pointer(addr),
        )
        lib.mpv_render_context_render(ctx, params.mem)
    }

    /** The view's size in pixels; frames are rendered at this size (capped for speed). */
    fun setViewSize(w: Int, h: Int) {
        var tw = w; var th = h
        val max = 2560
        if (tw > max) { th = th * max / tw; tw = max }
        if (tw != wantW || th != wantH) {
            wantW = tw; wantH = th
            synchronized(wake) { dirty = true; (wake as Object).notifyAll() }
        }
    }

    /** Runs [draw] with the latest frame (or null) while it can't be replaced. */
    fun <T> withFrame(draw: (Bitmap?) -> T): T = synchronized(lock) { draw(front) }

    fun clearFrame() = synchronized(lock) { front?.close(); front = null; frames.longValue = frames.longValue + 1 }

    fun command(vararg args: String) { if (alive) lib.mpv_command_async(handle, 0, arrayOf(*args, null)) }
    fun commandSync(vararg args: String): Int = if (alive) lib.mpv_command(handle, arrayOf(*args, null)) else -1
    fun set(name: String, value: String) { if (alive) lib.mpv_set_property_string(handle, name, value) }
    fun get(name: String): String? {
        if (!alive) return null
        val p = lib.mpv_get_property_string(handle, name) ?: return null
        return try { p.getString(0, "UTF-8") } finally { lib.mpv_free(p) }
    }
    fun double(name: String): Double? = get(name)?.toDoubleOrNull()
    fun observe(name: String, format: Int) = lib.mpv_observe_property(handle, 0, name, format)
    fun errorString(code: Int): String = runCatching { lib.mpv_error_string(code) }.getOrDefault("error $code")

    /** Stops everything. Safe to call from any thread; the heavy part runs in the background. */
    fun destroy() {
        if (!alive) return
        alive = false
        synchronized(wake) { (wake as Object).notifyAll() }
        Thread({
            runCatching { lib.mpv_command(handle, arrayOf("stop", null)) }
            synchronized(renderLock) {
            render?.let { r -> lib.mpv_render_context_set_update_callback(r, null, null); lib.mpv_render_context_free(r) }
            render = null
            }
            lib.mpv_terminate_destroy(handle)
            synchronized(lock) { front?.close(); front = null; back?.close(); back = null }
        }, "mpv-destroy").apply { isDaemon = true; start() }
    }
}
