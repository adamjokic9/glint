package app.adamtv.tv

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.FileProvider
import app.adamtv.tv.data.XtreamApi
import app.adamtv.tv.data.obj
import app.adamtv.tv.data.s
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import okhttp3.Request
import java.io.File

data class UpdateInfo(val version: String, val code: Int, val apkUrl: String, val notes: String)

/** Checks the public GitHub release that CI publishes and installs a newer APK. */
object Updater {
    const val ASSET = "AdamTV-firestick.apk"
    val available = mutableStateOf<UpdateInfo?>(null)
    val progress = mutableStateOf<Float?>(null)   // download progress while installing
    val message = mutableStateOf<String?>(null)
    /** Waiting for "Install unknown apps" to be turned on for AdamTV. */
    val needsPermission = mutableStateOf<UpdateInfo?>(null)

    fun canInstall(ctx: Context) = Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    /** Fire OS often ignores the per-app link, so fall back to the main Settings screen. */
    fun openPermissionSettings(ctx: Context) {
        val tries = listOf(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")),
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (i in tries) {
            try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return } catch (_: Exception) {}
        }
    }

    val downloadLink get() = "https://github.com/${BuildConfig.UPDATE_REPO}/releases/latest/download/$ASSET"

    /** Tag "v0.2.57" means versionCode 57. */
    private fun codeOf(tag: String) = tag.substringAfterLast('.').filter { it.isDigit() }.toIntOrNull() ?: 0

    suspend fun check(): UpdateInfo? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "AdamTV-updater")
                .build()
            XtreamApi.http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) { message.value = "Couldn't reach the update server (${resp.code})."; return@withContext null }
                val root = Json.parseToJsonElement(resp.body!!.string()).obj()
                val tag = root.s("tag_name")
                val asset = (root?.get("assets") as? JsonArray)?.firstOrNull { it.obj().s("name") == ASSET }.obj()
                val code = codeOf(tag)
                val info = UpdateInfo(tag.removePrefix("v"), code, asset.s("browser_download_url").ifBlank { downloadLink }, root.s("body"))
                val newer = code > BuildConfig.VERSION_CODE && asset != null
                available.value = if (newer) info else null
                message.value = if (newer) null else "AdamTV is up to date."
                if (newer) info else null
            }
        } catch (e: Exception) {
            message.value = "Couldn't check for updates."
            null
        }
    }

    // Downloads run in an app-wide scope, so leaving a screen never cancels an update halfway.
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Deferred<File?>? = null
    private var jobCode = 0
    @Volatile private var showProgress = false

    private fun apkFile(ctx: Context, code: Int) = File(File(ctx.cacheDir, "updates"), "AdamTV-$code.apk")

    /** One shared download per version: a background prefetch and a press of Update reuse it. */
    private fun download(ctx: Context, info: UpdateInfo): Deferred<File?> {
        job?.let { if (jobCode == info.code && it.isActive) return it }
        val done = apkFile(ctx, info.code)
        if (done.exists() && done.length() > 0) return CompletableDeferred(done)
        jobCode = info.code
        return appScope.async(Dispatchers.IO) {
            val dir = done.parentFile!!.apply { mkdirs(); listFiles()?.forEach { it.delete() } }
            val part = File(dir, "download.part")
            try {
                XtreamApi.http.newCall(Request.Builder().url(info.apkUrl).build()).execute().use { resp ->
                    if (!resp.isSuccessful) throw Exception("HTTP ${resp.code}")
                    val body = resp.body!!
                    val total = body.contentLength().toFloat()
                    body.byteStream().use { input ->
                        part.outputStream().use { o ->
                            val buf = ByteArray(64 * 1024)
                            var got = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                o.write(buf, 0, n)
                                got += n
                                if (total > 0 && showProgress) progress.value = got / total
                            }
                        }
                    }
                }
                if (!part.renameTo(done)) throw Exception("rename")
                done
            } catch (e: Exception) {
                part.delete()
                null
            }
        }.also { job = it }
    }

    /** Fetch a newer version quietly in the background, so pressing Update opens the installer straight away. */
    fun prefetch(ctx: Context, info: UpdateInfo) { download(ctx.applicationContext, info) }

    /** One press of Update: download if needed, then open the installer. */
    fun start(ctx: Context, info: UpdateInfo) { appScope.launch { install(ctx, info) } }

    /** Downloads the APK (or reuses the prefetched one) and opens the system installer. */
    suspend fun install(ctx: Context, info: UpdateInfo) {
        if (!canInstall(ctx)) {
            // Show the on-screen steps; the install continues by itself once it's allowed.
            needsPermission.value = info
            return
        }
        needsPermission.value = null
        if (showProgress) return   // already on its way
        showProgress = true
        message.value = null
        progress.value = progress.value ?: 0f
        val file = try { download(ctx.applicationContext, info).await() } finally {
            showProgress = false
            progress.value = null
        }
        if (file == null) {
            job = null
            message.value = "Download failed. Check your connection and try again."
            return
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try { ctx.startActivity(intent) } catch (e: Exception) {
            message.value = "Couldn't open the installer. Use the Downloader link instead."
        }
    }
}
