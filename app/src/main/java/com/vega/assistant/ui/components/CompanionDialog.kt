package com.vega.assistant.ui.components

import android.app.TimePickerDialog
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vega.assistant.core.companion.CompanionCharacter
import com.vega.assistant.core.companion.CompanionLanguage
import com.vega.assistant.core.companion.CompanionProfile
import com.vega.assistant.core.companion.CompanionStore
import com.vega.assistant.service.CheckInSlot
import com.vega.assistant.service.CompanionCheckIn
import com.vega.assistant.ui.theme.NeonCyan
import com.vega.assistant.ui.theme.TextPrimary
import com.vega.assistant.ui.theme.TextSecondary

private val DialogBg = Color(0xFF0E1530)

/**
 * Settings card: a switch for companion mode. Turning it on for the first time opens the registration popup;
 * if the person cancels, the switch stays off.
 */
@Composable
fun CompanionSettingsCard(defaultLanguageTag: String = "en-IN", onChanged: () -> Unit = {}, onCall: () -> Unit = {}) {
    val context = LocalContext.current
    remember { CompanionStore.init(context); true }
    var on by remember { mutableStateOf(CompanionStore.isActive()) }
    var profile by remember { mutableStateOf(CompanionStore.profile()) }
    var showRegister by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var checkIns by remember { mutableStateOf(CompanionStore.checkInsOn()) }

    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text("Companion (beat loneliness)", color = TextPrimary)
                Text(
                    "A caring friend or family member to talk to. Private: stays only on this phone, encrypted, never shared.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
            }
            Switch(
                checked = on,
                onCheckedChange = { want ->
                    if (want) {
                        if (CompanionStore.profile() == null) showRegister = true
                        else { CompanionStore.setEnabled(true); on = true; onChanged() }
                    } else {
                        CompanionStore.setEnabled(false); on = false; onChanged()
                    }
                },
                colors = nexaSwitchColors()
            )
        }
        val p = profile
        if (p != null) {
            Text(
                "${p.characterName} (${p.character.label}) \u2022 ${p.profession} \u2022 ${p.language.label}",
                style = MaterialTheme.typography.labelMedium,
                color = NeonCyan,
                modifier = Modifier.padding(top = 4.dp)
            )
            Row(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Daily check-ins", color = TextPrimary)
                    Text(
                        "${p.characterName} asks you by voice at the times below, then listens to your answer. The wake-up repeats every 5 minutes (up to 3 times) until you answer. Say \"later\" or \"10 more minutes\" to snooze.",
                        style = MaterialTheme.typography.labelSmall, color = TextSecondary
                    )
                }
                Switch(checked = checkIns, onCheckedChange = { checkIns = it; CompanionStore.setCheckIns(it) }, colors = nexaSwitchColors())
            }
            if (checkIns) {
                CheckInSlot.entries.forEach { slot ->
                    var slotOn by remember(slot) { mutableStateOf(CompanionCheckIn.enabled(slot)) }
                    var mins by remember(slot) { mutableStateOf(CompanionCheckIn.minutesOf(slot)) }
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = slotOn,
                            onCheckedChange = { slotOn = it; CompanionCheckIn.setEnabled(context, slot, it) },
                            colors = CheckboxDefaults.colors(checkedColor = NeonCyan, uncheckedColor = TextSecondary, checkmarkColor = Color.Black)
                        )
                        Text(slot.label, color = TextPrimary, modifier = Modifier.weight(1f))
                        Text(
                            CompanionCheckIn.format(mins),
                            color = if (slotOn) NeonCyan else TextSecondary,
                            modifier = Modifier
                                .clickable {
                                    TimePickerDialog(context, { _, h, m ->
                                        mins = h * 60 + m
                                        CompanionCheckIn.setMinutes(context, slot, mins)
                                    }, mins / 60, mins % 60, false).show()
                                }
                                .padding(horizontal = 8.dp, vertical = 10.dp)
                        )
                    }
                }
            }
            if (checkIns) {
                var wk by remember { mutableStateOf(CompanionCheckIn.weekendOn()) }
                var wkMins by remember { mutableStateOf(CompanionCheckIn.weekendMinutes()) }
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = wk,
                        onCheckedChange = { wk = it; CompanionCheckIn.setWeekendOn(context, it) },
                        colors = CheckboxDefaults.colors(checkedColor = NeonCyan, uncheckedColor = TextSecondary, checkmarkColor = Color.Black)
                    )
                    Text("Wake-up on Saturday & Sunday", color = TextPrimary, modifier = Modifier.weight(1f))
                    Text(
                        CompanionCheckIn.format(wkMins),
                        color = if (wk) NeonCyan else TextSecondary,
                        modifier = Modifier
                            .clickable {
                                TimePickerDialog(context, { _, h, m ->
                                    wkMins = h * 60 + m
                                    CompanionCheckIn.setWeekendMinutes(context, wkMins)
                                }, wkMins / 60, wkMins % 60, false).show()
                            }
                            .padding(horizontal = 8.dp, vertical = 10.dp)
                    )
                }
            }
            Button(onClick = onCall, enabled = on, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Text("Call ${p.characterName}")
            }
            Row {
                TextButton(onClick = { showRegister = true }) { Text("Edit") }
                TextButton(onClick = { CompanionStore.clearHistory() }) { Text("Forget our chats") }
                TextButton(onClick = { showDelete = true }) { Text("Delete my data") }
            }
        }
    }

    if (showRegister) {
        CompanionRegisterDialog(
            initial = profile,
            defaultLanguageTag = defaultLanguageTag,
            onSave = { name, character, characterName, profession, language, adult, age ->
                val ok = CompanionStore.register(name, character, characterName, profession, language, adult, age)
                if (ok) { profile = CompanionStore.profile(); on = true; showRegister = false; onChanged() }
                ok
            },
            onDismiss = { showRegister = false }
        )
    }

    if (showDelete) {
        AlertDialog(
            containerColor = DialogBg,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
            onDismissRequest = { showDelete = false },
            title = { Text("Delete companion data?") },
            text = { Text("This permanently removes your name, the character you chose and everything you talked about. It cannot be undone.") },
            confirmButton = {
                Button(onClick = {
                    CompanionStore.deleteAll(); profile = null; on = false; showDelete = false; onChanged()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { showDelete = false }) { Text("Cancel") } }
        )
    }
}

