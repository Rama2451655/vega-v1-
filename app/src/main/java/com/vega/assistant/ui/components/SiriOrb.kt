package com.vega.assistant.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vega.assistant.core.AppName
import com.vega.assistant.core.model.AssistantState
import kotlin.math.cos
import kotlin.math.sin

/**
 * Siri-style orb for the POP-UP: a dark glass sphere filled with soft, flowing blobs of
 * magenta / blue / cyan / violet / orange light that drift and blend, with a thin light rim and a glow.
 * Flows faster and wider while listening or speaking, calmer when idle.
 */
@Composable
fun SiriOrb(
    state: AssistantState,
    reducedMotion: Boolean,
    size: Dp = 56.dp,
    fill: Float = 0.42f,
    onClick: () -> Unit
) {
    val t = rememberInfiniteTransition(label = "siri_orb")
    val flowMs = when (state) {
        AssistantState.LISTENING -> 3500
        AssistantState.SPEAKING -> 2600
        AssistantState.THINKING -> 2200
        else -> 9000
    }
    val amp = when (state) {
        AssistantState.LISTENING -> 0.34f
        AssistantState.SPEAKING -> 0.42f
        AssistantState.THINKING -> 0.26f
        else -> 0.18f
    }
    val flow by t.animateFloat(0f, 360f, infiniteRepeatable(tween(flowMs, easing = LinearEasing)), label = "siri_flow")
    val breath by t.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(if (state == AssistantState.IDLE) 3000 else 800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "siri_breath"
    )
    val blobs = remember {
        listOf(
            Color(0xFFFF2D9B), // magenta-pink
            Color(0xFF2F6BFF), // blue
            Color(0xFF22D3EE), // cyan
            Color(0xFF9B5CFF), // violet
            Color(0xFFFF9A3C)  // orange
        )
    }

    Canvas(
        modifier = Modifier
            .size(size)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .semantics { contentDescription = "Talk to ${AppName.current}"; role = Role.Button }
    ) {
        val dim = this.size.minDimension
        val c = Offset(this.size.width / 2f, this.size.height / 2f)
        val b = if (reducedMotion) 0f else breath
        val r = dim * fill * (1f + 0.05f * b * (if (state == AssistantState.IDLE) 0.5f else 1f))
        val ang = if (reducedMotion) 0f else flow

        // outer glow
        val glowR = minOf(r * 1.6f, dim / 2f)
        drawCircle(
            brush = Brush.radialGradient(listOf(Color(0xFF7C5CFF).copy(alpha = 0.40f), Color.Transparent), center = c, radius = glowR),
            radius = glowR, center = c
        )
        // dark glass body
        drawCircle(
            brush = Brush.radialGradient(listOf(Color(0xFF1B1530), Color(0xFF05030C)), center = c, radius = r),
            radius = r, center = c
        )
        // flowing colour blobs, clipped to the sphere
        val clip = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, r)) }
        clipPath(clip) {
            blobs.forEachIndexed { i, col ->
                val phase = Math.toRadians((ang * (1f + i * 0.23f) + i * 72f).toDouble())
                val orbit = r * amp * (1.2f + 0.25f * i % 3)
                val bc = Offset(
                    c.x + (cos(phase) * orbit).toFloat(),
                    c.y + (sin(phase * (1.0 + i * 0.17)) * orbit).toFloat()
                )
                val br = r * (0.78f + 0.08f * i % 3 + 0.06f * b)
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(col.copy(alpha = 0.92f), col.copy(alpha = 0.45f), Color.Transparent),
                        center = bc, radius = br
                    ),
                    radius = br, center = bc
                )
            }
            // soft white core so the colours look like they glow from inside
            drawCircle(
                brush = Brush.radialGradient(listOf(Color.White.copy(alpha = 0.30f), Color.Transparent), center = c, radius = r * 0.55f),
                radius = r * 0.55f, center = c
            )
            // glass highlight, top-left
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(Color.White.copy(alpha = 0.55f), Color.Transparent),
                    center = Offset(c.x - r * 0.38f, c.y - r * 0.42f), radius = r * 0.45f
                ),
                radius = r * 0.45f, center = Offset(c.x - r * 0.38f, c.y - r * 0.42f)
            )
        }
        // thin light rim
        drawCircle(
            brush = Brush.sweepGradient(
                listOf(Color.White.copy(alpha = 0.85f), Color(0xFF9BE7FF).copy(alpha = 0.25f), Color(0xFFFF9BE0).copy(alpha = 0.5f), Color.White.copy(alpha = 0.85f)),
                center = c
            ),
            radius = r, center = c, style = Stroke(width = maxOf(1.2f, dim * 0.018f))
        )
    }
}
