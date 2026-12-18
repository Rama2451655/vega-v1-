package com.vega.assistant.core.storage

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vega.assistant.core.model.AiEngineMode
import com.vega.assistant.core.model.VegaSettings
import com.vega.assistant.core.security.KeystoreCryptoManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import com.vega.assistant.core.AppName
import com.vega.assistant.ui.components.ParrotPrefs

private val Context.dataStore by preferencesDataStore(name = "nexa_settings")

class SettingsDataStore(
    private val context: Context,
    private val crypto: KeystoreCryptoManager
) {
    private object Keys {
        val ASSISTANT_NAME = stringPreferencesKey("assistant_name")
        val NAME_MIGRATED = booleanPreferencesKey("assistant_name_migrated")
        val VOICE_PRESET = stringPreferencesKey("voice_preset")
        val DEVICE_VOICE_NAME = stringPreferencesKey("device_voice_name")
        val ONLY_OWNER_VOICE = booleanPreferencesKey("only_owner_voice")
        val OWNER_VOICE_ENERGY = floatPreferencesKey("owner_voice_energy")
        val OWNER_VOICEPRINT_CSV = stringPreferencesKey("owner_voiceprint_v2")
        val OWNER_NAME = stringPreferencesKey("owner_name")
        val WAKE_ENABLED = booleanPreferencesKey("wake_enabled")
        val WAKE_PHRASE = stringPreferencesKey("wake_phrase")
        val SILENT_AUTO_LISTEN = booleanPreferencesKey("silent_auto_listen")
        val MUTE_CUE_STREAMS = booleanPreferencesKey("mute_cue_streams")
        val ENGINE_MODE = stringPreferencesKey("engine_mode")
        val GEMINI_MODEL = stringPreferencesKey("gemini_model")
        val GEMINI_API_KEY_ENC = stringPreferencesKey("gemini_api_key_enc")
        val OPENAI_API_KEY_ENC = stringPreferencesKey("openai_api_key_enc")
        val VAULT_PASS_ENC = stringPreferencesKey("vault_pass_enc")
        val DEVICE_PIN_ENC = stringPreferencesKey("device_pin_enc")
        val LANG_TAG = stringPreferencesKey("lang_tag")
        val SPEECH_RATE = floatPreferencesKey("speech_rate")
        val SPEECH_PITCH = floatPreferencesKey("speech_pitch")
        val DEFAULT_CITY = stringPreferencesKey("default_city")
        val MUSIC_APP = stringPreferencesKey("music_app")
        val UPI_APP = stringPreferencesKey("upi_app")
        val REDUCED_MOTION = booleanPreferencesKey("reduced_motion")
        val LOW_PERF = booleanPreferencesKey("low_perf")
        val ANNOUNCE_CALLS = booleanPreferencesKey("announce_calls")
        val PARROT_COUNT = intPreferencesKey("parrot_count")
        val PARROT_SPEED = floatPreferencesKey("parrot_speed")
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
    }

    val settingsFlow: Flow<VegaSettings> = context.dataStore.data.map { p: Preferences ->
        VegaSettings(
            assistantName = (p[Keys.ASSISTANT_NAME] ?: "Vega").let { raw ->
                // Old default names (Rakshika / Meghana / Riya / Nexa ...) become the new default "Vega".
                // Any other name the user typed in Settings is kept exactly as typed.
                if (raw.isBlank() || raw.equals("Rakshi", true) || raw.equals("Rakshika", true) || raw.equals("Meghana", true) ||
                    raw.equals("Meghna", true) || raw.equals("Rasi", true) || raw.equals("Nexa", true) || raw.equals("Riya", true)) "Vega"
                else raw
            },
            selectedVoicePreset = p[Keys.VOICE_PRESET] ?: "Google Studio Voice",
            selectedDeviceVoiceName = p[Keys.DEVICE_VOICE_NAME] ?: "",
            onlyOwnerVoice = p[Keys.ONLY_OWNER_VOICE] ?: true,
            ownerVoiceEnergyBaseline = p[Keys.OWNER_VOICE_ENERGY] ?: 0f,
            ownerVoiceprintCsv = p[Keys.OWNER_VOICEPRINT_CSV] ?: "",
            ownerName = p[Keys.OWNER_NAME] ?: "RK",
            wakeWordEnabled = p[Keys.WAKE_ENABLED] ?: true,
            wakePhrase = (p[Keys.WAKE_PHRASE] ?: "Hey Vega").let { if (listOf("Nexa", "Riya", "Meghna", "Meghana", "Rasi", "Rakshika").any { n -> it.contains(n, ignoreCase = true) }) "Hey Vega" else it },
            silentAutoListen = p[Keys.SILENT_AUTO_LISTEN] ?: true,
            muteSpeechCueStreams = p[Keys.MUTE_CUE_STREAMS] ?: true,
            engineMode = runCatching {
                AiEngineMode.valueOf(p[Keys.ENGINE_MODE] ?: AiEngineMode.AUTO_HYBRID.name)
            }.getOrDefault(AiEngineMode.AUTO_HYBRID),
            geminiModel = p[Keys.GEMINI_MODEL] ?: "gemini-2.5-flash",
            languageTag = p[Keys.LANG_TAG] ?: "te-IN",
            speechRate = p[Keys.SPEECH_RATE] ?: 1.02f,
            speechPitch = p[Keys.SPEECH_PITCH] ?: 1.0f,
            defaultCity = p[Keys.DEFAULT_CITY] ?: "Hanamkonda",
            preferredMusicApp = p[Keys.MUSIC_APP] ?: "Spotify",
            preferredUpiApp = p[Keys.UPI_APP] ?: "Google Pay",
            reducedMotion = p[Keys.REDUCED_MOTION] ?: false,
            lowPerformanceMode = p[Keys.LOW_PERF] ?: false,
            announceIncomingCalls = p[Keys.ANNOUNCE_CALLS] ?: true,
            parrotCount = (p[Keys.PARROT_COUNT] ?: 2).coerceIn(ParrotPrefs.MIN_COUNT, ParrotPrefs.MAX_COUNT),
            parrotSpeed = (p[Keys.PARROT_SPEED] ?: 1.0f).coerceIn(ParrotPrefs.MIN_SPEED, ParrotPrefs.MAX_SPEED),
            onboardingCompleted = p[Keys.ONBOARDING_DONE] ?: false
        )
    }.onEach {
        AppName.set(it.assistantName)
        ParrotPrefs.set(it.parrotCount, it.parrotSpeed)
    }

    suspend fun getDecryptedApiKey(): String =
        crypto.decrypt(context.dataStore.data.first()[Keys.GEMINI_API_KEY_ENC] ?: "")

    suspend fun getOpenAiKey(): String =
        crypto.decrypt(context.dataStore.data.first()[Keys.OPENAI_API_KEY_ENC] ?: "")

    suspend fun saveOpenAiKey(plainKey: String) {
        context.dataStore.edit { p ->
            if (plainKey.isBlank()) p.remove(Keys.OPENAI_API_KEY_ENC)
            else p[Keys.OPENAI_API_KEY_ENC] = crypto.encrypt(plainKey.trim())
        }
    }

    suspend fun saveApiKey(plainKey: String) {
        context.dataStore.edit { p ->
            if (plainKey.isBlank()) p.remove(Keys.GEMINI_API_KEY_ENC)
            else p[Keys.GEMINI_API_KEY_ENC] = crypto.encrypt(plainKey.trim())
        }
    }

    suspend fun saveVaultPassphrase(plainPassphrase: String) {
        context.dataStore.edit { p ->
            if (plainPassphrase.isBlank()) p.remove(Keys.VAULT_PASS_ENC)
            else p[Keys.VAULT_PASS_ENC] = crypto.encrypt(plainPassphrase.trim())
        }
    }

    suspend fun saveDevicePin(plainPin: String) {
        context.dataStore.edit { p ->
            if (plainPin.isBlank()) p.remove(Keys.DEVICE_PIN_ENC)
            else p[Keys.DEVICE_PIN_ENC] = crypto.encrypt(plainPin.trim())
        }
    }

    suspend fun getDevicePin(): String =
        crypto.decrypt(context.dataStore.data.first()[Keys.DEVICE_PIN_ENC] ?: "")

    suspend fun hasVaultPassphrase(): Boolean =
        crypto.decrypt(context.dataStore.data.first()[Keys.VAULT_PASS_ENC] ?: "").isNotEmpty()

    suspend fun verifyVaultPassphrase(candidate: String): Boolean {
        val saved = crypto.decrypt(context.dataStore.data.first()[Keys.VAULT_PASS_ENC] ?: "")
        if (saved.isEmpty()) return true
        return saved.equals(candidate.trim(), ignoreCase = true)
    }

    suspend fun updateSettings(transform: (VegaSettings) -> VegaSettings) {
        val current = settingsFlow.first()
        val next = transform(current)
        context.dataStore.edit { p ->
            p[Keys.ASSISTANT_NAME] = next.assistantName
            p[Keys.NAME_MIGRATED] = true
            p[Keys.VOICE_PRESET] = next.selectedVoicePreset
            p[Keys.DEVICE_VOICE_NAME] = next.selectedDeviceVoiceName
            p[Keys.ONLY_OWNER_VOICE] = next.onlyOwnerVoice
            p[Keys.OWNER_VOICE_ENERGY] = next.ownerVoiceEnergyBaseline
            p[Keys.OWNER_VOICEPRINT_CSV] = next.ownerVoiceprintCsv
            p[Keys.OWNER_NAME] = next.ownerName
            p[Keys.WAKE_ENABLED] = next.wakeWordEnabled
            p[Keys.WAKE_PHRASE] = next.wakePhrase
            p[Keys.SILENT_AUTO_LISTEN] = next.silentAutoListen
            p[Keys.MUTE_CUE_STREAMS] = next.muteSpeechCueStreams
            p[Keys.ENGINE_MODE] = next.engineMode.name
            p[Keys.GEMINI_MODEL] = next.geminiModel
            p[Keys.LANG_TAG] = next.languageTag
            p[Keys.SPEECH_RATE] = next.speechRate
            p[Keys.SPEECH_PITCH] = next.speechPitch
            p[Keys.DEFAULT_CITY] = next.defaultCity
            p[Keys.MUSIC_APP] = next.preferredMusicApp
            p[Keys.UPI_APP] = next.preferredUpiApp
            p[Keys.REDUCED_MOTION] = next.reducedMotion
            p[Keys.LOW_PERF] = next.lowPerformanceMode
            p[Keys.ANNOUNCE_CALLS] = next.announceIncomingCalls
            p[Keys.PARROT_COUNT] = next.parrotCount.coerceIn(ParrotPrefs.MIN_COUNT, ParrotPrefs.MAX_COUNT)
            p[Keys.PARROT_SPEED] = next.parrotSpeed.coerceIn(ParrotPrefs.MIN_SPEED, ParrotPrefs.MAX_SPEED)
            p[Keys.ONBOARDING_DONE] = next.onboardingCompleted
        }
    }

    suspend fun clearAllData() {
        context.dataStore.edit { it.clear() }
    }
}