/** The registration popup: your name, who you want to talk to, their name and their profession. */
@Composable
fun CompanionRegisterDialog(
    initial: CompanionProfile?,
    defaultLanguageTag: String = "en-IN",
    onSave: (userName: String, character: CompanionCharacter, characterName: String, profession: String, language: CompanionLanguage, adultRomance: Boolean, age: Int) -> Boolean,
    onDismiss: () -> Unit
) {
    var userName by remember { mutableStateOf(initial?.userName ?: "") }
    var character by remember { mutableStateOf(initial?.character ?: CompanionCharacter.AMMA) }
    var ageText by remember { mutableStateOf(initial?.currentAge()?.toString() ?: "") }
    var characterName by remember { mutableStateOf(initial?.characterName ?: "") }
    var profession by remember { mutableStateOf(initial?.profession ?: "") }
    var language by remember {
        mutableStateOf(initial?.language ?: CompanionLanguage.fromTag(defaultLanguageTag) ?: CompanionLanguage.ENGLISH)
    }
    // Opt-in, default NOT ticked. Only offered for Girlfriend / Boyfriend.
    var adultRomance by remember { mutableStateOf(initial?.adultRomance ?: false) }
    var error by remember { mutableStateOf<String?>(null) }

    val age = ageText.toIntOrNull()
    val ageOk = age != null && age >= CompanionStore.MIN_AGE && age <= 99
    val isAdult = ageOk && age!! >= CompanionStore.ADULT_AGE
    val romanticPicked = character == CompanionCharacter.GIRLFRIEND || character == CompanionCharacter.BOYFRIEND
    val canSave = ageOk && (!romanticPicked || isAdult) &&
        CompanionStore.clean(userName, 30).isNotBlank() &&
        CompanionStore.clean(characterName, 30).isNotBlank() &&
        CompanionStore.clean(profession, 40).isNotBlank()

    // Under 18 (or no valid age yet): no romantic character and no adult option.
    LaunchedEffect(isAdult, romanticPicked) {
        if (!isAdult) {
            if (romanticPicked) character = CompanionCharacter.AMMA
            adultRomance = false
        }
    }

    AlertDialog(
        containerColor = DialogBg,
        titleContentColor = TextPrimary,
        textContentColor = TextSecondary,
        onDismissRequest = onDismiss,
        title = { Text("Set up your companion") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = userName,
                    onValueChange = { userName = it.take(30) },
                    label = { Text("Your name") },
                    colors = nexaGlassTextFieldColors(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = ageText,
                    onValueChange = { ageText = it.filter { ch -> ch.isDigit() }.take(2) },
                    label = { Text("Your age") },
                    colors = nexaGlassTextFieldColors(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                if (ageText.isNotEmpty() && !ageOk) {
                    Text("You must be 13 or older to use the companion.", style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFFF7A7A), modifier = Modifier.padding(top = 4.dp))
                }
                Spacer(Modifier.height(12.dp))
                Text("Who do you want to talk to?", color = TextPrimary, style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(6.dp))
                CompanionCharacter.entries.chunked(3).forEach { rowItems ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        rowItems.forEach { c ->
                            val selected = c == character
                            val isRomanticChip = c == CompanionCharacter.GIRLFRIEND || c == CompanionCharacter.BOYFRIEND
                            val locked = isRomanticChip && !isAdult   // 18+ only
                            Text(
                                text = c.label,
                                color = if (selected) Color.Black else if (locked) TextSecondary.copy(alpha = 0.45f) else TextPrimary,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = 3.dp)
                                    .background(if (selected) NeonCyan else Color.Transparent, RoundedCornerShape(50))
                                    .border(BorderStroke(1.dp, if (selected) NeonCyan else TextSecondary.copy(alpha = if (locked) 0.3f else 1f)), RoundedCornerShape(50))
                                    .clickable(enabled = !locked) {
                                    character = c
                                    if (!isRomanticChip) adultRomance = false
                                }
                                    .padding(horizontal = 6.dp, vertical = 8.dp),
                                maxLines = 1
                            )
                        }
                    }
                }
                Text(character.blurb, style = MaterialTheme.typography.labelSmall, color = TextSecondary, modifier = Modifier.padding(top = 4.dp))
                if (!isAdult) {
                    Text("Girlfriend and Boyfriend are only for people aged 18 and over.", style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary, modifier = Modifier.padding(top = 2.dp))
                }
                if (romanticPicked && isAdult) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).clickable { adultRomance = !adultRomance },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = adultRomance,
                            onCheckedChange = { adultRomance = it },
                            colors = CheckboxDefaults.colors(checkedColor = NeonCyan, uncheckedColor = TextSecondary, checkmarkColor = Color.Black)
                        )
                        Text(
                            "I am 18 or older and I want adult romantic and flirty talk (optional)",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = characterName,
                    onValueChange = { characterName = it.take(30) },
                    label = { Text("${character.label}'s name (what you will call them)") },
                    colors = nexaGlassTextFieldColors(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = profession,
                    onValueChange = { profession = it.take(40) },
                    label = { Text("Their profession (for example teacher, doctor)") },
                    colors = nexaGlassTextFieldColors(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                Text("Which language do you want to talk in?", color = TextPrimary, style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(6.dp))
                CompanionLanguage.entries.chunked(3).forEach { rowItems ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        rowItems.forEach { l ->
                            val selected = l == language
                            Text(
                                text = l.label,
                                color = if (selected) Color.Black else TextPrimary,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = 3.dp)
                                    .background(if (selected) NeonCyan else Color.Transparent, RoundedCornerShape(50))
                                    .border(BorderStroke(1.dp, if (selected) NeonCyan else TextSecondary), RoundedCornerShape(50))
                                    .clickable { language = l }
                                    .padding(horizontal = 6.dp, vertical = 8.dp),
                                maxLines = 1
                            )
                        }
                        // keeps the last row's chips the same width
                        repeat(3 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                Text(
                    "Everything will be spoken and answered in ${language.nativeName}.",
                    style = MaterialTheme.typography.labelSmall, color = TextSecondary, modifier = Modifier.padding(top = 4.dp)
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "Your details and chats are saved only on this phone, encrypted, and are never shared with anyone or another person's phone. " +
                        "This is an AI companion, not a real person. You can delete everything any time in Settings.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
                error?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = Color(0xFFFF7A7A), modifier = Modifier.padding(top = 6.dp))
                }
            }
        },
        confirmButton = {
            Button(
                enabled = canSave,
                onClick = {
                    if (!onSave(userName, character, characterName, profession, language, adultRomance && isAdult, age ?: 0)) {
                        error = "Could not save securely on this phone. Please try again."
                    }
                }
            ) { Text("Start") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
