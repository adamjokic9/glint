// Small stand-ins for the Android APIs the shared Fire Stick code uses, so those files compile
// unchanged for Windows. Only what the shared code calls is here.
package android.content

import app.adamtv.tv.desktop.AppDirs
import app.adamtv.tv.desktop.FilePrefs
import java.io.File

open class Context {
    companion object {
        const val MODE_PRIVATE = 0
    }
    val applicationContext: Context get() = this
    val filesDir: File get() = AppDirs.data
    val cacheDir: File get() = AppDirs.cache
    val packageName: String get() = "app.adamtv.tv"
    val packageManager = PackageManager()
    fun getSharedPreferences(name: String, mode: Int): SharedPreferences = FilePrefs.get(name)
    fun startActivity(intent: Intent) {}
}

/** The desktop app has a single context. */
object AppContext : Context()

class PackageManager {
    fun getLaunchIntentForPackage(pkg: String): Intent? = null
}

class Intent {
    fun addFlags(flags: Int): Intent = this
    companion object {
        const val FLAG_ACTIVITY_NEW_TASK = 0x10000000
        const val FLAG_ACTIVITY_CLEAR_TASK = 0x00008000
    }
}

interface SharedPreferences {
    fun getBoolean(key: String, def: Boolean): Boolean
    fun getInt(key: String, def: Int): Int
    fun getLong(key: String, def: Long): Long
    fun getFloat(key: String, def: Float): Float
    fun getString(key: String, def: String?): String?
    fun getStringSet(key: String, def: Set<String>?): Set<String>?
    fun contains(key: String): Boolean
    fun edit(): Editor

    interface Editor {
        fun putBoolean(key: String, v: Boolean): Editor
        fun putInt(key: String, v: Int): Editor
        fun putLong(key: String, v: Long): Editor
        fun putFloat(key: String, v: Float): Editor
        fun putString(key: String, v: String?): Editor
        fun putStringSet(key: String, v: Set<String>?): Editor
        fun remove(key: String): Editor
        fun clear(): Editor
        fun apply()
        fun commit(): Boolean
    }
}
