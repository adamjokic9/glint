package app.adamtv.tv.ui

import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A colour theme: background, two highlights (gradients, selection, progress) and text. Same presets as the Mac app. */
data class Palette(val name: String, val bg: Color, val hi1: Color, val hi2: Color, val text: Color)

private fun hex(h: String) = Color(("FF" + h.removePrefix("#")).toLong(16))
fun Color.toHex(): String = "%06X".format(toArgb() and 0xFFFFFF)
fun parseHex(h: String): Color? = h.removePrefix("#").takeIf { it.length == 6 && it.all { c -> c.isLetterOrDigit() } }
    ?.let { runCatching { hex(it) }.getOrNull() }

val Presets = listOf(
    Palette("Ocean", hex("070A18"), hex("5EE7FF"), hex("6D5BFF"), hex("FFFFFF")),
    Palette("Sunset", hex("140A0E"), hex("FFB36B"), hex("FF4F8B"), hex("FFFFFF")),
    Palette("Emerald", hex("06120E"), hex("4CF2B0"), hex("1E9BFF"), hex("FFFFFF")),
    Palette("Crimson", hex("12070A"), hex("FF7A7A"), hex("C2183A"), hex("FFFFFF")),
    Palette("Gold", hex("0F0D07"), hex("FFE08A"), hex("E0A526"), hex("FFFFFF")),
    Palette("Violet", hex("0D0716"), hex("E59CFF"), hex("7B3CFF"), hex("FFFFFF")),
    Palette("Mono", hex("0B0B0C"), hex("E6E6E6"), hex("8A8A8A"), hex("FFFFFF")),
    Palette("Light", hex("EEF1F6"), hex("2D7BFF"), hex("7A4DFF"), hex("10131A")),
)

/** Loads the saved theme (call once at start-up). */
fun loadTheme() {
    val parts = app.adamtv.tv.data.Prefs.theme.split('|')
    val cols = parts.drop(1).mapNotNull { parseHex(it) }
    C.palette.value = if (parts.size == 5 && cols.size == 4) Palette(parts[0], cols[0], cols[1], cols[2], cols[3])
    else Presets.firstOrNull { it.name == parts[0] } ?: Presets[0]
}

/** Switches the whole app to [p] at once and remembers it. */
fun applyTheme(p: Palette) {
    C.palette.value = p
    app.adamtv.tv.data.Prefs.theme = listOf(p.name, p.bg.toHex(), p.hi1.toHex(), p.hi2.toHex(), p.text.toHex()).joinToString("|")
}

/** Text colour override for screens drawn over video (always white there). */
val LocalFg = androidx.compose.runtime.compositionLocalOf<Color?> { null }

/** App colours. Everything reads the current palette, so changing it in Settings recolours the app at once. */
object C {
    val palette = androidx.compose.runtime.mutableStateOf(Presets[0])
    private val p get() = palette.value
    val light get() = p.bg.luminance() > 0.5f
    val bg get() = p.bg
    val text get() = p.text
    val surface get() = p.text.copy(alpha = if (light) 0.06f else 0.045f)
    val surfaceHigh get() = p.text.copy(alpha = if (light) 0.11f else 0.08f)
    val stroke get() = p.text.copy(alpha = if (light) 0.12f else 0.08f)
    val cyan get() = p.hi1
    val violet get() = p.hi2
    val dim get() = p.text.copy(alpha = if (light) 0.65f else 0.58f)
    val label get() = lerp(p.hi1, p.text, 0.3f)
    /** Dialog background. */
    val panel get() = lerp(p.bg, p.hi2, if (light) 0.04f else 0.10f).let { lerp(it, p.text, 0.03f) }
    val good = Color(0xFF4ADE80)
    val warn = Color(0xFFFACC15)
    val bad = Color(0xFFF87171)
    val gradient get() = Brush.linearGradient(listOf(cyan, violet))
    val gradientSoft get() = Brush.linearGradient(listOf(cyan.copy(alpha = 0.22f), violet.copy(alpha = 0.34f)))
}

@Composable
fun GlowBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier
            .fillMaxSize()
            .background(C.bg)
            .drawBehind {
                drawCircle(
                    Brush.radialGradient(listOf(C.violet.copy(alpha = 0.30f), Color.Transparent),
                        center = Offset(size.width * 0.85f, -size.height * 0.1f), radius = size.width * 0.55f),
                    radius = size.width * 0.55f, center = Offset(size.width * 0.85f, -size.height * 0.1f),
                )
                drawCircle(
                    Brush.radialGradient(listOf(C.cyan.copy(alpha = 0.12f), Color.Transparent),
                        center = Offset(size.width * 0.1f, size.height * 1.1f), radius = size.width * 0.5f),
                    radius = size.width * 0.5f, center = Offset(size.width * 0.1f, size.height * 1.1f),
                )
            },
        content = content,
    )
}

