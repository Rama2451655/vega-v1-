package com.vega.assistant.ui.components

import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin

private val WordCyan = Color(0xFF4DE8E0)
private val WordAqua = Color(0xFF5BC8FF)
private val WordBlue = Color(0xFF7C8CFF)
private val WordViolet = Color(0xFFB07CFF)
private const val WORD_LETTER_SPACING = 0.14f

private class WordLayout(
    val tx: FloatArray,
    val ty: FloatArray,
    val textSize: Float,
    val left: Float,
    val baseline: Float,
    val textWidth: Float
)

private fun wordHash(n: Float): Float {
    val v = sin(n) * 43758.5453f
    return v - floor(v)
}

private fun newWordPaint(): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    letterSpacing = WORD_LETTER_SPACING
}

/** Rasterises [word] once and samples it into a grid of target points (the particles that will form the word). */
private fun buildWordLayout(word: String, w: Int, h: Int, density: Float): WordLayout {
    val paint = newWordPaint().apply { textSize = 100f }
    val measured = paint.measureText(word).coerceAtLeast(1f)
    val ts = (100f * (w * 0.86f) / measured).coerceAtMost(h * 0.15f)
    paint.textSize = ts
    val tw = paint.measureText(word)
    val left = (w - tw) / 2f
    val fm = paint.fontMetrics
    val bmpH = ((fm.descent - fm.ascent) + 6f).toInt().coerceAtLeast(8)
    val bmp = Bitmap.createBitmap(w, bmpH, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    paint.color = android.graphics.Color.WHITE
    val baselineInBmp = -fm.ascent + 3f
    c.drawText(word, left, baselineInBmp, paint)
    val pixels = IntArray(w * bmpH)
    bmp.getPixels(pixels, 0, w, 0, 0, w, bmpH)
    bmp.recycle()
    val step = max(3, (3.4f * density).toInt())
    val top = h * 0.40f - bmpH / 2f
    val xs = ArrayList<Float>()
    val ys = ArrayList<Float>()
    var y = 0
    while (y < bmpH) {
        var x = 0
        while (x < w) {
            if ((pixels[y * w + x] ushr 24) > 128) { xs.add(x.toFloat()); ys.add(top + y) }
            x += step
        }
        y += step
    }
    return WordLayout(xs.toFloatArray(), ys.toFloatArray(), ts, left, top + baselineInBmp, tw)
}

/**
 * Glowing particles swirl in from all around the screen and settle into [word]; at the end a crisp neon
 * version of the word fades in on top. [progress] runs 0 -> 1 over the formation.
 */
@Composable
fun NexaWordFormation(
    word: String,
    progress: Float,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current.density
    val twinkleT = rememberInfiniteTransition(label = "word_twinkle")
    val twinkle by twinkleT.animateFloat(
        initialValue = 0f, targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing)),
        label = "word_twinkle_v"
    )
    var layout by remember(word) { mutableStateOf<WordLayout?>(null) }
    val textPaint = remember { newWordPaint() }

    Canvas(
        modifier = modifier.onSizeChanged { sz ->
            if (sz.width > 0 && sz.height > 0) layout = buildWordLayout(word, sz.width, sz.height, density)
        }
    ) {
        val L = layout ?: return@Canvas
        val n = L.tx.size
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h * 0.40f
        val buckets = Array(4) { ArrayList<Offset>(n / 3 + 1) }
        val whites = ArrayList<Offset>()
        for (i in 0 until n) {
            val h1 = wordHash(i * 1.7f)
            val h2 = wordHash(i * 3.1f + 5f)
            val h3 = wordHash(i * 7.3f + 11f)
            val delay = 0.30f * h3
            val local = ((progress - delay) / 0.62f).coerceIn(0f, 1f)
            if (local <= 0f) continue
            val inv = 1f - local
            val e = 1f - inv * inv * inv
            val sa = h1 * 2f * PI.toFloat()
            val sr = max(w, h) * (0.45f + 0.5f * h2)
            val vx0 = (cx + cos(sa) * sr - L.tx[i]) * (1f - e)
            val vy0 = (cy + sin(sa) * sr - L.ty[i]) * (1f - e)
            val ang = (1f - e) * 2.4f
            val ca = cos(ang); val sn = sin(ang)
            var px = L.tx[i] + vx0 * ca - vy0 * sn
            var py = L.ty[i] + vx0 * sn + vy0 * ca
            if (e >= 1f) {
                px += sin(twinkle + h1 * 20f) * 0.8f * density
                py += cos(twinkle + h2 * 20f) * 0.8f * density
            }
            val o = Offset(px, py)
            if (h1 > 0.93f) whites.add(o)
            else buckets[((L.tx[i] / w) * 3.99f).toInt().coerceIn(0, 3)].add(o)
        }
        val colors = listOf(WordCyan, WordAqua, WordBlue, WordViolet)
        for (k in 0..3) {
            if (buckets[k].isEmpty()) continue
            drawPoints(buckets[k], PointMode.Points, colors[k].copy(alpha = 0.22f), 7f * density, StrokeCap.Round, blendMode = BlendMode.Plus)
            drawPoints(buckets[k], PointMode.Points, colors[k].copy(alpha = 0.95f), 2.6f * density, StrokeCap.Round)
        }
        if (whites.isNotEmpty()) {
            drawPoints(whites, PointMode.Points, Color.White.copy(alpha = 0.95f), 3.2f * density, StrokeCap.Round)
        }

        // Crisp neon word fades in once the particles have landed
        val fill = ((progress - 0.82f) / 0.18f).coerceIn(0f, 1f)
        if (fill > 0f) {
            textPaint.textSize = L.textSize
            textPaint.shader = LinearGradient(
                L.left, 0f, L.left + L.textWidth, 0f,
                intArrayOf(WordCyan.toArgb(), WordBlue.toArgb(), WordViolet.toArgb()),
                null, Shader.TileMode.CLAMP
            )
            textPaint.setShadowLayer(16f * density, 0f, 0f, WordCyan.copy(alpha = 0.9f).toArgb())
            textPaint.alpha = (fill * 255).toInt()
            drawContext.canvas.nativeCanvas.drawText(word, L.left, L.baseline, textPaint)
        }
    }
}
