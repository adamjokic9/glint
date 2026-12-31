package app.adamtv.tv.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import java.security.MessageDigest
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** Every user preference. Backed by SharedPreferences and observable from Compose. */
object Prefs {
    lateinit var sp: SharedPreferences
        private set

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    }

    class Pref<T>(val key: String, val def: T) : ReadWriteProperty<Any?, T> {
        private var state: MutableState<T>? = null
        @Suppress("UNCHECKED_CAST")
        private fun load(): T = when (def) {
            is Boolean -> sp.getBoolean(key, def)
            is Int -> sp.getInt(key, def)
            is Float -> sp.getFloat(key, def)
            is String -> sp.getString(key, def)
            is Set<*> -> sp.getStringSet(key, def as Set<String>)?.toSet()
            is List<*> -> sp.getString(key, null)?.let { s -> if (s.isEmpty()) emptyList() else s.split('\u0001') } ?: def
            else -> def
        } as T
        private fun st(): MutableState<T> = state ?: mutableStateOf(load()).also { state = it }
        override fun getValue(thisRef: Any?, property: KProperty<*>): T = st().value
        @Suppress("UNCHECKED_CAST")
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            st().value = value
            sp.edit().apply {
                when (value) {
                    is Boolean -> putBoolean(key, value)
                    is Int -> putInt(key, value)
                    is Float -> putFloat(key, value)
                    is String -> putString(key, value)
                    is Set<*> -> putStringSet(key, value as Set<String>)
                    is List<*> -> putString(key, value.joinToString("\u0001"))
                }
            }.apply()
        }
    }

    // General
    var startupScreen by Pref("startupScreen", "live")
    var autoplayLast by Pref("autoplayLast", false)
    var refreshOnStart by Pref("refreshOnStart", true)
    var timeFormat by Pref("timeFormat", "system")   // system | h12 | h24
    /** Automatic updates while the app is open, in hours (0 = off). */
    var playlistRefreshHours by Pref("playlistRefreshHours", 0)
    var epgRefreshHours by Pref("epgRefreshHours", 12)  // the guide is also fetched fresh every time the app starts

    /** Colour theme: "Name|BG|HI1|HI2|TEXT" (hex), empty = Ocean. */
    var theme by Pref("theme", "")

    // Live TV
    var streamFormat by Pref("streamFormat", "ts")   // ts | m3u8
    var channelSort by Pref("channelSort", "provider") // provider | name | number
    var showNumbers by Pref("showNumbers", true)
    var showLogos by Pref("showLogos", true)
    var showProgress by Pref("showProgress", true)
    var showBadges by Pref("showBadges", true)
    var hiddenCategories by Pref("hiddenCategories", emptySet<String>()) // "live:12", "vod:7", "series:3"
    var categoryOrder by Pref("categoryOrder", emptyList<String>())
    var lastChannel by Pref("lastChannel", "")

    // Movies / Series sort: default | added | yearNew | yearOld | rating | az | za
    var movieSort by Pref("movieSort", "default")
    var seriesSort by Pref("seriesSort", "default")
    /** "Trending in <country>" row at the top of Movies and Series (needs the user's own TMDB key). */
    var showTrending by Pref("showTrending", true)
    var tmdbKey by Pref("tmdbKey", "")
    var trendingRegion by Pref("trendingRegion", "CA")
    /** Extra rows per streaming service: netflix, prime. */
    var trendingServices by Pref("trendingServices", setOf("netflix", "prime"))
    /** Netflix-style preview at the top of Movies/Series: resting on a poster plays its trailer. */
    var trailerPreviews by Pref("trailerPreviews", true)
    var trailerSound by Pref("trailerSound", false)

    // Sports: leagues switched off are hidden and never downloaded.
    var sportsOff by Pref("sportsOff", emptySet<String>())
    /** Favourite teams, "league:teamId". */
    var sportsFavorites by Pref("sportsFavorites", emptySet<String>())
    /** Games with a reminder (JSON list of SportsGame). */
    var sportsReminders by Pref("sportsReminders", "")
    /** Alerts in any tab: favorites (your teams start or are close) | all (close games anywhere too) | off. */
    var sportsAlerts by Pref("sportsAlerts", "favorites")
    /** Personal TheSportsDB key for OHL/QMJHL (empty = free key). */
    var sportsDbKey by Pref("sportsDbKey", "")
    /** League logo URLs from the score feeds, "league|url". */
    var sportsLeagueLogos by Pref("sportsLeagueLogos", emptySet<String>())

    // Guide
    var epgShiftHours by Pref("epgShiftHours", 0f)
    var guideHours by Pref("guideHours", 2)

    // Player
    var bufferSeconds by Pref("bufferSeconds", 10)
    /** How much of the live channel being watched is kept for rewinding, in minutes (0 = off). */
    var rewindMinutes by Pref("rewindMinutes", 30)
    var aspect by Pref("aspect", "fit")          // fit | fill | zoom
    var audioLanguage by Pref("audioLanguage", "")
    var subtitleLanguage by Pref("subtitleLanguage", "")
    var subtitlesOn by Pref("subtitlesOn", false)
    /** Subtitle / closed caption timing in ms: + shows them later, - earlier. */
    var subtitleDelayMs by Pref("subtitleDelayMs", 0)
    var userAgent by Pref("userAgent", "")
    var externalPlayer by Pref("externalPlayer", "builtin") // builtin | ask
    var seekBack by Pref("seekBack", 10)
    var seekForward by Pref("seekForward", 30)
    var tunneling by Pref("tunneling", false)
    var matchFrameRate by Pref("matchFrameRate", "fullscreen") // off | fullscreen | always
    /** Multiview, full screen + small: where the small screen sits (0-2 top left/middle/right, 3-5 bottom). */
    var multiSmallSpot by Pref("multiSmallSpot", 4)
    /** ...and whether it is the bigger of its two sizes. */
    var multiSmallBigger by Pref("multiSmallBigger", false)

    // Parental
    var pinHash by Pref("pinHash", "")
    var lockedCategories by Pref("lockedCategories", emptySet<String>())
    var lockAdult by Pref("lockAdult", false)
    /** Unlocked for this run of the app after entering the PIN once. */
    val unlocked = mutableStateOf(false)

    // Accounts / updates
    var activeAccount by Pref("activeAccount", "")
    var lastUpdateCheck by Pref("lastUpdateCheck", 0)

    val hasPin get() = pinHash.isNotEmpty()
    private fun hash(pin: String) = MessageDigest.getInstance("SHA-256").digest("adamtv:$pin".toByteArray())
        .joinToString("") { "%02x".format(it) }
    fun setPin(pin: String) { pinHash = if (pin.isEmpty()) "" else hash(pin); unlocked.value = false }
    fun checkPin(pin: String) = hash(pin) == pinHash

    private val adult = Regex("""(?i)\b(adult|xxx|18\+|porn)""")
    fun looksAdult(name: String) = adult.containsMatchIn(name)

    fun isLocked(key: String, name: String): Boolean {
        if (!hasPin || unlocked.value) return false
        return key in lockedCategories || (lockAdult && looksAdult(name))
    }
    fun isHidden(key: String) = key in hiddenCategories

    /** Categories in the user's order for a kind (live, vod, series). */
    fun ordered(kind: String, cats: List<Category>): List<Category> {
        val order = categoryOrder
        if (order.isEmpty()) return cats
        val rank = order.withIndex().associate { it.value to it.index }
        return cats.withIndex().sortedBy { rank["$kind:${it.value.id}"] ?: (100_000 + it.index) }.map { it.value }
    }

    /** Moves a group up (-1) or down (+1) past its visible neighbour. */
    fun moveCategory(kind: String, all: List<Category>, id: String, delta: Int) {
        val keys = ordered(kind, all).map { "$kind:${it.id}" }.toMutableList()
        val vis = keys.filter { !isHidden(it) }
        val me = "$kind:$id"
        val vi = vis.indexOf(me)
        val other = vis.getOrNull(vi + delta) ?: return
        java.util.Collections.swap(keys, keys.indexOf(me), keys.indexOf(other))
        categoryOrder = categoryOrder.filter { !it.startsWith("$kind:") } + keys
    }

    fun visible(kind: String, cats: List<Category>) = ordered(kind, cats).filter { !isHidden("$kind:${it.id}") }

    fun resetAll() {
        sp.edit().clear().apply()
    }
}
