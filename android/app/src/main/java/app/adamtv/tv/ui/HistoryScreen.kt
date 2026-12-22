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
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.adamtv.tv.data.HistoryItem
import app.adamtv.tv.data.Library
import java.text.DateFormat
import java.util.Date

/** Continue watching, recent channels and everything watched. Long-press OK removes an item. */
@Composable
fun HistoryScreen(onOpen: (HistoryItem) -> Unit) {
    val history = Library.history
    var confirmClear by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    // Move to a neighbour first: removing the item that has focus threw the cursor to the main menu.
    val removeCard = { h: HistoryItem ->
        focus.moveFocus(FocusDirection.Right) || focus.moveFocus(FocusDirection.Down)
        Library.remove(h.key)
    }
    val removeRow = { h: HistoryItem ->
        focus.moveFocus(FocusDirection.Down) || focus.moveFocus(FocusDirection.Up)
        Library.remove(h.key)
    }
    val cont = history.filter { it.inProgress }.distinctBy { it.key }
    val channels = history.filter { it.kind == "live" }.take(20)
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 24.dp), contentPadding = PaddingValues(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                T("History", Modifier.weight(1f), size = 28.sp, weight = FontWeight.Bold)
                if (history.isNotEmpty()) Pill("Clear history", { confirmClear = true }, icon = Icons.Filled.DeleteSweep)
            }
        }
        if (history.isEmpty()) item { Box(Modifier.height(300.dp)) { Centered("Nothing watched yet") } }
        if (cont.isNotEmpty()) item {
            Caption("Continue watching"); SpacerH(10.dp)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(4.dp)) {
                items(cont, key = { it.key }) { h ->
                    Focusable({ onOpen(h) }, Modifier.width(260.dp), onLongClick = { removeCard(h) }, radius = 14.dp, focusScale = 1.04f) {
                        Column(Modifier.card(radius = 14.dp)) {
                            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(C.surfaceHigh)) {
                                RemoteImage(h.image, Modifier.fillMaxSize(), ContentScale.Crop, sizePx = 400)
                                GradientBar(h.progress, Modifier.align(Alignment.BottomCenter), height = 4.dp)
                            }
                            Column(Modifier.padding(10.dp)) {
                                T(h.title, size = 14.sp, weight = FontWeight.SemiBold)
                                T(listOf(h.subtitle, "${clock(h.duration - h.position)} left").filter { it.isNotBlank() }.joinToString(" · "), size = 12.sp, color = C.dim)
                            }
                        }
                    }
                }
            }
        }
        if (channels.isNotEmpty()) item {
            Caption("Recent channels"); SpacerH(10.dp)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(4.dp)) {
                items(channels, key = { it.key }) { h ->
                    Focusable({ onOpen(h) }, Modifier.size(150.dp, 110.dp), onLongClick = { removeCard(h) }, radius = 14.dp, focusScale = 1.05f) {
                        Column(Modifier.fillMaxSize().card(radius = 14.dp).padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            RemoteImage(h.image, Modifier.size(52.dp), sizePx = 140)
                            SpacerH(6.dp)
                            T(h.title, size = 12.sp, weight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
        if (history.isNotEmpty()) item { Caption("Everything") }
        items(history.toList(), key = { "all-" + it.key }) { h ->
            Focusable({ onOpen(h) }, Modifier.fillMaxWidth().height(60.dp), onLongClick = { removeRow(h) }, radius = 12.dp) {
                Row(Modifier.fillMaxSize().card(radius = 12.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    RemoteImage(h.image, Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)), ContentScale.Crop, sizePx = 100)
                    SpacerW(12.dp)
                    Column(Modifier.weight(1f)) {
                        T(h.title, size = 14.sp, weight = FontWeight.SemiBold)
                        T(listOf(when (h.kind) { "live" -> "Channel"; "movie" -> "Movie"; else -> "Episode" }, h.subtitle).filter { it.isNotBlank() }.joinToString(" · "), size = 12.sp, color = C.dim)
                    }
                    if (h.inProgress) { GradientBar(h.progress, Modifier.width(120.dp)); SpacerW(12.dp) }
                    T(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(h.date)), size = 12.sp, color = C.dim)
                }
            }
        }
        item { T("Tip: long-press OK to remove an item.", size = 12.sp, color = C.dim) }
    }
    if (confirmClear) ChoiceDialog("Clear all history?", listOf("yes" to "Clear history", "no" to "Cancel"), "no",
        { if (it == "yes") Library.clearHistory() }) { confirmClear = false }
}
