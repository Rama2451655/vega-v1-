package com.vega.assistant.ui.components

import com.vega.assistant.core.AppName
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.vega.assistant.ui.theme.AmoledVoid
import com.vega.assistant.ui.theme.NeonCyan
import com.vega.assistant.ui.theme.NeonPurple
import com.vega.assistant.ui.theme.TextPrimary
import com.vega.assistant.ui.theme.TextSecondary
import com.vega.assistant.voice.VoiceAndSystemController.OfflineSpeechState
import com.vega.assistant.voice.VoiceAndSystemController.OfflineVoiceInfo

internal fun Context.findLifecycleOwner(): LifecycleOwner? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is LifecycleOwner) return c
        c = c.baseContext
    }
    return null
}

/**
 * Offline voices hub, shown in Settings:
 *  1. Offline speech pack (voice commands without internet), downloaded inside the app on Android 13+.
 *  2. Offline text-to-speech voices: installed ones can be previewed and chosen right here. Android only
 *     lets the speech engine itself download voice data, so "Download" opens that engine's downloader
 *     and the list refreshes automatically when you come back.
 */
@Composable
fun OfflineVoicesCard(
    languageTag: String,
    selectedVoiceName: String,
    voices: List<OfflineVoiceInfo>,
    speech: OfflineSpeechState,
    onRefresh: () -> Unit,
    onCheckSpeech: () -> Unit,
    onDownloadSpeech: () -> Unit,
    onOpenDownloader: () -> Unit,
    onPreview: (String) -> Unit,
    onUse: (String) -> Unit
) {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        onRefresh()
        onCheckSpeech()
        val owner = context.findLifecycleOwner()
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) onRefresh() }
        owner?.lifecycle?.addObserver(obs)
        onDispose { owner?.lifecycle?.removeObserver(obs) }
    }

    var showAll by remember { mutableStateOf(false) }
    var showDownloadable by remember { mutableStateOf(false) }
    val installed = voices.filter { it.installed }
    val downloadable = voices.filter { !it.installed }
    val shownInstalled = if (showAll) installed else installed.take(6)
    val shownDownloadable = downloadable.take(if (showDownloadable) 40 else 5)

    GlassCard(accentColor = NeonCyan, reducedMotion = false) {
        Text("Offline Voices", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = NeonPurple)
        Text(
            "Download voices once, then ${AppName.current} speaks and listens without internet.",
            style = MaterialTheme.typography.bodySmall, color = TextSecondary
        )

        // ---- 1. Offline speech recognition pack ----
        Spacer(Modifier.height(12.dp))
        Text("Voice commands (listening)", color = TextPrimary, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(2.dp))
        Text(
            "Language: $languageTag" + if (speech.message.isNotBlank()) "  \u2022  ${speech.message}" else "",
            style = MaterialTheme.typography.bodySmall,
            color = if (speech.installed) NeonCyan else TextSecondary
        )
        if (speech.downloading) {
            Spacer(Modifier.height(6.dp))
            if (speech.progress in 0..100) {
                LinearProgressIndicator(progress = { speech.progress / 100f }, modifier = Modifier.fillMaxWidth(), color = NeonCyan, trackColor = Color.White.copy(alpha = 0.12f))
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = NeonCyan, trackColor = Color.White.copy(alpha = 0.12f))
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = onDownloadSpeech,
                enabled = speech.supported && !speech.installed && !speech.downloading,
                modifier = Modifier.nexaGlow(NeonCyan, 10.dp, 20.dp, 0.45f),
                colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = AmoledVoid)
            ) {
                Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (speech.installed) "Installed" else "Download")
            }
            OutlinedButton(onClick = onCheckSpeech) { Text("Check", color = NeonCyan) }
        }

        // ---- 2. Offline speaking voices ----
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Speaking voices", color = TextPrimary, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, contentDescription = "Refresh voices", tint = NeonCyan) }
        }
        if (installed.isEmpty()) {
            Text("No offline voices found yet. Download one below.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        shownInstalled.forEach { v ->
            val selected = v.name == selectedVoiceName
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp)
                    .nexaGlassGlow(cornerRadius = 14.dp, accent = if (selected) NeonCyan else NeonPurple, glowRadius = 8.dp, glowAlpha = if (selected) 0.34f else 0.10f)
                    .clickable { onUse(v.name) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(v.label, color = TextPrimary, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text(if (v.highQuality) "High quality \u2022 works offline" else "Works offline", color = TextSecondary, style = MaterialTheme.typography.labelSmall)
                }
                IconButton(onClick = { onPreview(v.name) }) { Icon(Icons.Default.PlayArrow, contentDescription = "Preview voice", tint = NeonCyan) }
                if (selected) Icon(Icons.Default.CheckCircle, contentDescription = "Selected", tint = NeonCyan)
                else TextButton(onClick = { onUse(v.name) }) { Text("Use", color = NeonCyan) }
            }
        }
        if (installed.size > 6) {
            TextButton(onClick = { showAll = !showAll }) { Text(if (showAll) "Show fewer" else "Show all ${installed.size}", color = NeonCyan) }
        }

        // ---- Voices that can still be downloaded ----
        Spacer(Modifier.height(12.dp))
        Text("Available to download", color = TextPrimary, fontWeight = FontWeight.SemiBold)
        shownDownloadable.forEach { v ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp)
                    .clickable { onOpenDownloader() }
                    .nexaGlass(shape = RoundedCornerShape(14.dp), accent = NeonPurple, strength = 0.7f)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(v.label, color = TextPrimary, style = MaterialTheme.typography.bodyMedium)
                    Text("Not downloaded", color = TextSecondary, style = MaterialTheme.typography.labelSmall)
                }
                Icon(Icons.Default.CloudDownload, contentDescription = "Download voice", tint = NeonCyan)
            }
        }
        if (downloadable.size > 5) {
            TextButton(onClick = { showDownloadable = !showDownloadable }) {
                Text(if (showDownloadable) "Show fewer" else "Show more (${downloadable.size - 5})", color = NeonCyan)
            }
        }
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = onOpenDownloader,
            modifier = Modifier.fillMaxWidth().nexaGlow(NeonCyan, 12.dp, 20.dp, 0.45f),
            colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = AmoledVoid)
        ) {
            Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Download more voices")
        }
        Text(
            "Tap a voice to download it in the speech engine's screen, then come back. New voices appear here automatically.",
            style = MaterialTheme.typography.labelSmall, color = TextSecondary, modifier = Modifier.padding(top = 6.dp)
        )
    }
}
