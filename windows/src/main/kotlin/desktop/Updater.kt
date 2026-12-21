package app.adamtv.tv

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import app.adamtv.tv.data.XtreamApi
import app.adamtv.tv.data.obj
import app.adamtv.tv.data.s
import app.adamtv.tv.desktop.AppDirs
import app.adamtv.tv.desktop.FilePrefs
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
import kotlin.system.exitProcess

data class UpdateInfo(val version: String, val code: Int, val apkUrl: String, val notes: String)

/**
 * Checks the public GitHub release that CI publishes and installs a newer ATV for Windows.
 * Same calls as the Fire Stick updater; the download is the Windows installer (.msi).
 */
object Updater {
    const val ASSET = "AdamTV-windows.msi"
    val available = mutableStateOf<UpdateInfo?>(null)
    val progress = mutableStateOf<Float?>(null)
    val message = mutableStateOf<String?>(null)
    /** Never needed on Windows (the Fire Stick asks for "Install unknown apps"). */
    val needsPermission = mutableStateOf<UpdateInfo?>(null)

    fun canInstall(ctx: Context) = true
    fun openPermissionSettings(ctx: Context) {}

    val downloadLink get() = "https://github.com/${BuildConfig.UPDATE_REPO}/releases/latest/download/$ASSET"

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
                message.value = if (newer) null else "ATV is up to date."
                if (newer) info else null
            }
        } catch (e: Exception) {
            message.value = "Couldn't check for updates."
            null
        }
    }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Deferred<File?>? = null
    private var jobCode = 0
    @Volatile private var showProgress = false

    private fun msiFile(code: Int) = File(File(AppDirs.cache, "updates"), "ATV-$code.msi")

    private fun download(info: UpdateInfo): Deferred<File?> {
        job?.let { if (jobCode == info.code && it.isActive) return it }
        val done = msiFile(info.code)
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
                            val buf = ByteArray(256 * 1024)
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

    fun prefetch(ctx: Context, info: UpdateInfo) { download(info) }

    fun start(ctx: Context, info: UpdateInfo) { appScope.launch { install(info) } }

    /** Downloads the installer (or reuses the prefetched one), runs it and reopens ATV afterwards. */
    suspend fun install(info: UpdateInfo) {
        if (showProgress) return
        showProgress = true
        message.value = null
        progress.value = progress.value ?: 0f
        val file = try { download(info).await() } finally {
            showProgress = false
            progress.value = null
        }
        if (file == null) {
            job = null
            message.value = "Download failed. Check your connection and try again."
            return
        }
        if (!System.getProperty("os.name").startsWith("Windows")) { message.value = "Downloaded to ${file.path}"; return }
        // ATV has to be closed while Windows replaces its files: a small script waits for the
        // installer, then starts the new version.
        val exe = System.getProperty("jpackage.app-path") ?: ""
        val script = File(file.parentFile, "update.cmd")
        script.writeText(
            "@echo off\r\n" +
                "timeout /t 2 /nobreak >nul\r\n" +
                "msiexec /i \"${file.path}\" /passive /norestart\r\n" +
                (if (exe.isNotBlank()) "start \"\" \"$exe\"\r\n" else "")
        )
        try {
            ProcessBuilder("cmd", "/c", "start", "/min", "", script.path).start()
            FilePrefs.flush()
            exitProcess(0)
        } catch (e: Exception) {
            message.value = "Couldn't start the installer. Download it from $downloadLink"
        }
    }
}
