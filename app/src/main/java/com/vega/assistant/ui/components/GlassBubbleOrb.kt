package com.vega.assistant.ui.components

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vega.assistant.core.AppName
import com.vega.assistant.core.model.AssistantState

/**
 * Pop-up orb, "glass bubble" style: a shiny glass sphere with a soft glow, a bright specular highlight, a light rim and a
 * slow inner swirl. It breathes while idle, pulses with ripples while listening / speaking and swirls faster while thinking.
 * Colour follows the assistant state. Tap behaves like the old orb.
 */
@Composable
fun GlassBubbleOrb(
    state: AssistantState,
    reducedMotion: Boolean,
    size: Dp = 56.dp,
    fill: Float = 0.42f,   // sphere radius as a fraction of the box; the rest is room for glow and ripple
    onClick: () -> Unit
) {
    val coreTarget: Color
    val deepTarget: Color
    when (state) {
        AssistantState.LISTENING -> { coreTarget = Color(0xFF4DFFD2); deepTarget = Color(0xFF006064) }
        AssistantState.THINKING -> { coreTarget = Color(0xFFB388FF); deepTarget = Color(0xFF311B92) }
        AssistantState.SPEAKING -> { coreTarget = Color(0xFFFF8AD8); deepTarget = Color(0xFF880E4F) }
        else -> { coreTarget = Color(0xFF4FC3F7); deepTarget = Color(0xFF1A237E) }
    }
    val core by animateColorAsState(coreTarget, tween(450), label = "glass_core")
    val deep by animateColorAsState(deepTarget, tween(450), label = "glass_deep")

    val transition = rememberInfiniteTransition(label = "glass_orb")
    val breathMs = when (state) {
        AssistantState.LISTENING -> 900
        AssistantState.SPEAKING -> 600
        AssistantState.THINKING -> 1500
        else -> 3200
    }
    val amp = when (state) {
        AssistantState.LISTENING -> 0.07f
        AssistantState.SPEAKING -> 0.10f
        AssistantState.THINKING -> 0.03f
        else -> 0.025f
    }
    val breath by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(breathMs, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "glass_breath"
    )
    val swirl by transition.animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(if (state == AssistantState.THINKING) 2600 else 9000, easing = LinearEasing)),
        label = "glass_swirl"
    )
    val ripple by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing)),
        label = "glass_ripple"
    )
    val rippleOn = state == AssistantState.LISTENING || state == AssistantState.SPEAKING

    Canvas(
        modifier = Modifier
            .size(size)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .semantics { contentDescription = "Talk to ${AppName.current}"; role = Role.Button }
    ) {
        val dim = this.size.minDimension
        val c = Offset(this.size.width / 2f, this.size.height / 2f)
        val b = if (reducedMotion) 0f else breath
        val r = dim * fill * (1f + amp * b)
        val light = lerp(core, Color.White, 0.55f)

        // 1. soft outer glow
        drawCircle(
            brush = Brush.radialGradient(listOf(core.copy(alpha = 0.38f), Color.Transparent), center = c, radius = minOf(r * 1.55f, dim / 2f)),
            radius = minOf(r * 1.55f, dim / 2f), center = c
        )
        // 2. ripple ring (listening / speaking)
        if (rippleOn && !reducedMotion) {
            drawCircle(
                color = core.copy(alpha = (1f - ripple) * 0.55f),
                radius = r + (dim / 2f - r - dim * 0.01f).coerceAtLeast(0f) * ripple, center = c,
                style = Stroke(width = dim * 0.02f)
            )
        }
        // 3. glass body: light upper-left, deep lower-right
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(lerp(core, Color.White, 0.35f), core, deep),
                center = Offset(c.x - r * 0.30f, c.y - r * 0.35f), radius = r * 1.5f
            ),
            radius = r, center = c
        )
        // 4. inner swirl of light
        rotate(degrees = if (reducedMotion) 0f else swirl, pivot = c) {
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(light.copy(alpha = 0.50f), Color.Transparent),
                    center = Offset(c.x + r * 0.38f, c.y + r * 0.22f), radius = r * 0.75f
                ),
                radius = r, center = c
            )
        }
        // 5. bottom caustic glow (light passing through the glass)
        drawCircle(
            brush = Brush.radialGradient(
                listOf(light.copy(alpha = 0.55f), Color.Transparent),
                center = Offset(c.x, c.y + r * 0.78f), radius = r * 0.62f
            ),
            radius = r, center = c
        )
        // 6. glass rim
        drawCircle(
            brush = Brush.sweepGradient(
                listOf(Color.White.copy(alpha = 0.15f), Color.White.copy(alpha = 0.85f), Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.50f), Color.White.copy(alpha = 0.15f)),
                center = c
            ),
            radius = r, center = c, style = Stroke(width = dim * 0.018f)
        )
        // 7. main specular highlight (tilted oval, upper left)
        val hlTop = c.y - r * 0.80f
        val hlLeft = c.x - r * 0.62f
        rotate(degrees = -25f, pivot = Offset(hlLeft + r * 0.39f, hlTop + r * 0.23f)) {
            drawOval(
                brush = Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.95f), Color.White.copy(alpha = 0.05f)),
                    startY = hlTop, endY = hlTop + r * 0.46f
                ),
                topLeft = Offset(hlLeft, hlTop), size = Size(r * 0.78f, r * 0.46f)
            )
        }
        // 8. small sparkle, lower right
        drawCircle(color = Color.White.copy(alpha = 0.65f), radius = r * 0.07f, center = Offset(c.x + r * 0.50f, c.y + r * 0.50f))
    }
}
