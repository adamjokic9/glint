package app.adamtv.tv

import android.content.AppContext
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isBackPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.adamtv.tv.data.Accounts
import app.adamtv.tv.data.DiskCache
import app.adamtv.tv.data.Library
import app.adamtv.tv.data.Prefs
import app.adamtv.tv.data.XtreamApi
import app.adamtv.tv.desktop.AppDirs
import app.adamtv.tv.desktop.BackDispatcher
import app.adamtv.tv.desktop.FilePrefs
import app.adamtv.tv.desktop.KeyRepeat
import app.adamtv.tv.desktop.Toasts
import app.adamtv.tv.desktop.WindowState
import app.adamtv.tv.player.PlayerHost
import app.adamtv.tv.ui.AppRoot
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache as CoilDiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import kotlinx.coroutines.delay
import okio.Path.Companion.toOkioPath

private fun setup() {
    Prefs.init(AppContext)
    app.adamtv.tv.ui.loadTheme()
    DiskCache.init(AppContext)
    Accounts.init(AppContext)
    Library.init(AppContext)
    XtreamApi.userAgent = Prefs.userAgent.ifBlank { "AdamTV/1.0" }
    SingletonImageLoader.setSafe { ctx: PlatformContext ->
        ImageLoader.Builder(ctx)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { XtreamApi.http })) }
            .memoryCache { MemoryCache.Builder().maxSizePercent(ctx, 0.15).build() }
            .diskCache { CoilDiskCache.Builder().directory(AppDirs.cache.resolve("images").toOkioPath()).maxSizeBytes(200L * 1024 * 1024).build() }
            .build()
    }
}

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    setup()
    System.getenv("ADAMTV_SELFTEST")?.let { return SelfTest.run(it) }
    // CI only: a test playlist ("server|user|pass") from the mock server, so screenshots show real screens.
    System.getenv("ADAMTV_DEMO")?.split('|')?.takeIf { it.size == 3 && Accounts.list.isEmpty() }?.let { (s, u, p) ->
        Accounts.add(app.adamtv.tv.data.Account(java.util.UUID.randomUUID().toString(), "Test", app.adamtv.tv.data.Credentials(s, u, p)))
    }
    application {
        val state = rememberWindowState(size = DpSize(1280.dp, 760.dp), position = WindowPosition(Alignment.Center))
        WindowState.state = state
        Window(
            onCloseRequest = { PlayerHost.stop(); FilePrefs.flush(); exitApplication() },
            title = "ATV",
            icon = painterResource(R.mipmap.ic_launcher),
            state = state,
            onPreviewKeyEvent = { e ->
                (e.nativeKeyEvent as? java.awt.event.KeyEvent)?.let(KeyRepeat::track)
                when {
                    EasterEgg.onKey(e) -> true
                    e.key == Key.F11 && e.type == KeyEventType.KeyDown -> { WindowState.toggle(); true }
                    else -> false
                }
            },
            // Esc is the remote's Back when nothing on screen used it.
            onKeyEvent = { e ->
                if ((e.key == Key.Escape || e.key == Key.Back) && e.type == KeyEventType.KeyUp) {
                    if (!BackDispatcher.dispatch() && WindowState.isFullScreen) WindowState.toggle()
                    true
                } else false
            },
        ) {
            WindowState.window = window
            System.getenv("ADAMTV_SCREENSHOTS")?.let { dir -> LaunchedEffect(Unit) { Tour.run(window, java.io.File(dir)) } }
            Scaled {
                val focus = androidx.compose.ui.platform.LocalFocusManager.current
                Box(
                    Modifier.fillMaxSize()
                        .onPointerEvent(PointerEventType.Press) { if (it.buttons.isBackPressed) BackDispatcher.dispatch() }
                        // Arrow keys move between items like the remote's D-pad (Android does this by itself).
                        .onKeyEvent { e ->
                            if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                            val dir = when (e.key) {
                                Key.DirectionUp -> FocusDirection.Up
                                Key.DirectionDown -> FocusDirection.Down
                                Key.DirectionLeft -> FocusDirection.Left
                                Key.DirectionRight -> FocusDirection.Right
                                else -> return@onKeyEvent false
                            }
                            focus.moveFocus(dir)
                        }
                ) {
                    AppRoot()
                    ToastHost()
                    EasterEgg.Popup()
                }
            }
        }
    }
}

/**
 * The screens were laid out for a TV (960 × 540 dp). Scale them with the window so a big window
 * or full screen looks like the Fire Stick app, and a small window still fits.
 */
@Composable
private fun Scaled(content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val base = LocalDensity.current
        val scale = (maxWidth.value / 1100f).coerceIn(0.85f, 2.2f)
        CompositionLocalProvider(
            LocalDensity provides Density(base.density * scale, base.fontScale),
            androidx.compose.ui.platform.LocalConfiguration provides
                androidx.compose.ui.platform.Configuration((maxWidth.value / scale).toInt(), (maxHeight.value / scale).toInt()),
        ) { content() }
    }
}

@Composable
private fun ToastHost() {
    val msg = Toasts.message.value
    val serial = Toasts.serial.value
    LaunchedEffect(serial) { if (msg != null) { delay(2500); Toasts.message.value = null } }
    Box(Modifier.fillMaxSize().padding(bottom = 36.dp), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(msg != null, enter = fadeIn(), exit = fadeOut()) {
            BasicText(
                msg ?: "",
                Modifier.clip(RoundedCornerShape(50)).background(Color(0xEE1A2140)).padding(horizontal = 18.dp, vertical = 10.dp),
                style = TextStyle(color = Color.White, fontSize = 14.sp),
            )
        }
    }
}
