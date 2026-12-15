package app.adamtv.tv.ui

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
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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

/** "Modern" look, same as the Mac app: deep navy, cyan-to-violet glows, rounded glassy cards. */
object C {
    val bg = Color(0xFF070A18)
    val surface = Color.White.copy(alpha = 0.045f)
    val surfaceHigh = Color.White.copy(alpha = 0.08f)
    val stroke = Color.White.copy(alpha = 0.08f)
    val cyan = Color(0xFF5EE7FF)
    val violet = Color(0xFF6D5BFF)
    val dim = Color.White.copy(alpha = 0.55f)
    val label = Color(0xFF80D9FF)
    val good = Color(0xFF4ADE80)
    val warn = Color(0xFFFACC15)
    val bad = Color(0xFFF87171)
    val gradient = Brush.linearGradient(listOf(cyan, violet))
    val gradientSoft = Brush.linearGradient(listOf(cyan.copy(alpha = 0.22f), violet.copy(alpha = 0.34f)))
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
    color: Color = Color.White,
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
fun Icon(icon: ImageVector, modifier: Modifier = Modifier, tint: Color = Color.White, size: Dp = 20.dp) {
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
    val focused by src.collectIsFocusedAsState()
    if (onFocus != null) {
        androidx.compose.runtime.LaunchedEffect(focused) { onFocus(focused) }
    }
    Box(
        modifier
            .scale(if (focused) focusScale else 1f)
            .clip(shape)
            .then(
                when {
                    focused && solidFocus -> Modifier.background(Color.White)
                    focused -> Modifier.background(C.surfaceHigh.copy(alpha = 0.16f))
                    selected -> Modifier.background(C.gradientSoft)
                    else -> Modifier
                }
            )
            .border(
                if (focused) 2.dp else 1.dp,
                when {
                    focused -> Color.White.copy(alpha = 0.9f)
                    selected -> C.violet.copy(alpha = 0.55f)
                    else -> Color.Transparent
                },
                shape,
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
                        f -> Brush.linearGradient(listOf(Color.White, Color.White))
                        primary -> C.gradient
                        else -> Brush.linearGradient(listOf(C.surfaceHigh, C.surfaceHigh))
                    }
                )
                .padding(horizontal = 18.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val fg = if (f) C.bg else Color.White
            if (icon != null) { Icon(icon, tint = fg, size = 18.dp); androidx.compose.foundation.layout.Spacer(Modifier.size(8.dp)) }
            T(text, color = fg, weight = FontWeight.SemiBold, size = 14.sp)
        }
    }
}

@Composable
fun GradientBar(value: Float, modifier: Modifier = Modifier, height: Dp = 3.dp) {
    Box(modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.1f))) {
        Box(Modifier.fillMaxWidth(value.coerceIn(0f, 1f)).height(height).clip(RoundedCornerShape(50)).background(C.gradient))
    }
}

/** Slowly scrolls text that doesn't fit, only while focused. */
@OptIn(ExperimentalFoundationApi::class)
fun marquee(on: Boolean): Modifier =
    if (on) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 700, velocity = 28.dp) else Modifier

/** Small uppercase label like the Mac app's section captions. */
@Composable
fun Caption(text: String, modifier: Modifier = Modifier) {
    T(text.uppercase(), modifier, size = 11.sp, weight = FontWeight.Bold, color = C.label)
}
