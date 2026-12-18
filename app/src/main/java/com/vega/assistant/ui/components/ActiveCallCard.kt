package com.vega.assistant.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.CallMerge
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SwapCalls
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vega.assistant.service.CallUiState
import com.vega.assistant.ui.theme.NeonCyan
import kotlinx.coroutines.delay

private val PanelGreen = Color(0xFF22C55E)
private val PanelRed = Color(0xFFFF4D6D)
private val Idle = Color(0xFF1E2B45)
private val Lit = Color(0xFFE6F0FF)

/**
 * Panel shown on screen for the whole length of a call: who you are talking to, a running timer, and big buttons for
 * Mute, Speaker, Hold, Add call and Video, plus Swap / Merge when a second call exists, and a red End button.
 * Voice works too ("mute", "speaker", "hold", "add call", "hang up").
 */
@Composable
fun ActiveCallCard(
    state: CallUiState,
    onMute: () -> Unit,
    onSpeaker: () -> Unit,
    onHold: () -> Unit,
    onAddCall: () -> Unit,
    onVideo: () -> Unit,
    onSwap: () -> Unit,
    onMerge: () -> Unit,
    onEnd: () -> Unit,
    modifier: Modifier = Modifier
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.connectTimeMs) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000L)
        }
    }
    val timer = if (state.connectTimeMs > 0L && !state.onHold) formatElapsed((now - state.connectTimeMs).coerceAtLeast(0L)) else ""
    val shape = RoundedCornerShape(28.dp)

    Box(modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 14.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(Brush.verticalGradient(listOf(Color(0xF2102A2A), Color(0xF20A1424))))
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = state.title,
                color = Color.White,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            val line = listOf(if (state.onHold) "On hold" else timer, state.subtitle.takeIf { !state.onHold })
                .filterNotNull().filter { it.isNotBlank() }.joinToString("  ·  ")
            if (line.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(line, color = Color(0xFFB7C6E4), fontSize = 14.sp, maxLines = 1)
            }
            if (state.waiting) {
                Spacer(Modifier.height(2.dp))
                Text("Another call is waiting", color = PanelGreen, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(14.dp))

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                CallToggle("Mute", if (state.muted) Icons.Default.MicOff else Icons.Default.Mic, state.muted, true, onMute)
                CallToggle("Speaker", Icons.Default.VolumeUp, state.speaker, true, onSpeaker)
                CallToggle(
                    if (state.onHold) "Resume" else "Hold",
                    if (state.onHold) Icons.Default.PlayArrow else Icons.Default.Pause,
                    state.onHold, state.canHold, onHold
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                CallToggle("Add call", Icons.Default.PersonAdd, false, true, onAddCall)
                CallToggle("Video", Icons.Default.Videocam, state.isVideo, state.canVideo, onVideo)
                if (state.canMerge) {
                    CallToggle("Merge", Icons.Default.CallMerge, false, true, onMerge)
                } else {
                    CallToggle("Swap", Icons.Default.SwapCalls, false, state.canSwap, onSwap)
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(PanelRed)
                    .semantics { contentDescription = "End call" }
                    .clickable(onClick = onEnd),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.CallEnd, null, tint = Color.White, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(8.dp))
                Text("End call", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
        }
    }
}

@Composable
private fun CallToggle(
    label: String,
    icon: ImageVector,
    on: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(84.dp)
            .alpha(if (enabled) 1f else 0.35f)
            .semantics { contentDescription = label }
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(CircleShape)
                .background(if (on) Lit else Idle),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = if (on) Color(0xFF0A1424) else NeonCyan, modifier = Modifier.size(26.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(label, color = Color(0xFFB7C6E4), fontSize = 12.sp, maxLines = 1)
    }
}

private fun formatElapsed(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
