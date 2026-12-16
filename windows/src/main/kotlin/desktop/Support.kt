package app.adamtv.tv.desktop

import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.WeakHashMap
import java.util.concurrent.Executors

/** Where ATV keeps its data: %LOCALAPPDATA%\ATV on Windows. */
object AppDirs {
    val root: File by lazy {
        val base = System.getenv("LOCALAPPDATA")?.let(::File)
            ?: System.getenv("XDG_DATA_HOME")?.let(::File)
            ?: File(System.getProperty("user.home"), ".local/share")
        val dirName = if (System.getProperty("os.name").startsWith("Windows")) "ATV" else "atv"
        File(System.getProperty("atv.home") ?: File(base, dirName).path).apply { mkdirs() }
    }
    val data: File by lazy { File(root, "data").apply { mkdirs() } }
    val cache: File by lazy { File(root, "cache").apply { mkdirs() } }
}

/**
 * SharedPreferences kept as one small JSON file per name. Values are typed so they read back the
 * same way the Android code wrote them. Writes go to disk on a background thread, in order.
 */
class FilePrefs private constructor(private val file: File) : SharedPreferences {
    private val map = HashMap<String, Any>()

    init {
        runCatching {
            if (file.exists()) {
                val root = Json.parseToJsonElement(file.readText()) as JsonObject
                for ((k, v) in root) decode(v)?.let { map[k] = it }
            }
        }
    }

    private fun decode(v: kotlinx.serialization.json.JsonElement): Any? {
        val o = v as? JsonObject ?: return null
        val t = o["t"]?.jsonPrimitive?.content ?: return null
        val x = o["v"] ?: return null
        return when (t) {
            "b" -> x.jsonPrimitive.booleanOrNull
            "i" -> x.jsonPrimitive.content.toIntOrNull()
            "l" -> x.jsonPrimitive.content.toLongOrNull()
            "f" -> x.jsonPrimitive.content.toFloatOrNull()
            "s" -> x.jsonPrimitive.content
            "S" -> (x as? JsonArray)?.map { it.jsonPrimitive.content }?.toSet()
            else -> null
        }
    }

    private fun encode(v: Any): JsonObject = when (v) {
        is Boolean -> JsonObject(mapOf("t" to JsonPrimitive("b"), "v" to JsonPrimitive(v)))
        is Int -> JsonObject(mapOf("t" to JsonPrimitive("i"), "v" to JsonPrimitive(v)))
        is Long -> JsonObject(mapOf("t" to JsonPrimitive("l"), "v" to JsonPrimitive(v)))
        is Float -> JsonObject(mapOf("t" to JsonPrimitive("f"), "v" to JsonPrimitive(v)))
        is Set<*> -> JsonObject(mapOf("t" to JsonPrimitive("S"), "v" to JsonArray(v.map { JsonPrimitive(it.toString()) })))
        else -> JsonObject(mapOf("t" to JsonPrimitive("s"), "v" to JsonPrimitive(v.toString())))
    }

    private fun save() {
        val text = synchronized(map) { JsonObject(map.mapValues { encode(it.value) }).toString() }
        writer.execute {
            runCatching {
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.writeText(text)
                if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
            }
        }
    }

    private inline fun <reified T> get(key: String): T? = synchronized(map) { map[key] as? T }
    override fun getBoolean(key: String, def: Boolean) = get<Boolean>(key) ?: def
    override fun getInt(key: String, def: Int) = get<Int>(key) ?: def
    override fun getLong(key: String, def: Long) = get<Long>(key) ?: get<Int>(key)?.toLong() ?: def
    override fun getFloat(key: String, def: Float) = get<Float>(key) ?: def
    override fun getString(key: String, def: String?) = get<String>(key) ?: def
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, def: Set<String>?) = (get<Set<*>>(key) as Set<String>?) ?: def
    override fun contains(key: String) = synchronized(map) { key in map }

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val changes = ArrayList<Pair<String, Any?>>()
        private var clear = false
        override fun putBoolean(key: String, v: Boolean) = apply { changes += key to v }
        override fun putInt(key: String, v: Int) = apply { changes += key to v }
        override fun putLong(key: String, v: Long) = apply { changes += key to v }
        override fun putFloat(key: String, v: Float) = apply { changes += key to v }
        override fun putString(key: String, v: String?) = apply { changes += key to v }
        override fun putStringSet(key: String, v: Set<String>?) = apply { changes += key to v?.toSet() }
        override fun remove(key: String) = apply { changes += key to null }
        override fun clear() = apply { clear = true }
        override fun commit(): Boolean { apply(); return true }
        override fun apply() {
            synchronized(map) {
                if (clear) map.clear()
                for ((k, v) in changes) if (v == null) map.remove(k) else map[k] = v
            }
            save()
        }
    }

    companion object {
        private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "prefs-writer").apply { isDaemon = false } }
        private val all = HashMap<String, FilePrefs>()
        fun get(name: String): FilePrefs = synchronized(all) {
            all.getOrPut(name) { FilePrefs(File(AppDirs.data, "$name.json")) }
        }
        /** Waits for pending writes (on exit). */
        fun flush() { runCatching { writer.submit {}.get() } }
    }
}

/** Short messages at the bottom of the window (Android's Toast). */
object Toasts {
    val message = mutableStateOf<String?>(null)
    private var n = 0L
    val serial = mutableStateOf(0L)
    fun show(text: String) {
        javax.swing.SwingUtilities.invokeLater { message.value = text; serial.value = ++n }
    }
}

/** Android's back stack of BackHandlers: the last enabled one added handles Back. */
object BackDispatcher {
    class Entry(val onBack: () -> Unit) { @Volatile var enabled = true }
    private val entries = ArrayList<Entry>()
    fun add(e: Entry) { entries.add(e) }
    fun remove(e: Entry) { entries.remove(e) }
    /** Returns false when nothing handled it. */
    fun dispatch(): Boolean {
        val e = entries.lastOrNull { it.enabled } ?: return false
        e.onBack()
        return true
    }
}

/** AWT doesn't report key repeats; count them here so "hold OK / hold Back" works like on the remote. */
object KeyRepeat {
    private val down = HashMap<Int, Int>()
    private val counts = WeakHashMap<Any, Int>()

    /** Called for every key event before anything else sees it. */
    fun track(e: java.awt.event.KeyEvent) {
        when (e.id) {
            java.awt.event.KeyEvent.KEY_PRESSED -> {
                val c = down[e.keyCode]
                val n = if (c == null) 0 else c + 1
                down[e.keyCode] = n
                counts[e] = n
            }
            java.awt.event.KeyEvent.KEY_RELEASED -> down.remove(e.keyCode)
        }
    }
    fun count(native: Any): Int = counts[native] ?: 0
}
