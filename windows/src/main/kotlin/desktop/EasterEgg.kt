package app.adamtv.tv

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.adamtv.tv.desktop.AppDirs
import app.adamtv.tv.desktop.KeyRepeat
import app.adamtv.tv.player.Mpv
import java.io.File

/** Hidden easter egg: ↑ ↑ ↓ ↓ ← → ← → shows a photo popup with a sound. Keys still work as usual. */
object EasterEgg {
    private val combo = listOf(
        Key.DirectionUp, Key.DirectionUp, Key.DirectionDown, Key.DirectionDown,
        Key.DirectionLeft, Key.DirectionRight, Key.DirectionLeft, Key.DirectionRight,
    )
    private val recent = ArrayDeque<Key>()
    val showing = mutableStateOf(false)
    private var sound: Mpv? = null

    /** Sees every key first. Returns true when it used the key (only to close the popup). */
    fun onKey(e: KeyEvent): Boolean {
        if (showing.value) {
            if (e.type == KeyEventType.KeyUp && (e.key == Key.Enter || e.key == Key.NumPadEnter || e.key == Key.Escape || e.key == Key.Back)) close()
            return true
        }
        if (e.type != KeyEventType.KeyDown || KeyRepeat.count(e.nativeKeyEvent) > 0) return false
        recent.addLast(e.key)
        while (recent.size > combo.size) recent.removeFirst()
        if (recent.toList() == combo) { recent.clear(); show() }
        return false
    }

    private fun show() {
        showing.value = true
        // Easter egg sound (cowboy standoff clip Adam picked), played through mpv.
        runCatching {
            val f = File(AppDirs.cache, "egg.m4a")
            if (!f.exists()) EasterEgg::class.java.getResourceAsStream("/egg/egg.m4a")!!.use { i -> f.outputStream().use { i.copyTo(it) } }
            sound?.destroy()
            sound = Mpv(light = true, options = mapOf("vid" to "no")).also { it.command("loadfile", f.path) }
        }
    }

    fun close() {
        showing.value = false
        sound?.destroy(); sound = null
    }

    @Composable
    fun Popup() {
        if (!showing.value) return
        val photo = remember {
            EasterEgg::class.java.getResourceAsStream("/egg/egg.jpg")?.use { it.readBytes() }
                ?.let { org.jetbrains.skia.Image.makeFromEncoded(it).toComposeImageBitmap() }
        }
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.65f))
                .clickable(remember { MutableInteractionSource() }, null) { close() },
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.clip(RoundedCornerShape(22.dp)).background(Color(20, 26, 58, 240))
                    .border(1.5.dp, Color(139, 92, 246, 153), RoundedCornerShape(22.dp)).padding(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (photo != null) Image(photo, null, Modifier.width(260.dp).clip(RoundedCornerShape(14.dp)), contentScale = ContentScale.FillWidth)
                BasicText(
                    "Don't type that code in again partner",
                    Modifier.width(260.dp).padding(top = 12.dp, bottom = 2.dp),
                    style = TextStyle(
                        brush = Brush.horizontalGradient(listOf(Color(34, 211, 238), Color(167, 139, 250))),
                        fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                    ),
                )
                BasicText("Press Enter or Esc to close", style = TextStyle(color = Color.White.copy(alpha = 0.5f), fontSize = 11.sp))
            }
        }
    }
}
