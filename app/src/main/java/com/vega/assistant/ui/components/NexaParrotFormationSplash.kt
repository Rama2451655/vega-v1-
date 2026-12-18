package com.vega.assistant.ui.components

import com.vega.assistant.core.AppName
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.vega.assistant.R
import com.vega.assistant.ui.theme.AmoledVoid
import com.vega.assistant.ui.theme.NeonCyan
import com.vega.assistant.ui.theme.NeonViolet
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

private data class ParrotAgent(
    val startNormX: Float,
    val startNormY: Float,
    val letterIndex: Int,
    val targetLocalX: Float,
    val targetLocalY: Float,
    val phaseOffset: Float,
    val wingSpeedMult: Float,
    val isCyanPrimary: Boolean
)

@Composable
fun NexaParrotFormationSplash(
    assistantName: String,
    reducedMotion: Boolean,
    onFinished: () -> Unit
) {
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        started = true
        delay(if (reducedMotion) 1100L else 2800L)
        onFinished()
    }

    val assemblyProgress by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (reducedMotion) 500 else 1900,
            easing = FastOutSlowInEasing
        ),
        label = "nexa_parrot_assembly"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "parrot_wings_and_aura")
    val wingFlapPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 380, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wing_flap"
    )

    val parrots = remember {
        listOf(
            ParrotAgent(-0.16f, -0.08f, 0, -0.8f, -0.9f, 0.0f, 1.08f, true),
            ParrotAgent(-0.22f, 0.52f, 0, -0.8f, 0.0f, 0.7f, 0.96f, false),
            ParrotAgent(-0.14f, 1.14f, 0, -0.8f, 0.9f, 1.4f, 1.12f, true),
            ParrotAgent(0.24f, -0.16f, 0, 0.0f, 0.0f, 2.1f, 1.02f, false),
            ParrotAgent(0.36f, 1.16f, 0, 0.8f, -0.9f, 2.8f, 1.09f, true),
            ParrotAgent(0.12f, -0.18f, 1, -0.75f, -0.9f, 0.4f, 1.14f, false),
            ParrotAgent(0.46f, -0.15f, 1, 0.75f, -0.9f, 1.1f, 0.98f, true),
            ParrotAgent(0.18f, 1.16f, 1, -0.35f, 0.0f, 1.9f, 1.05f, true),
            ParrotAgent(0.42f, 1.18f, 1, -0.75f, 0.9f, 2.5f, 0.94f, false),
            ParrotAgent(0.56f, -0.12f, 1, 0.75f, 0.9f, 3.1f, 1.07f, true),
            ParrotAgent(0.66f, -0.16f, 2, -0.8f, -0.9f, 0.2f, 1.04f, true),
            ParrotAgent(1.14f, 0.14f, 2, 0.8f, -0.9f, 0.9f, 1.15f, false),
            ParrotAgent(0.72f, 1.14f, 2, 0.0f, 0.0f, 1.7f, 1.00f, true),
            ParrotAgent(1.18f, 0.86f, 2, -0.8f, 0.9f, 2.4f, 1.06f, false),
            ParrotAgent(0.86f, 1.18f, 2, 0.8f, 0.9f, 3.0f, 0.95f, true),
            ParrotAgent(0.96f, -0.16f, 3, 0.0f, -0.95f, 0.5f, 1.10f, false),
            ParrotAgent(1.20f, 0.34f, 3, -0.55f, 0.1f, 1.2f, 0.98f, true),
            ParrotAgent(1.16f, 0.66f, 3, 0.55f, 0.1f, 2.0f, 1.12f, false),
            ParrotAgent(1.22f, 1.06f, 3, -0.85f, 0.9f, 2.7f, 1.02f, true),
            ParrotAgent(1.06f, 1.16f, 3, 0.85f, 0.9f, 3.3f, 1.06f, false)
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AmoledVoid)
            .clickable { onFinished() },
        contentAlignment = Alignment.Center
    ) {
        // 3D warp tunnel + shockwave (stars stream out of the logo point, then calm down)
        SplashWarpField(progress = { assemblyProgress }, reducedMotion = reducedMotion)

        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        NeonCyan.copy(alpha = 0.22f),
                        NeonViolet.copy(alpha = 0.18f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.5f, size.height * 0.45f),
                    radius = size.width * 0.75f
                ),
                radius = size.width * 0.75f,
                center = Offset(size.width * 0.5f, size.height * 0.45f)
            )
        }

        Image(
            painter = painterResource(id = R.drawable.nexa_orb_3d),
            contentDescription = "${AppName.current} Orb",
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier
                .size(160.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .graphicsLayer {
                    translationY = 130.dp.toPx()
                    val s = 0.4f + 0.6f * assemblyProgress
                    scaleX = s
                    scaleY = s
                }
        )

        val t = assemblyProgress
        val easeT = 1f - (1f - t) * (1f - t) * (1f - t)

        parrots.forEach { p ->
            val startNormX = p.startNormX
            val startNormY = p.startNormY
            val targetLocalX = p.targetLocalX
            val targetLocalY = p.targetLocalY
            val flap = if (reducedMotion) 0f else sin(wingFlapPhase * p.wingSpeedMult + p.phaseOffset)

            Image(
                painter = painterResource(id = R.drawable.nexa_lovebirds_3d),
                contentDescription = null,
                modifier = Modifier
                    .size(72.dp)
                    .graphicsLayer {
                        val w = size.width
                        val h = size.height
                        val sx = startNormX * w
                        val sy = startNormY * h
                        val wordLeft = w * 0.10f
                        val slotW = (w * 0.80f) / 4f
                        val lx = slotW * 0.35f
                        val ly = slotW * 0.50f
                        val tx = wordLeft + slotW * (p.letterIndex + 0.5f) + targetLocalX * lx
                        val ty = h * 0.45f + targetLocalY * ly
                        val curX = sx + (tx - sx) * easeT
                        val curY = sy + (ty - sy) * easeT
                        val dx = tx - curX
                        val dy = ty - curY
                        val headingDeg = (atan2(dy, dx) * (180.0 / PI)).toFloat() + 90f

                        translationX = curX - w * 0.5f
                        translationY = curY - h * 0.5f
                        scaleY = 0.85f + 0.22f * flap
                        rotationZ = if (t < 0.9f) headingDeg else flap * 12f
                    }
            )
        }
    }
}
