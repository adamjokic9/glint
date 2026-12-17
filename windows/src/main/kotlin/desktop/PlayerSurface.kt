package app.adamtv.tv.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import app.adamtv.tv.data.Prefs
import app.adamtv.tv.player.MpvPlayer
import app.adamtv.tv.player.PlayerHost
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect

/**
 * Shows whatever the player is playing (PlayerHost's by default). mpv renders each frame at this
 * view's size, so this only has to draw it; menus and badges draw on top like any other UI.
 */
@Composable
fun PlayerSurface(modifier: Modifier = Modifier, player: MpvPlayer? = null, @Suppress("UNUSED_PARAMETER") handoff: Boolean = false) {
    val target = player ?: PlayerHost.player
    val mpv = target.mpv
    LaunchedEffect(target, Prefs.aspect) { target.setAspect(Prefs.aspect) }
    Canvas(
        modifier.background(Color.Black).onSizeChanged { mpv?.setViewSize(it.width, it.height) }
    ) {
        if (mpv == null) return@Canvas
        mpv.frames.longValue  // redraw on every new frame
        mpv.withFrame { bmp ->
            if (bmp == null || bmp.isClosed) return@withFrame
            val img = Image.makeFromBitmap(bmp)
            try {
                drawIntoCanvas { c ->
                    // The frame is rendered at (about) this size already; scale only if it was capped.
                    val dst = Rect.makeWH(size.width, size.height)
                    c.nativeCanvas.drawImageRect(img, Rect.makeWH(bmp.width.toFloat(), bmp.height.toFloat()), dst,
                        FilterMipmap(FilterMode.LINEAR, MipmapMode.NONE), null, true)
                }
            } finally { img.close() }
        }
    }
}

/** Hands a stream to VLC or another player when Settings > Player > "Ask" is chosen. */
fun openExternal(ctx: android.content.Context, url: String, title: String): Boolean {
    if (Prefs.externalPlayer != "ask") return false
    return app.adamtv.tv.desktop.ExternalPlayer.open(url, title)
}
