package com.vega.assistant.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vega.assistant.ui.theme.NeonCyan

private val CallGreen = Color(0xFF22C55E)
private val CallMint = Color(0xFF34D399)
private val CallRed = Color(0xFFFF4D6D)

/**
 * Incoming-call card: pulsing avatar, big caller name, the number underneath, a flowing green border, and two large
 * Answer / Reject buttons. Voice still works too ("answer" / "reject" are heard without the wake name).
 */
@Composable
fun IncomingCallCard(
    label: String,
    title: String,
    subtitle: String,
    initial: String?,
    hint: String,
    onAnswer: () -> Unit,
    onReject: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tr = rememberInfiniteTransition(label = "call_card")
    val pulse by tr.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart),
        label = "call_pulse"
    )
    val flow by tr.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(3200, easing = LinearEasing), RepeatMode.Restart),
        label = "call_flow"
    )
    val shape = RoundedCornerShape(30.dp)
    val borderColors = listOf(CallGreen, NeonCyan, CallMint, CallGreen)

    Box(modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 14.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(Brush.verticalGradient(listOf(Color(0xF2102A2A), Color(0xF20A1424))))
                .drawBehind {
                    val w = size.width
                    val shift = flow * w * 2f
                    drawRoundRect(
                        brush = Brush.linearGradient(
                            colors = borderColors,
                            start = Offset(-w + shift, 0f),
                            end = Offset(shift, size.height),
                            tileMode = TileMode.Mirror
                        ),
                        cornerRadius = CornerRadius(30.dp.toPx()),
                        style = Stroke(width = 2.2.dp.toPx())
                    )
                }
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Avatar with two soft rings that spread outwards, like a ringing phone.
                Box(modifier = Modifier.size(84.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.matchParentSize()) {
                        val base = 30.dp.toPx()
                        for (k in 0..1) {
                            val q = (pulse + k * 0.5f) % 1f
                            drawCircle(
                                color = CallGreen.copy(alpha = (1f - q) * 0.45f),
                                radius = base + (size.minDimension / 2f - base) * q,
                                center = center,
                                style = Stroke(width = 2.dp.toPx())
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(60.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(CallGreen, NeonCyan))),
                        contentAlignment = Alignment.Center
                    ) {
                        if (!initial.isNullOrBlank()) {
                            Text(initial, color = Color(0xFF062016), fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
                        } else {
                            Icon(Icons.Default.Call, null, tint = Color(0xFF062016), modifier = Modifier.size(28.dp))
                        }
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.6.sp,
                        color = CallMint
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (subtitle.isNotBlank()) {
                        Spacer(Modifier.height(1.dp))
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFB7C6E4),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                CallButton("Reject", CallRed, Icons.Default.CallEnd, onReject, Modifier.weight(1f))
                CallButton("Answer", CallGreen, Icons.Default.Call, onAnswer, Modifier.weight(1f))
            }
            if (hint.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = hint,
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF8FA0BF),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun CallButton(
    text: String,
    color: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .height(50.dp)
            .clip(RoundedCornerShape(25.dp))
            .background(color)
            .semantics { contentDescription = text }
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
    }
}
