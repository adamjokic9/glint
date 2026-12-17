@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.adamtv.tv.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.adamtv.tv.data.Prefs
import app.adamtv.tv.player.PlayerHost

// Android's video view. The Windows app has its own version of this file (windows/src/main/kotlin/desktop).

/**
 * Shows whatever PlayerHost is playing. [handoff]: this view takes over a live stream that was
 * already showing on another view (preview <-> full screen). Fire TV decoders often can't move to a
 * new surface mid-stream (picture freezes, sound carries on), so the stream restarts on this one.
 */
@Composable
fun PlayerSurface(modifier: Modifier = Modifier, player: androidx.media3.common.Player? = null, handoff: Boolean = false) {
    val target = player ?: PlayerHost.player
    val resize = when (Prefs.aspect) {
        "fill" -> AspectRatioFrameLayout.RESIZE_MODE_FILL
        "zoom" -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
    }
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                useController = false
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                setKeepContentOnPlayerReset(true)
                isFocusable = false
                isFocusableInTouchMode = false
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                this.player = target
                if (handoff) (videoSurfaceView as? android.view.SurfaceView)?.holder?.addCallback(object : android.view.SurfaceHolder.Callback {
                    override fun surfaceCreated(h: android.view.SurfaceHolder) { postDelayed({ PlayerHost.restartLiveOnNewSurface() }, 120) }
                    override fun surfaceChanged(h: android.view.SurfaceHolder, f: Int, w: Int, ht: Int) {}
                    override fun surfaceDestroyed(h: android.view.SurfaceHolder) {}
                })
            }
        },
        update = { it.resizeMode = resize; if (it.player !== target) it.player = target },
        onRelease = { it.player = null },
        modifier = modifier.background(Color.Black),
    )
}

/** Hands a stream to another installed player app (VLC, MX Player...). */
fun openExternal(ctx: Context, url: String, title: String): Boolean {
    if (Prefs.externalPlayer != "ask") return false
    val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), "video/*").putExtra("title", title)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try { ctx.startActivity(Intent.createChooser(i, "Play with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (e: Exception) { false }
}
