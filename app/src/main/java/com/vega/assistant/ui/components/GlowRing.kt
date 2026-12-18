package com.vega.assistant.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vega.assistant.ui.theme.NeonCyan
import com.vega.assistant.ui.theme.NeonViolet
import kotlin.math.min

/** Colours that slowly travel around every Meghana ring. */
val GlowRingColors: List<Color> = listOf(
    NeonCyan, Color(0xFF34D399), Color(0xFFFFFFFF), NeonViolet, Color(0xFFFF7AD9), NeonCyan
)

/**
 * The bright, glowing, perfectly round ring that replaces the old parrots everywhere
 * (pop-up, voice screen, splash, mic button). Colours travel around it; it breathes softly.
 *
 * @param fraction ring radius as a fraction of half the smaller side (the glow needs the rest of the room)
 */
@Composable
fun GlowRing(
    modifier: Modifier = Modifier,
    colors: List<Color> = GlowRingColors,
    thickness: Dp = 4.dp,
    intensity: Float = 1f,
    spinMillis: Int = 3600,
    reducedMotion: Boolean = false,
    fraction: Float = 0.78f
) {
    val tr = rememberInfiniteTransition(label = "glow_ring")
    val spin by tr.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(spinMillis, easing = LinearEasing), RepeatMode.Restart),
        label = "glow_ring_spin"
    )
    val breathe by tr.animateFloat(
        initialValue = 0.80f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "glow_ring_breathe"
    )
    Canvas(modifier) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val r = min(size.width, size.height) / 2f * fraction
        val t = thickness.toPx()
        val b = if (reducedMotion) 1f else breathe
        val widths = floatArrayOf(3.6f, 2.4f, 1.6f, 1.0f)
        val alphas = floatArrayOf(0.10f, 0.20f, 0.45f, 1.0f)
        rotate(if (reducedMotion) 0f else spin, pivot = c) {
            val brush = Brush.sweepGradient(colors, center = c)
            for (k in widths.indices) {
                drawCircle(
                    brush = brush,
                    radius = r,
                    center = c,
                    alpha = (alphas[k] * intensity * b).coerceIn(0f, 1f),
                    style = Stroke(width = t * widths[k], cap = StrokeCap.Round)
                )
            }
        }
        // bright white-hot inner edge, so the ring reads as "lit"
        drawCircle(
            color = Color.White.copy(alpha = (0.55f * intensity * b).coerceIn(0f, 1f)),
            radius = r,
            center = c,
            style = Stroke(width = (t * 0.28f).coerceAtLeast(1f))
        )
    }
}
