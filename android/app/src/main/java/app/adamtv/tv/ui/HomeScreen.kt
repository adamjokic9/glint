package app.adamtv.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.adamtv.tv.data.HistoryItem
import app.adamtv.tv.data.Library
import app.adamtv.tv.data.LiveStore
import app.adamtv.tv.data.XtreamApi

/**
 * Big picture behind Home and the series page: the provider's wide backdrop, or the poster
 * cropped and darkened when there isn't one. Fades into the page on the left and at the bottom.
 */
@Composable
fun Backdrop(backdrop: String, poster: String, modifier: Modifier = Modifier) {
    Box(modifier) {
        if (backdrop.isNotBlank()) {
            RemoteImage(backdrop, Modifier.fillMaxSize(), ContentScale.Crop, sizePx = 1280)
        } else if (poster.isNotBlank()) {
            RemoteImage(poster, Modifier.fillMaxSize(), ContentScale.Crop, sizePx = 400)
            Box(Modifier.fillMaxSize().background(C.bg.copy(alpha = 0.55f)))
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
            0f to C.bg, 0.3f to C.bg.copy(alpha = 0.9f), 0.6f to C.bg.copy(alpha = 0.3f), 0.8f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to C.bg)))
    }
}

/** Home: what you were watching, big, then Continue watching and Recent channels. */
@Composable
fun HomeScreen(api: XtreamApi, live: LiveStore, onOpen: (HistoryItem) -> Unit, onLiveGuide: () -> Unit) {
    val history = Library.history
    val focus = LocalFocusManager.current
    // Move to a neighbour first: removing the card that has focus threw the cursor to the main menu.
    val removeCard = { h: HistoryItem ->
        focus.moveFocus(FocusDirection.Right) || focus.moveFocus(FocusDirection.Down) || focus.moveFocus(FocusDirection.Up)
        Library.remove(h.key)
    }
    val cont = history.filter { it.inProgress }.distinctBy { it.key }
    val channels = history.filter { it.kind == "live" }.take(12)
    val hero = cont.firstOrNull() ?: history.firstOrNull { it.kind != "live" }
    var backdrop by remember { mutableStateOf("") }
    LaunchedEffect(hero?.key) {
        backdrop = ""
        val h = hero ?: return@LaunchedEffect
        backdrop = runCatching {
            if (h.kind == "movie") api.movieInfo(h.streamId).backdrop
            else if (h.seriesId.isNotBlank()) api.seriesInfo(h.seriesId).backdrop else ""
        }.getOrNull().orEmpty()
    }
    Box(Modifier.fillMaxSize()) {
        if (hero != null) Backdrop(backdrop, hero.image, Modifier.fillMaxWidth().height(330.dp))
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 28.dp, end = 28.dp, top = 14.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                if (hero != null) HeroCopy(hero) { onOpen(hero) } else Welcome(onLiveGuide)
            }
            if (cont.isNotEmpty()) item {
                T("Continue watching", size = 16.sp, weight = FontWeight.Bold); SpacerH(8.dp)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(4.dp)) {
                    items(cont, key = { it.key }) { h ->
                        Focusable({ onOpen(h) }, Modifier.width(210.dp), onLongClick = { removeCard(h) }, radius = 12.dp, focusScale = 1.05f) {
                            Column {
                                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(C.surfaceHigh)) {
                                    RemoteImage(h.image, Modifier.fillMaxSize(), ContentScale.Crop, sizePx = 400)
                                    GradientBar(h.progress, Modifier.align(Alignment.BottomCenter), height = 4.dp)
                                }
                                Column(Modifier.padding(horizontal = 4.dp, vertical = 6.dp)) {
                                    T(h.title, size = 13.sp, weight = FontWeight.SemiBold)
                                    T(listOf(h.subtitle, "${clock(h.duration - h.position)} left").filter { it.isNotBlank() }.joinToString(" · "), size = 11.sp, color = C.dim)
                                }
                            }
                        }
                    }
                }
            }
            if (channels.isNotEmpty()) item {
                T("Recent channels", size = 16.sp, weight = FontWeight.Bold); SpacerH(8.dp)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(4.dp)) {
                    items(channels, key = { it.key }) { h ->
                        val ch = live.channels.value.firstOrNull { it.id == h.streamId }
                        LaunchedEffect(ch?.id) { ch?.let { live.loadEpg(it) } }
                        val now = nowNext(live, h.streamId).firstOrNull { it.isNow() }
                        Focusable({ onOpen(h) }, Modifier.width(220.dp).height(64.dp), onLongClick = { removeCard(h) }, radius = 12.dp, focusScale = 1.04f) {
                            Row(Modifier.fillMaxSize().card(radius = 12.dp).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(44.dp, 36.dp).clip(RoundedCornerShape(8.dp)).background(C.surfaceHigh).padding(4.dp)) {
                                    RemoteImage(h.image, Modifier.fillMaxSize(), sizePx = 120)
                                }
                                SpacerW(10.dp)
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        T(h.title, Modifier.weight(1f, fill = false), size = 13.sp, weight = FontWeight.SemiBold)
                                        Library.quality(h.streamId)?.let { SpacerW(6.dp); Badge(it.substringBefore(" "), C.cyan) }
                                    }
                                    T(now?.title ?: "Live", size = 11.sp, color = C.dim)
                                    if (now != null) { SpacerH(3.dp); GradientBar(now.progress()) }
                                }
                            }
                        }
                    }
                }
            }
            item { T("Long-press OK to remove something from Home.", size = 11.sp, color = C.dim) }
        }
    }
}

@Composable
private fun HeroCopy(h: HistoryItem, onPlay: () -> Unit) {
    Column(Modifier.width(420.dp).height(230.dp), verticalArrangement = Arrangement.Center) {
        T(if (h.inProgress) "CONTINUE WATCHING" else "LAST WATCHED", size = 10.sp, weight = FontWeight.Bold, color = C.label)
        SpacerH(4.dp)
        T(h.title, size = 30.sp, weight = FontWeight.Bold, maxLines = 2)
        SpacerH(4.dp)
        T(h.subtitle, size = 14.sp, color = C.text.copy(alpha = 0.75f))
        if (h.inProgress) {
            SpacerH(10.dp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                GradientBar(h.progress, Modifier.width(180.dp), height = 4.dp)
                SpacerW(10.dp)
                T("${clock(h.duration - h.position)} left", size = 11.sp, color = C.dim)
            }
        }
        SpacerH(14.dp)
        Pill(if (h.inProgress) "Resume" else "Play", onPlay, icon = Icons.Filled.PlayArrow, primary = true)
    }
}

@Composable
private fun Welcome(onLiveGuide: () -> Unit) {
    Column(Modifier.height(230.dp), verticalArrangement = Arrangement.Center) {
        T("Welcome to ATV", size = 30.sp, weight = FontWeight.Bold)
        SpacerH(6.dp)
        T("Channels, movies and episodes you watch will show up here.", size = 14.sp, color = C.dim)
        SpacerH(14.dp)
        Pill("Open the Live TV Guide", onLiveGuide, icon = Icons.Filled.LiveTv, primary = true)
    }
}
