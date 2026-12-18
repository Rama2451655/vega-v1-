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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vega.assistant.core.AppName
import com.vega.assistant.core.model.AssistantState

/**
 * Alexa-style light ring for the IN-APP button: a dark disc with a glowing cyan/blue ring.
 * Idle = thin dim ring. Listening = bright full ring with a white "direction" arc at the bottom.
 * Thinking = a short bright arc spinning round. Speaking = the ring pulses.
 */
@Composable
fun AlexaRingOrb(
    state: AssistantState,
    reducedMotion: Boolean,
    size: Dp = 56.dp,
    onClick: () -> Unit
) {
    val cyan = Color(0xFF00CAFF)
    val blue = Color(0xFF0050FF)
    val t = rememberInfiniteTransition(label = "alexa_ring")
    val spin by t.animateFloat(0f, 360f, infiniteRepeatable(tween(if (state == AssistantState.THINKING) 1100 else 6000, easing = LinearEasing)), label = "alexa_spin")
    val pulse by t.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(if (state == AssistantState.SPEAKING) 520 else 1200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "alexa_pulse"
    )

    Canvas(
        modifier = Modifier
            .size(size)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .semantics { contentDescription = "Talk to ${AppName.current}"; role = Role.Button }
    ) {
        val dim = this.size.minDimension
        val c = Offset(this.size.width / 2f, this.size.height / 2f)
        val p = if (reducedMotion) 0f else pulse
        val r = dim * 0.36f
        val stroke = dim * (when (state) {
            AssistantState.IDLE -> 0.045f
            AssistantState.SPEAKING -> 0.07f + 0.02f * p
            else -> 0.075f
        })
        val ringAlpha = if (state == AssistantState.IDLE) 0.55f else 1f

        // glow behind the ring
        val glowR = minOf(r * 1.5f, dim / 2f)
        drawCircle(
            brush = Brush.radialGradient(
                listOf(cyan.copy(alpha = if (state == AssistantState.IDLE) 0.14f else 0.34f + 0.1f * p), Color.Transparent),
                center = c, radius = glowR
            ),
            radius = glowR, center = c
        )
        // dark disc
        drawCircle(
            brush = Brush.radialGradient(listOf(Color(0xFF0B1B2B), Color(0xFF020609)), center = c, radius = r),
            radius = r, center = c
        )
        val tl = Offset(c.x - r, c.y - r)
        val sz = Size(r * 2, r * 2)
        // full ring
        drawArc(
            brush = Brush.sweepGradient(listOf(cyan.copy(alpha = ringAlpha), blue.copy(alpha = ringAlpha), cyan.copy(alpha = ringAlpha)), center = c),
            startAngle = 0f, sweepAngle = 360f, useCenter = false, topLeft = tl, size = sz,
            style = Stroke(width = stroke)
        )
        when (state) {
            AssistantState.LISTENING -> {
                // Alexa's white-ish arc at the bottom while she hears you
                drawArc(
                    color = Color(0xFFE6FBFF), startAngle = 60f, sweepAngle = 60f, useCenter = false,
                    topLeft = tl, size = sz, style = Stroke(width = stroke * 1.15f, cap = StrokeCap.Round)
                )
            }
            AssistantState.THINKING -> {
                rotate(if (reducedMotion) 0f else spin, pivot = c) {
                    drawArc(
                        color = Color.White, startAngle = -20f, sweepAngle = 70f, useCenter = false,
                        topLeft = tl, size = sz, style = Stroke(width = stroke * 1.1f, cap = StrokeCap.Round)
                    )
                }
            }
            else -> Unit
        }
    }
}
