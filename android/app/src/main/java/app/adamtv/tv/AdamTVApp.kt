package app.adamtv.tv

import android.app.Application
import app.adamtv.tv.data.Accounts
import app.adamtv.tv.data.DiskCache
import app.adamtv.tv.data.Library
import app.adamtv.tv.data.Prefs
import app.adamtv.tv.data.XtreamApi
import app.adamtv.tv.player.PlayerHost
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache as CoilDiskCache
import coil.memory.MemoryCache

class AdamTVApp : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        app.adamtv.tv.ui.loadTheme()
        DiskCache.init(this)
        Accounts.init(this)
        Library.init(this)
        PlayerHost.init(this)
        app.adamtv.tv.data.Trending.builtInKey = BuildConfig.TMDB_KEY
        XtreamApi.userAgent = Prefs.userAgent.ifBlank { "AdamTV/1.0" }
    }

    /** Small caches: Fire Sticks have 1–2 GB of RAM shared with video decoding. */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient(XtreamApi.http)
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.12).build() }
        .diskCache { CoilDiskCache.Builder().directory(cacheDir.resolve("images")).maxSizeBytes(80L * 1024 * 1024).build() }
        .crossfade(false)
        .respectCacheHeaders(false)
        .build()
}
