package com.vega.assistant.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vega.assistant.ui.theme.NeonCyan
import com.vega.assistant.ui.theme.NeonPurple
import com.vega.assistant.ui.theme.NeonViolet
import com.vega.assistant.ui.theme.TextPrimary
import com.vega.assistant.ui.theme.TextSecondary
import com.vega.assistant.voice.EnrollPhase
import com.vega.assistant.voice.EnrollUi
import kotlin.math.abs
import kotlin.math.sin

private val SiriPink = Color(0xFFFF5FA2)
private val AlexaBlue = Color(0xFF00CAFF)
private val GoogleBlue = Color(0xFF4285F4)
private val GoogleRed = Color(0xFFEA4335)
private val GoogleYellow = Color(0xFFFBBC05)
private val GoogleGreen = Color(0xFF34A853)

/**
 * "Only my voice" enrollment popup.
 * 1) Intro: a Siri + Alexa + Google style command sheet, so you see what the assistant understands, then "Start".
 * 2) Recording: live orb + waveform that move with your real microphone level, step dots, the phrase to say.
 * 3) Result: locked in, or a clear reason to try again.
 */
@Composable
fun VoiceEnrollDialog(
    assistantName: String,
    ui: EnrollUi,
    level: Float,
    alreadyEnrolled: Boolean,
    reducedMotion: Boolean,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onClose: () -> Unit
) {
    val recording = ui.phase != EnrollPhase.IDLE && ui.phase != EnrollPhase.DONE && ui.phase != EnrollPhase.FAILED
    Dialog(
        onDismissRequest = { if (!recording) onClose() },
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = !recording)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(Brush.verticalGradient(listOf(Color(0xFF111A33), Color(0xFF0A1022))))
                .border(1.dp, Brush.linearGradient(listOf(NeonCyan.copy(0.7f), NeonViolet.copy(0.7f))), RoundedCornerShape(28.dp))
                .padding(20.dp)
        ) {
            when (ui.phase) {
                EnrollPhase.IDLE -> IntroSheet(assistantName, alreadyEnrolled, onStart, onClose)
                EnrollPhase.DONE -> ResultSheet(true, ui.message, ui.quality, ui.testScore, assistantName, onStart, onClose)
                EnrollPhase.FAILED -> ResultSheet(false, ui.message, "", -1, assistantName, onStart, onClose)
                else -> RecordingSheet(ui, level, reducedMotion, onCancel)
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.IntroSheet(name: String, alreadyEnrolled: Boolean, onStart: () -> Unit, onClose: () -> Unit) {
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(NeonCyan.copy(0.16f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Lock, null, tint = NeonCyan, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text("Only my voice", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Text("Teach $name your voice: ${com.vega.assistant.voice.EnrollPlan.TOTAL} short sentences, about ${com.vega.assistant.voice.EnrollPlan.APPROX_SECONDS} seconds", color = TextSecondary, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(14.dp))
        Text("Talk to $name your way", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        Text("After enrolling, these all work, and only for you.", color = TextSecondary, fontSize = 12.sp)
        Spacer(Modifier.height(10.dp))

        BrandCard("Siri style", "Short and natural", listOf(SiriPink, NeonViolet), listOf("Hey $name", "Hi $name, what's up", "$name, remind me at 6 pm")) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(Brush.linearGradient(listOf(SiriPink, NeonViolet))))
        }
        Spacer(Modifier.height(8.dp))
        BrandCard("Alexa style", "Say the name, then the task", listOf(AlexaBlue, Color(0xFF0050FF)), listOf("$name, play some music", "$name, set a timer for 5 minutes", "$name, turn on the torch")) {
            Box(Modifier.size(10.dp).clip(CircleShape).border(2.dp, AlexaBlue, CircleShape))
        }
        Spacer(Modifier.height(8.dp))
        BrandCard("Google style", "Ask anything, get an answer", listOf(GoogleBlue, GoogleGreen), listOf("Ok $name, what's the weather?", "Ok $name, open YouTube", "Ok $name, call Mom")) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                listOf(GoogleBlue, GoogleRed, GoogleYellow, GoogleGreen).forEach { Box(Modifier.size(5.dp).clip(CircleShape).background(it)) }
            }
        }
        Spacer(Modifier.height(8.dp))
        BrandCard("Autopilot", "Does the whole job on screen", listOf(NeonCyan, NeonPurple), listOf("$name, start autopilot", "Open WhatsApp and then message Ravi hi")) {
            Icon(Icons.Default.Mic, null, tint = NeonCyan, modifier = Modifier.size(12.dp))
        }
        Spacer(Modifier.height(12.dp))
        Text("How it keeps it only you", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        Spacer(Modifier.height(6.dp))
        ProtectRow("Siri", SiriPink, "Your wake phrase is matched to your voiceprint, and it keeps learning your voice over time.")
        ProtectRow("Alexa", AlexaBlue, "Every command is checked too, not just the wake word. Another voice is ignored.")
        ProtectRow("Google", GoogleBlue, "Calls, messages, payments and autopilot need a confident match, or I ask you to confirm.")
        Spacer(Modifier.height(10.dp))
        Text(
            "You'll say 8 short sentences, each a little differently (normal, soft, loud, quick, from arm's length), then one last test. It stops listening by itself when you finish talking. After that, $name keeps learning your voice every time you talk to it. Find a quiet spot.",
            color = TextSecondary, fontSize = 12.sp
        )
    }
    Spacer(Modifier.height(14.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick = onClose, modifier = Modifier.weight(1f)) { Text("Not now", color = TextSecondary) }
        Button(onClick = onStart, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = Color(0xFF04101A))) {
            Text(if (alreadyEnrolled) "Re-enroll" else "Start enrolling", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ProtectRow(tag: String, color: Color, text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Text(tag, color = color, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.width(52.dp))
        Text(text, color = TextSecondary, fontSize = 12.sp)
    }
}

@Composable
private fun BrandCard(title: String, subtitle: String, accent: List<Color>, commands: List<String>, badge: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(accent.first().copy(alpha = 0.09f))
            .border(1.dp, accent.first().copy(alpha = 0.35f), RoundedCornerShape(16.dp))
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            badge()
            Spacer(Modifier.width(8.dp))
            Text(title, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Spacer(Modifier.width(8.dp))
            Text(subtitle, color = TextSecondary, fontSize = 11.sp)
        }
        Spacer(Modifier.height(6.dp))
        commands.forEach { c ->
            Text("\u201C$c\u201D", color = accent.first().copy(alpha = 0.95f), fontSize = 13.sp, modifier = Modifier.padding(vertical = 2.dp))
        }
    }
}

@Composable
private fun RecordingSheet(ui: EnrollUi, level: Float, reducedMotion: Boolean, onCancel: () -> Unit) {
    val listening = ui.phase == EnrollPhase.LISTENING
    val ok = ui.phase == EnrollPhase.SAMPLE_OK
    val retry = ui.phase == EnrollPhase.SAMPLE_RETRY
    val accent = when {
        ok -> Color(0xFF34D399)
        retry -> Color(0xFFFFB454)
        listening -> NeonCyan
        else -> NeonViolet
    }
    val smooth by animateFloatAsState(if (listening) level else 0f, tween(90), label = "enroll_level")
    val t = rememberInfiniteTransition(label = "enroll_anim")
    val phase by t.animateFloat(0f, 6.2832f, infiniteRepeatable(tween(if (reducedMotion) 3000 else 1100, easing = LinearEasing), RepeatMode.Restart), label = "enroll_phase")

    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (ui.phase == EnrollPhase.PREPARING) "Getting set up" else if (ui.isTest) "Final test" else "Sentence ${ui.step.coerceAtLeast(1)} of ${ui.total}", color = TextSecondary, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (i in 1..ui.total) {
                val done = i < ui.step || (i == ui.step && ok)
                Box(
                    Modifier.size(if (i == ui.step) 10.dp else 8.dp).clip(CircleShape)
                        .background(if (done) Color(0xFF34D399) else if (i == ui.step) accent else Color.White.copy(0.18f))
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        // Orb: the rings grow with your real voice level.
        Box(Modifier.size(150.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(150.dp)) {
                val c = Offset(size.width / 2, size.height / 2)
                val base = size.minDimension * 0.26f
                val boost = if (reducedMotion) 0f else smooth
                for (k in 0..2) {
                    val r = base + (k + 1) * 11.dp.toPx() * (0.5f + boost) + if (listening && !reducedMotion) (sin(phase + k) * 3.dp.toPx()) else 0f
                    drawCircle(accent.copy(alpha = (0.30f - k * 0.08f).coerceAtLeast(0.05f)), radius = r, center = c, style = Stroke(width = 2.dp.toPx()))
                }
                drawCircle(Brush.radialGradient(listOf(accent.copy(0.95f), accent.copy(0.25f)), center = c, radius = base * 1.2f), radius = base * (1f + boost * 0.25f), center = c)
            }
            Icon(
                if (ok) Icons.Default.CheckCircle else Icons.Default.Mic, null,
                tint = Color(0xFF04101A), modifier = Modifier.size(34.dp)
            )
        }
        Spacer(Modifier.height(10.dp))
        // Live waveform
        Canvas(Modifier.fillMaxWidth().height(40.dp)) {
            val bars = 28
            val gap = 4.dp.toPx()
            val w = (size.width - gap * (bars - 1)) / bars
            for (i in 0 until bars) {
                val wave = 0.5f + 0.5f * sin(phase + i * 0.55f)
                val h = if (listening) (4.dp.toPx() + (size.height - 4.dp.toPx()) * (0.15f + 0.85f * smooth * (0.35f + 0.65f * abs(wave))).coerceIn(0f, 1f)) else 4.dp.toPx()
                drawRoundRect(accent.copy(alpha = if (listening) 0.9f else 0.35f), topLeft = Offset(i * (w + gap), (size.height - h) / 2), size = Size(w, h), cornerRadius = CornerRadius(w / 2))
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(ui.message.ifBlank { "Get ready\u2026" }, color = accent, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        Spacer(Modifier.height(10.dp))
        if (ui.phrase.isNotBlank()) {
            Text("Say", color = TextSecondary, fontSize = 12.sp)
            Text("\u201C${ui.phrase}\u201D", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 22.sp, textAlign = TextAlign.Center)
            Text(ui.style, color = TextSecondary, fontSize = 13.sp)
        }
        Spacer(Modifier.height(16.dp))
        TextButton(onClick = onCancel) { Text("Cancel", color = TextSecondary) }
    }
}

@Composable
private fun ResultSheet(success: Boolean, message: String, quality: String, testScore: Int, name: String, onRetry: () -> Unit, onClose: () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(
            if (success) Icons.Default.CheckCircle else Icons.Default.Warning, null,
            tint = if (success) Color(0xFF34D399) else Color(0xFFFFB454), modifier = Modifier.size(56.dp)
        )
        Spacer(Modifier.height(10.dp))
        Text(if (success) "Voice locked in" else "Couldn't finish", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        Spacer(Modifier.height(6.dp))
        Text(message, color = TextSecondary, fontSize = 13.sp, textAlign = TextAlign.Center)
        if (success && testScore >= 0) {
            Spacer(Modifier.height(12.dp))
            Text("Voice match test: $testScore%", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
            Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(Color.White.copy(0.12f))) {
                Box(Modifier.fillMaxWidth(testScore / 100f).height(8.dp).clip(CircleShape).background(if (testScore >= 60) Color(0xFF34D399) else Color(0xFFFFB454)))
            }
        }
        if (success) {
            Spacer(Modifier.height(10.dp))
            Text("Try: \u201CHey $name, what's the time?\u201D", color = NeonCyan, fontSize = 13.sp)
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!success) OutlinedButton(onClick = onRetry, modifier = Modifier.weight(1f)) { Text("Try again", color = NeonCyan) }
            Button(onClick = onClose, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = Color(0xFF04101A))) {
                Text(if (success) "Done" else "Close", fontWeight = FontWeight.Bold)
            }
        }
    }
}
