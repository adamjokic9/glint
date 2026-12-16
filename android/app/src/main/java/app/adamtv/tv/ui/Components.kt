package app.adamtv.tv.ui

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.adamtv.tv.data.Category
import app.adamtv.tv.data.Prefs
import coil.compose.AsyncImage
import coil.request.ImageRequest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Fmt {
    @Composable
    fun is24(): Boolean {
        val ctx = LocalContext.current
        return when (Prefs.timeFormat) { "h12" -> false; "h24" -> true; else -> DateFormat.is24HourFormat(ctx) }
    }
    private val f12 = SimpleDateFormat("h:mm a", Locale.getDefault())
    private val f24 = SimpleDateFormat("HH:mm", Locale.getDefault())
    fun time(ms: Long, h24: Boolean): String = (if (h24) f24 else f12).format(Date(ms))
}

@Composable
fun RemoteImage(url: String, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Fit, sizePx: Int = 0) {
    if (url.isBlank()) { Box(modifier); return }
    val ctx = LocalContext.current
    val req = remember(url, sizePx) {
        ImageRequest.Builder(ctx).data(url).apply { if (sizePx > 0) size(sizePx) }.build()
    }
    AsyncImage(req, null, modifier, contentScale = contentScale)
}

/**
 * Text entry that works with a remote: press OK to start typing (opens the on-screen keyboard),
 * press Done or Back to finish.
 */
@Composable
fun TvTextField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    password: Boolean = false,
    number: Boolean = false,
    leading: Boolean = false,
    onDone: () -> Unit = {},
) {
    val fr = remember { FocusRequester() }
    val outer = remember { FocusRequester() }
    val kb = LocalSoftwareKeyboardController.current
    // The keyboard only opens when you press OK on the field, never just by moving onto it.
    var editing by remember { mutableStateOf(false) }
    var boxFocused by remember { mutableStateOf(false) }
    var fieldFocused by remember { mutableStateOf(false) }
    val focused = boxFocused || fieldFocused
    LaunchedEffect(editing) {
        if (editing) { runCatching { fr.requestFocus() }; kb?.show() }
    }
    fun finish() { kb?.hide(); editing = false; runCatching { outer.requestFocus() } }
    Box(
        modifier
            .height(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(C.surface)
            .border(if (focused) 2.dp else 1.dp, if (focused) C.text else C.stroke, RoundedCornerShape(12.dp))
            .focusRequester(outer)
            .onFocusChanged { boxFocused = it.isFocused }
            .onKeyEvent { e ->
                if (!editing && e.type == KeyEventType.KeyUp && (e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter)) {
                    editing = true; true
                } else false
            }
            .focusable()
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (leading) { Icon(Icons.Filled.Search, tint = C.dim, size = 18.dp); Spacer(Modifier.width(8.dp)) }
            Box(Modifier.fillMaxWidth()) {
                if (value.isEmpty()) T(placeholder, color = C.dim, size = 15.sp)
                BasicTextField(
                    value, onChange,
                    Modifier
                        .fillMaxWidth()
                        .focusProperties { canFocus = editing }
                        .focusRequester(fr)
                        .onFocusChanged {
                            fieldFocused = it.isFocused
                            if (!it.isFocused && editing) { editing = false; kb?.hide() }
                        }
                        .onPreviewKeyEvent { e ->
                            // Up/Down leave the field instead of moving the cursor.
                            if (e.type == KeyEventType.KeyDown && (e.key == Key.DirectionDown || e.key == Key.DirectionUp)) {
                                kb?.hide(); editing = false; false
                            } else if (e.type == KeyEventType.KeyUp && (e.key == Key.DirectionCenter || e.key == Key.Enter)) {
                                kb?.show(); true
                            } else false
                        },
                    singleLine = true,
                    textStyle = TextStyle(color = C.text, fontSize = 15.sp),
                    cursorBrush = SolidColor(C.cyan),
                    visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = when { number -> KeyboardType.NumberPassword; password -> KeyboardType.Password; else -> KeyboardType.Text },
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { finish(); onDone() }),
                )
            }
        }
    }
}

/** The selected group in the sidebar, so ▶ from the main menu lands on it. */
val LocalGroupEntry = androidx.compose.runtime.staticCompositionLocalOf<FocusRequester?> { null }

