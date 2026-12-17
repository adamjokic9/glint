package app.adamtv.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.adamtv.tv.player.PlayerHost
import app.adamtv.tv.player.SubtitleDelay

/**
 * Subtitles panel over the player: which track shows, and its timing. Driven by the remote from the
 * player's own key handler (no focus moves), like the channel list.
 */
class SubtitlePanelState {
    var open by mutableStateOf(false)
        private set
    /** 0 = track, 1 = timing. */
    var row by mutableIntStateOf(0)
        private set
    var track by mutableStateOf("")
        private set
    var timing by mutableStateOf(SubtitleDelay.label())
        private set

    fun show(atRow: Int = 0) { row = atRow; refresh(); open = true }
    fun close() { open = false }

    private fun refresh() { track = PlayerHost.subtitleLabel(); timing = SubtitleDelay.label() }

    /** Handles a key press while open. Returns true when used. */
    fun key(k: Key): Boolean {
        when (k) {
            Key.DirectionUp -> row = 0
            Key.DirectionDown -> row = 1
            Key.DirectionLeft, Key.DirectionRight, Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                val ok = k != Key.DirectionLeft && k != Key.DirectionRight
                if (row == 0) {
                    // The player's track list updates a moment later, so use the label cycling returns.
                    track = PlayerHost.cycleSubtitles().removePrefix("Subtitles: ").replaceFirstChar { it.uppercase() }
                    return true
                }
                if (ok) SubtitleDelay.set(0)
                else SubtitleDelay.adjust(if (k == Key.DirectionLeft) -SubtitleDelay.STEP_MS else SubtitleDelay.STEP_MS)
                timing = SubtitleDelay.label()
            }
            else -> return false
        }
        return true
    }
}

@Composable
fun SubtitlePanel(s: SubtitlePanelState) {
    Box(Modifier.fillMaxSize().padding(bottom = 40.dp), contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier.width(420.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xE60A1026))
                .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(16.dp))
                .padding(horizontal = 18.dp, vertical = 14.dp)
        ) {
            T("Subtitles", size = 15.sp, weight = FontWeight.Bold)
            SpacerH(10.dp)
            PanelRow("Track", s.track, s.row == 0)
            SpacerH(6.dp)
            PanelRow("Timing", s.timing, s.row == 1)
            SpacerH(10.dp)
            T(
                if (s.row == 0) "◀ ▶ or OK change track   ▼ timing   Back close"
                else "◀ earlier   later ▶   OK reset   ▲ track   Back close",
                size = 10.sp, color = Color.White.copy(alpha = 0.55f),
            )
            if (s.row == 1) {
                SpacerH(4.dp)
                T("Captions come after the speech? Press ◀. Before it? Press ▶.", size = 10.sp, color = Color.White.copy(alpha = 0.45f))
            }
        }
    }
}

@Composable
private fun PanelRow(label: String, value: String, focused: Boolean) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(if (focused) C.gradient else androidx.compose.ui.graphics.SolidColor(Color.White.copy(alpha = 0.06f)))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T(label, Modifier.width(70.dp), size = 13.sp, color = Color.White.copy(alpha = 0.75f))
        T("‹  $value  ›", size = 14.sp, weight = FontWeight.SemiBold)
    }
}
