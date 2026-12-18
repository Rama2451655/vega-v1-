package com.vega.assistant.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.SwitchColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vega.assistant.ui.theme.NeonCyan
import com.vega.assistant.ui.theme.NeonViolet
import com.vega.assistant.ui.theme.TextPrimary
import com.vega.assistant.ui.theme.TextSecondary

/**
 * Soft outer glow drawn BEHIND the element (outside its bounds only), built from fading rings so it
 * needs no blur/RenderEffect and works on every API level. Static: it never animates or recomposes.
 */
fun Modifier.nexaGlow(
    color: Color = NeonCyan,
    radius: Dp = 18.dp,
    cornerRadius: Dp = 24.dp,
    alpha: Float = 0.38f
): Modifier = drawBehind {
    val steps = 7
    val r = radius.toPx()
    val ring = r / steps
    for (i in 1..steps) {
        val t = i / steps.toFloat()
        val grow = r * t
        val a = alpha * (1f - t) * (1f - t)
        drawRoundRect(
            color = color.copy(alpha = a),
            topLeft = Offset(-grow, -grow),
            size = Size(size.width + grow * 2f, size.height + grow * 2f),
            cornerRadius = CornerRadius(cornerRadius.toPx() + grow),
            style = Stroke(width = ring + 1f)
        )
    }
}

/**
 * Frosted-glass surface: dark translucent base, white tint, diagonal sheen, bright top highlight,
 * and a gradient rim that catches the accent colour.
 */
fun Modifier.nexaGlass(
    shape: Shape = RoundedCornerShape(20.dp),
    accent: Color = NeonCyan,
    strength: Float = 1f
): Modifier = this
    .clip(shape)
    .background(Color(0xFF0B1226).copy(alpha = 0.58f))
    .background(
        Brush.linearGradient(
            listOf(
                Color.White.copy(alpha = 0.16f * strength),
                Color.White.copy(alpha = 0.05f * strength),
                accent.copy(alpha = 0.08f * strength)
            )
        )
    )
    .border(
        width = 1.dp,
        brush = Brush.linearGradient(
            listOf(
                Color.White.copy(alpha = 0.50f),
                accent.copy(alpha = 0.28f),
                Color.White.copy(alpha = 0.06f),
                accent.copy(alpha = 0.38f)
            )
        ),
        shape = shape
    )
    .drawBehind {
        // glossy top sheen
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color.White.copy(alpha = 0.14f * strength), Color.Transparent),
                endY = size.height * 0.45f
            ),
            size = Size(size.width, size.height * 0.45f)
        )
        // accent light leaking in from the top-left corner
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(accent.copy(alpha = 0.18f * strength), Color.Transparent),
                center = Offset.Zero,
                radius = size.width * 0.55f
            ),
            radius = size.width * 0.55f,
            center = Offset.Zero
        )
    }

/** Glass surface with an outer accent glow, the standard look for panels, rows, chips and bars. */
fun Modifier.nexaGlassGlow(
    cornerRadius: Dp = 20.dp,
    accent: Color = NeonCyan,
    glowRadius: Dp = 14.dp,
    glowAlpha: Float = 0.28f,
    strength: Float = 1f
): Modifier = this
    .nexaGlow(color = accent, radius = glowRadius, cornerRadius = cornerRadius, alpha = glowAlpha)
    .nexaGlass(shape = RoundedCornerShape(cornerRadius), accent = accent, strength = strength)

/** Translucent glass text-field colours with a glowing focus border. */
@Composable
fun nexaGlassTextFieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedTextColor = TextPrimary,
    unfocusedTextColor = TextPrimary,
    cursorColor = NeonCyan,
    focusedBorderColor = NeonCyan,
    unfocusedBorderColor = Color.White.copy(alpha = 0.22f),
    focusedContainerColor = Color.White.copy(alpha = 0.09f),
    unfocusedContainerColor = Color.White.copy(alpha = 0.05f),
    focusedPlaceholderColor = TextSecondary,
    unfocusedPlaceholderColor = TextSecondary,
    focusedLabelColor = NeonCyan,
    unfocusedLabelColor = TextSecondary
)

/** Glowing neon switch. */
@Composable
fun nexaSwitchColors(): SwitchColors = SwitchDefaults.colors(
    checkedThumbColor = Color.White,
    checkedTrackColor = NeonCyan.copy(alpha = 0.80f),
    checkedBorderColor = NeonCyan,
    uncheckedThumbColor = TextSecondary,
    uncheckedTrackColor = Color.White.copy(alpha = 0.08f),
    uncheckedBorderColor = Color.White.copy(alpha = 0.25f)
)

internal val GlassViolet = NeonViolet
