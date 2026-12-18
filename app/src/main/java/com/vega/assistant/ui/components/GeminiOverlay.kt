package com.vega.assistant.ui.components

import com.vega.assistant.core.AppName
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vega.assistant.core.model.AssistantState
import com.vega.assistant.ui.theme.NeonCyan
import com.vega.assistant.ui.theme.NeonPurple
import com.vega.assistant.ui.theme.NeonViolet

/** Meghana palette used by the pill border and the screen-edge glow. */
private val glowPalette = listOf(
    NeonCyan, Color(0xFF34D399), NeonViolet, NeonPurple, Color(0xFFFF7AD9), NeonCyan
)

private fun paletteAt(x: Float): Color {
    val n = glowPalette.size - 1               // last == first, so the loop is seamless
    val f = ((x % 1f) + 1f) % 1f * n
    val i = f.toInt().coerceIn(0, n - 1)
    return lerp(glowPalette[i], glowPalette[i + 1], f - i)
}

/**
 * Gemini-style assistant pill, docked at the bottom (our neon look): orb on the left, live "You" words,
 * her answer, a flowing colour border. Tap the orb to interrupt her / stop listening.
 */
@Composable
fun GeminiStylePill(
    state: AssistantState,
    headlineText: String,
    heardText: String,
    replyText: String,
    onOrbClick: () -> Unit,
    onMinimize: () -> Unit,
    onOpenApp: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tr = rememberInfiniteTransition(label = "pill_border")
    val flow by tr.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(3600, easing = LinearEasing), RepeatMode.Restart),
        label = "pill_flow"
    )
    val statusLabel = when (state) {
        AssistantState.LISTENING -> "LISTENING"
        AssistantState.THINKING -> "THINKING"
        AssistantState.SPEAKING -> "SPEAKING"
        else -> "READY"
    }
    val statusColor = when (state) {
        AssistantState.LISTENING -> NeonCyan
        AssistantState.THINKING -> Color(0xFFC084FC)
        AssistantState.SPEAKING -> Color(0xFF34D399)
        else -> Color(0xFF94A3B8)
    }
    val shape = RoundedCornerShape(30.dp)

    Box(modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 14.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(Brush.verticalGradient(listOf(Color(0xF2141C3A), Color(0xF20A1024))))
                .drawBehind {
                    val w = size.width
                    val shift = flow * w * 2f
                    drawRoundRect(
                        brush = Brush.linearGradient(
                            colors = glowPalette,
                            start = Offset(-w + shift, 0f),
                            end = Offset(shift, size.height),
                            tileMode = TileMode.Mirror
                        ),
                        cornerRadius = CornerRadius(30.dp.toPx()),
                        style = Stroke(width = 2.2.dp.toPx())
                    )
                }
                .padding(start = 10.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.Top
        ) {
            SiriOrb(state = state, reducedMotion = false, size = 52.dp, onClick = onOrbClick)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f).animateContentSize()) {
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.4.sp,
                    color = statusColor
                )
                if (heardText.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "\u201C$heardText\u201D",
                        style = MaterialTheme.typography.bodyMedium,
                        color = NeonCyan,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (replyText.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = replyText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFEAF2FF),
                        maxLines = 7,
                        overflow = TextOverflow.Ellipsis
                    )
                } else if (heardText.isBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = headlineText.ifBlank { "Yes" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (state == AssistantState.SPEAKING) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Tap the orb or say \u201C${AppName.current}\u201D to interrupt",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF8FA0BF)
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PillIcon(onClick = onDismiss) { Icon(Icons.Default.Close, "Close", tint = Color(0xFFFF8FA3), modifier = Modifier.size(15.dp)) }
                PillIcon(onClick = onMinimize) { Icon(Icons.Default.Compress, "Shrink to circle", tint = NeonCyan, modifier = Modifier.size(15.dp)) }
                PillIcon(onClick = onOpenApp) { Icon(Icons.Default.OpenInFull, "Open ${AppName.current}", tint = NeonCyan, modifier = Modifier.size(15.dp)) }
            }
        }
    }
}

@Composable
private fun PillIcon(onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(Color(0xFF1A2447))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { content() }
}

/**
 * Gemini-style glowing screen edge in the Meghana colours. Drawn in a full-screen, touch-through window,
 * so it never blocks what you are doing. Strong while listening, calmer while thinking/speaking, off when idle.
 */
@Composable
fun GeminiEdgeGlow(state: AssistantState, modifier: Modifier = Modifier) {
    val target = when (state) {
        AssistantState.LISTENING -> 1f
        AssistantState.THINKING -> 0.8f
        AssistantState.SPEAKING -> 0.55f
        else -> 0f
    }
    val alpha by animateFloatAsState(target, tween(450, easing = FastOutSlowInEasing), label = "edge_alpha")
    // Battery: once the glow has faded out (idle), stop the endless spin / breathe animations so no frames are requested.
    if (target == 0f && alpha < 0.01f) return
    val tr = rememberInfiniteTransition(label = "edge_glow")
    val spin by tr.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(if (state == AssistantState.THINKING) 1600 else if (state == AssistantState.SPEAKING) 5200 else 3400, easing = LinearEasing),
            RepeatMode.Restart
        ),
        label = "edge_spin"
    )
    val breathe by tr.animateFloat(
        initialValue = 0.82f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "edge_breathe"
    )
    Canvas(modifier.fillMaxSize()) {
        if (alpha < 0.01f) return@Canvas
        val c = Offset(size.width / 2f, size.height / 2f)
        // colours slide around the screen edge; sampled afresh each frame so the loop is smooth
        val stops = 10
        val colors = List(stops + 1) { i -> paletteAt(i / stops.toFloat() + spin) }
        val corner = CornerRadius(44.dp.toPx())
        val widths = floatArrayOf(44f, 28f, 16f, 8f, 3f)
        val alphas = floatArrayOf(0.05f, 0.09f, 0.16f, 0.34f, 0.95f)
        for (k in widths.indices) {
            drawRoundRect(
                brush = Brush.sweepGradient(colors, center = c),
                cornerRadius = corner,
                style = Stroke(width = widths[k].dp.toPx()),
                alpha = (alphas[k] * alpha * breathe).coerceIn(0f, 1f)
            )
        }
    }
}
