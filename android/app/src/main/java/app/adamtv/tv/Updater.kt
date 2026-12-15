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
import kotlinx.coroutines.Dispatchers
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

    /** Downloads the APK and opens the system installer. */
    suspend fun install(ctx: Context, info: UpdateInfo) {
        if (!canInstall(ctx)) {
            // Show the on-screen steps; the install continues by itself once it's allowed.
            needsPermission.value = info
            return
        }
        needsPermission.value = null
        val file = withContext(Dispatchers.IO) {
            try {
                val dir = File(ctx.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
                val out = File(dir, ASSET)
                progress.value = 0f
                XtreamApi.http.newCall(Request.Builder().url(info.apkUrl).build()).execute().use { resp ->
                    if (!resp.isSuccessful) throw Exception("HTTP ${resp.code}")
                    val body = resp.body!!
                    val total = body.contentLength().toFloat()
                    body.byteStream().use { input ->
                        out.outputStream().use { o ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                o.write(buf, 0, n)
                                done += n
                                if (total > 0) progress.value = done / total
                            }
                        }
                    }
                }
                out
            } catch (e: Exception) {
                message.value = "Download failed. Check your connection and try again."
                null
            } finally {
                progress.value = null
            }
        } ?: return
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
    }
}