/** Left sidebar of groups, used in Live, Guide, Movies and Series. */
@Composable
fun CategorySidebar(
    title: String,
    categories: List<Category>,
    selected: String,
    allId: String,
    favId: String?,
    counts: Map<String, Int>?,
    isLocked: (Category) -> Boolean,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    onUnlock: (Category) -> Unit = {},
    width: Dp = 210.dp,
    /** Long-press a group, then ▲▼ to move it, OK or Back to finish. */
    onMove: ((String, Int) -> Unit)? = null,
    /** ▶ from a group: move into the content (first channel / poster). Return true if handled. */
    onRight: (() -> Boolean)? = null,
    /** Cursor resting on a group: show that group's content without moving focus. */
    onPreview: ((String) -> Unit)? = null,
) {
    val state = rememberLazyListState()
    var moving by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    // Preview the group under the cursor after a short pause, so fast scrolling stays smooth.
    var hovered by remember { mutableStateOf<String?>(null) }
    val preview by androidx.compose.runtime.rememberUpdatedState(onPreview)
    val chosen by androidx.compose.runtime.rememberUpdatedState(selected)
    androidx.compose.runtime.LaunchedEffect(hovered) {
        val id = hovered ?: return@LaunchedEffect
        kotlinx.coroutines.delay(220)
        if (moving == null && id != chosen) preview?.invoke(id)
    }
    fun hover(id: String, canPreview: Boolean): (Boolean) -> Unit = { f ->
        if (f) hovered = if (canPreview) id else null else if (hovered == id) hovered = null
    }
    if (moving != null) androidx.activity.compose.BackHandler { moving = null }
    // Keep the chosen group on screen, so ◀ from the content can always land on it.
    androidx.compose.runtime.LaunchedEffect(selected) {
        val i = when (selected) { allId -> 0; favId -> 1; else -> categories.indexOfFirst { it.id == selected }.let { if (it < 0) return@LaunchedEffect else it + (if (favId != null) 2 else 1) } }
        if (state.layoutInfo.visibleItemsInfo.none { it.index == i }) runCatching { state.scrollToItem(maxOf(0, i - 3)) }
    }
    // Groups always stay visible (Adam's choice); only the main menu shrinks.
    val open = true
    val entry = LocalGroupEntry.current
    val right = Modifier.onPreviewKeyEvent { e ->
        e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight && moving == null && onRight?.invoke() == true
    }
    Column(
        modifier.width(width).fillMaxHeight().card(radius = 20.dp)
            .padding(vertical = 12.dp)
    ) {
        if (open) Caption(if (moving != null) "Moving: ▲▼ then OK" else title, Modifier.padding(start = 18.dp, bottom = 8.dp))
        else Box(Modifier.fillMaxWidth().padding(bottom = 8.dp), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Menu, tint = C.label, size = 16.dp) }
        LazyColumn(state = state, contentPadding = PaddingValues(horizontal = if (open) 8.dp else 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item(key = allId) {
                GroupRow("All", selected == allId, null, false, compact = !open, onFocus = hover(allId, true),
                    modifier = right.then(if (selected == allId && entry != null) Modifier.focusRequester(entry) else Modifier)) { onSelect(allId) }
            }
            if (favId != null) item(key = favId) {
                GroupRow("Favorites", selected == favId, null, false, star = true, compact = !open, onFocus = hover(favId, true),
                    modifier = right.then(if (selected == favId && entry != null) Modifier.focusRequester(entry) else Modifier)) { onSelect(favId) }
            }
            items(categories, key = { it.id }) { c ->
                val locked = isLocked(c)
                val isMoving = moving == c.id
                GroupRow(
                    c.name, selected == c.id, counts?.get(c.id), locked, moving = isMoving, compact = !open, onFocus = hover(c.id, !locked),
                    modifier = right.then(if (selected == c.id && entry != null) Modifier.focusRequester(entry) else Modifier).onPreviewKeyEvent { e ->
                        if (!isMoving || e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        val d = when (e.key) { Key.DirectionUp -> -1; Key.DirectionDown -> 1; else -> 0 }
                        if (d == 0) return@onPreviewKeyEvent false
                        onMove?.invoke(c.id, d)
                        val i = categories.indexOfFirst { it.id == c.id } + d + (if (favId != null) 2 else 1)
                        scope.launch { state.animateScrollToItem(maxOf(0, i - 4)) }
                        true
                    },
                    onLongClick = if (onMove != null) ({ moving = c.id }) else null,
                ) {
                    when {
                        isMoving -> moving = null
                        locked -> onUnlock(c)
                        else -> onSelect(c.id)
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupRow(
    name: String, selected: Boolean, count: Int?, locked: Boolean, star: Boolean = false, moving: Boolean = false,
    compact: Boolean = false, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null,
    onFocus: ((Boolean) -> Unit)? = null, onClick: () -> Unit,
) {
    if (compact) {
        // Collapsed: just the first letters, the chosen group highlighted.
        Focusable(onClick, modifier.fillMaxWidth().height(34.dp), selected = selected, radius = 10.dp, onFocus = onFocus) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (star) Icon(Icons.Filled.Star, tint = C.warn, size = 14.dp)
                else T(name.filter { it.isLetterOrDigit() }.take(2).uppercase(), size = 10.sp, weight = FontWeight.Bold,
                    color = if (selected) C.text else C.dim)
            }
        }
        return
    }
    Focusable(onClick, modifier.fillMaxWidth().height(34.dp), onLongClick = onLongClick, selected = selected, radius = 10.dp, onFocus = onFocus) { f ->
        Row(Modifier.fillMaxSize().then(if (moving) Modifier.background(C.gradient) else Modifier).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (moving) { T("⇅", size = 14.sp, weight = FontWeight.Bold); SpacerW(6.dp) }
            if (star) { Icon(Icons.Filled.Star, tint = C.warn, size = 14.dp); Spacer(Modifier.width(6.dp)) }
            T(name, Modifier.weight(1f), size = 14.sp, weight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected || f) C.text else C.text.copy(alpha = 0.75f))
            if (locked) Icon(Icons.Filled.Lock, tint = C.dim, size = 14.dp)
            else if (count != null) T("$count", size = 12.sp, color = C.dim)
        }
    }
}

/** Simple popup list for choosing one option (sort, season, settings values). */
@Composable
fun ChoiceDialog(title: String, options: List<Pair<String, String>>, selected: String?, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        val first = remember { FocusRequester() }
        Column(
            Modifier.width(380.dp).clip(RoundedCornerShape(20.dp)).background(C.panel)
                .border(1.dp, C.stroke, RoundedCornerShape(20.dp)).padding(16.dp)
        ) {
            T(title, size = 18.sp, weight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            val start = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
            LazyColumn(Modifier.height(minOf(options.size * 46, 380).dp), state = rememberLazyListState(maxOf(0, start - 3))) {
                items(options.size) { i ->
                    val (id, label) = options[i]
                    Focusable({ onPick(id); onDismiss() },
                        Modifier.fillMaxWidth().height(44.dp).then(if (i == start) Modifier.focusRequester(first) else Modifier),
                        selected = id == selected, radius = 10.dp) {
                        T(label, Modifier.padding(horizontal = 14.dp), size = 15.sp, weight = if (id == selected) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }
        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    }
}

/** Asks for the 4-digit parental PIN. */
@Composable
fun PinDialog(title: String, onResult: (String?) -> Unit) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = { onResult(null) }) {
        val fr = remember { FocusRequester() }
        Column(
            Modifier.width(360.dp).clip(RoundedCornerShape(20.dp)).background(C.panel)
                .border(1.dp, C.stroke, RoundedCornerShape(20.dp)).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            T(title, size = 18.sp, weight = FontWeight.Bold)
            // Digits from the on-screen number pad.
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                repeat(4) { i ->
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(C.surfaceHigh), contentAlignment = Alignment.Center) {
                        T(if (i < pin.length) "●" else "", size = 18.sp)
                    }
                }
            }
            if (error) T("Wrong PIN", color = C.bad)
            val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "⌫", "0", "OK")
            for (row in keys.chunked(3)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (k in row) {
                        Focusable({
                            when (k) {
                                "⌫" -> pin = pin.dropLast(1)
                                "OK" -> onResult(pin)
                                else -> if (pin.length < 4) { pin += k; error = false; if (pin.length == 4) onResult(pin) }
                            }
                        }, Modifier.size(width = 96.dp, height = 44.dp).then(if (k == "1") Modifier.focusRequester(fr) else Modifier),
                            radius = 10.dp) {
                            Box(Modifier.fillMaxSize().background(C.surface), contentAlignment = Alignment.Center) { T(k, size = 17.sp, weight = FontWeight.SemiBold) }
                        }
                    }
                }
            }
        }
        LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
    }
}

/** Ping / quality chip. */
@Composable
fun Badge(text: String, color: Color = C.dim) {
    Box(Modifier.clip(RoundedCornerShape(6.dp)).background(color.copy(alpha = 0.16f)).padding(horizontal = 6.dp, vertical = 2.dp)) {
        T(text, size = 10.sp, weight = FontWeight.Bold, color = color)
    }
}

fun pingColor(ms: Long?): Color = when {
    ms == null || ms < 0 -> C.bad
    ms < 300 -> C.good
    ms < 800 -> C.warn
    else -> C.bad
}

@Composable
fun Centered(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { T(text, color = C.dim, size = 16.sp, maxLines = 3) }
}

@Composable
fun SpacerW(w: Dp) = Spacer(Modifier.width(w))
@Composable
fun SpacerH(h: Dp) = Spacer(Modifier.height(h))