@Composable
fun T(
    text: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 14.sp,
    weight: FontWeight = FontWeight.Normal,
    color: Color = LocalFg.current ?: C.text,
    maxLines: Int = 1,
    align: androidx.compose.ui.text.style.TextAlign = androidx.compose.ui.text.style.TextAlign.Start,
) {
    BasicText(
        text, modifier,
        style = TextStyle(color = color, fontSize = size, fontWeight = weight, textAlign = align),
        maxLines = maxLines, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun Icon(icon: ImageVector, modifier: Modifier = Modifier, tint: Color = LocalFg.current ?: C.text, size: Dp = 20.dp) {
    Image(icon, null, modifier.size(size), colorFilter = ColorFilter.tint(tint))
}

fun Modifier.card(radius: Dp = 14.dp, highlighted: Boolean = false): Modifier {
    val shape = RoundedCornerShape(radius)
    return this
        .clip(shape)
        .then(if (highlighted) Modifier.background(C.gradientSoft) else Modifier.background(C.surface))
        .border(1.dp, if (highlighted) C.violet.copy(alpha = 0.55f) else C.stroke, shape)
}

/**
 * Anything you can move to with the remote and press. Focused = white glow border and a slight
 * lift; [selected] = soft gradient (e.g. the playing channel or the chosen group).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Focusable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    selected: Boolean = false,
    radius: Dp = 12.dp,
    focusScale: Float = 1.0f,
    solidFocus: Boolean = false,
    shape: Shape = RoundedCornerShape(radius),
    onFocus: ((Boolean) -> Unit)? = null,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    val src = remember { MutableInteractionSource() }
    // Focus straight from the focus system. collectIsFocusedAsState ran a coroutine per item, and
    // the guide and the movie grid compose dozens of items per scroll step.
    var focused by remember { mutableStateOf(false) }
    val cb by androidx.compose.runtime.rememberUpdatedState(onFocus)
    val focusCb = Modifier.onFocusChanged { s -> if (s.isFocused != focused) { focused = s.isFocused; cb?.invoke(s.isFocused) } }
    Box(
        modifier
            .then(focusCb)
            // No scale layer for items that never grow (most guide cells): one less layer each.
            .then(if (focusScale != 1f) Modifier.scale(if (focused) focusScale else 1f) else Modifier)
            .clip(shape)
            .then(
                when {
                    focused && solidFocus -> Modifier.background(C.text)
                    focused -> Modifier.background(C.surfaceHigh.copy(alpha = 0.16f))
                    selected -> Modifier.background(C.gradientSoft)
                    else -> Modifier
                }
            )
            // No border at all on plain items (it was drawn transparent on every cell).
            .then(
                when {
                    focused -> Modifier.border(2.dp, (LocalFg.current ?: C.text).copy(alpha = 0.9f), shape)
                    selected -> Modifier.border(1.dp, C.violet.copy(alpha = 0.55f), shape)
                    else -> Modifier
                }
            )
            .then(if (onLongClick != null) Modifier.holdToLongClick(onLongClick) else Modifier)
            .combinedClickable(
                interactionSource = src,
                indication = null,
                onClick = onClick,
                onLongClick = null,   // long press comes from holdToLongClick (remote OK held)
            ),
        contentAlignment = Alignment.CenterStart,
    ) { content(focused) }
}

/**
 * Holding OK on the remote: the key repeats while held, so the first repeat counts as a long
 * press and the release is swallowed (no normal click afterwards).
 */
@Composable
private fun Modifier.holdToLongClick(onLongClick: () -> Unit): Modifier {
    var fired by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    return this.onPreviewKeyEvent { e ->
        val ok = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
        if (!ok) return@onPreviewKeyEvent false
        when {
            e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0 -> { fired = false; false }
            e.type == KeyEventType.KeyDown -> { if (!fired) { fired = true; onLongClick() }; true }
            e.type == KeyEventType.KeyUp && fired -> { fired = false; true }
            else -> false
        }
    }
}

/**
 * Holding Back on the remote: the first key repeat runs [action] (if it returns true) and the
 * release is swallowed, so a short press of Back still works as usual.
 */
@Composable
fun Modifier.holdBack(action: () -> Boolean): Modifier {
    var fired by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    return this.onPreviewKeyEvent { e ->
        if (e.key != Key.Back && e.key != Key.Escape) return@onPreviewKeyEvent false
        when {
            e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0 -> { fired = false; false }
            e.type == KeyEventType.KeyDown -> { if (!fired) fired = action(); fired }
            e.type == KeyEventType.KeyUp && fired -> { fired = false; true }
            else -> false
        }
    }
}

/** Pill button. */
@Composable
fun Pill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    primary: Boolean = false,
) {
    Focusable(onClick, modifier, radius = 50.dp, focusScale = 1.04f) { f ->
        androidx.compose.foundation.layout.Row(
            Modifier
                .background(
                    when {
                        f -> Brush.linearGradient(listOf(C.text, C.text))
                        primary -> C.gradient
                        else -> Brush.linearGradient(listOf(C.surfaceHigh, C.surfaceHigh))
                    }
                )
                .padding(horizontal = 18.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val fg = if (f) C.bg else if (primary) Color.White else LocalFg.current ?: C.text
            if (icon != null) { Icon(icon, tint = fg, size = 18.dp); androidx.compose.foundation.layout.Spacer(Modifier.size(8.dp)) }
            T(text, color = fg, weight = FontWeight.SemiBold, size = 14.sp)
        }
    }
}

@Composable
fun GradientBar(value: Float, modifier: Modifier = Modifier, height: Dp = 3.dp) {
    Box(modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(50)).background(C.text.copy(alpha = 0.1f))) {
        Box(Modifier.fillMaxWidth(value.coerceIn(0f, 1f)).height(height).clip(RoundedCornerShape(50)).background(C.gradient))
    }
}

/** Slowly scrolls text that doesn't fit, only while focused. */
@OptIn(ExperimentalFoundationApi::class)
fun marquee(on: Boolean): Modifier =
    // Measured on the Fire Stick: a scrolling title draws ~50 frames a second, and it was the only
    // thing keeping the guide busy at rest (and it started on every row the cursor passed). So it
    // waits until the cursor has rested 1.5 s, scrolls once, then stops.
    if (on) Modifier.basicMarquee(iterations = 1, initialDelayMillis = 1500, repeatDelayMillis = 0, velocity = 40.dp) else Modifier

/** Small uppercase label like the Mac app's section captions. */
@Composable
fun Caption(text: String, modifier: Modifier = Modifier) {
    T(text.uppercase(), modifier, size = 11.sp, weight = FontWeight.Bold, color = C.label)
}
