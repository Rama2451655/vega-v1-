package com.vega.assistant.core.model

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class AssistantState {
    IDLE, LISTENING, THINKING, SPEAKING
}

enum class AiEngineMode(val label: String) {
    GEMINI_CLOUD("Gemini Cloud"),
    GEMINI_LIVE("Gemini Live"),
    QWEN_OFFLINE("Qwen Offline"),
    AUTO_HYBRID("Auto (Online + Offline Fallback)")
}

enum class FeatureStatus(val label: String) {
    READY("Ready"),
    NEEDS_SETUP("Needs Setup"),
    PERMISSION_REQUIRED("Permission Required"),
    UNAVAILABLE("Unavailable")
}

enum class FeatureCategory(val label: String) {
    AI_VOICE("AI & Voice"),
    DEVICE_CONTROL("Device Control"),
    PHONE_CALLS("Phone & Calls"),
    MESSAGING_PAY("WhatsApp & Payments"),
    MEDIA_PRODUCTIVITY("Media, Reels & Notes"),
    SYSTEM_PRIVACY("Settings & Security")
}

data class VegaSettings(
    val assistantName: String = "Vega",
    val ownerName: String = "RK",
    val wakeWordEnabled: Boolean = true,
    val wakePhrase: String = "Hey Vega",
    val silentAutoListen: Boolean = true,
    val muteSpeechCueStreams: Boolean = true,
    val engineMode: AiEngineMode = AiEngineMode.AUTO_HYBRID,
    val geminiModel: String = "gemini-2.5-flash",
    val languageTag: String = "te-IN",
    val speechRate: Float = 1.04f,
    val speechPitch: Float = 1.02f,
    val selectedVoicePreset: String = "Google Studio",
    val selectedDeviceVoiceName: String = "",
    val onlyOwnerVoice: Boolean = true,
    val ownerVoiceEnergyBaseline: Float = 0f,
    val ownerVoiceprintCsv: String = "",
    val defaultCity: String = "Hanamkonda",
    val preferredMusicApp: String = "Spotify",
    val preferredUpiApp: String = "Google Pay",
    val reducedMotion: Boolean = false,
    val lowPerformanceMode: Boolean = false,
    val announceIncomingCalls: Boolean = true,
    val parrotCount: Int = 2,
    val parrotSpeed: Float = 1.0f,
    val onboardingCompleted: Boolean = false
)

data class FeatureItem(
    val id: String,
    val title: String,
    val category: FeatureCategory,
    val description: String,
    val voiceExamples: List<String>,
    val permissions: List<String>,
    val status: FeatureStatus,
    val statusReason: String
)

data class PendingActionProposal(
    val id: String,
    val kind: ActionKind,
    val title: String,
    val detail: String,
    val targetPackageOrUri: String? = null,
    val recipient: String? = null,
    val amount: String? = null,
    val messageBody: String? = null
)

enum class ActionKind {
    UPI_PAYMENT,
    WHATSAPP_MESSAGE,
    WHATSAPP_CALL,
    PHONE_CALL
}

@Entity(tableName = "chat_messages")
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sender: String,
    val text: String,
    val engineUsed: String = "Rakshika Core",
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "notes_reminders")
data class NoteReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: String,
    val content: String,
    val triggerAtMillis: Long? = null,
    val isCompleted: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "saved_contacts")
data class SavedContactEntity(
    @PrimaryKey val normalizedName: String,
    val displayName: String,
    val phoneNumber: String
)


data class MeghanaVoicePreset(
    val id: String,
    val title: String,
    val category: String,
    val rate: Float,
    val pitch: Float,
    val preferredLang: String? = null
)

val RAKSHI_VOICE_PRESETS: List<MeghanaVoicePreset> = listOf(
    MeghanaVoicePreset("google_studio", "Google Studio Voice", "Google Voice", 1.02f, 1.02f),
    MeghanaVoicePreset("google_neural", "Google Neural2 Clear", "Google Voice", 1.05f, 1.05f),
    MeghanaVoicePreset("google_wavenet", "Google WaveNet Warm", "Google Voice", 0.98f, 0.96f),
    MeghanaVoicePreset("google_chirp", "Google Chirp Conversational", "Google Voice", 1.06f, 1.04f),
    MeghanaVoicePreset("google_telugu", "Google Telugu Natural", "Google Voice", 0.96f, 1.04f, "te-IN"),
    MeghanaVoicePreset("google_hindi", "Google Hindi Expressive", "Google Voice", 1.00f, 1.02f, "hi-IN"),
    MeghanaVoicePreset("alexa_style", "Alexa Crisp Assistant", "Assistant Style", 1.06f, 1.08f, "en-IN"),
    MeghanaVoicePreset("siri_style", "Siri Smooth Assistant", "Assistant Style", 1.01f, 1.03f, "en-IN"),
    MeghanaVoicePreset("chatgpt_style", "ChatGPT Calm Conversational", "Assistant Style", 1.00f, 0.98f, "en-IN"),
    MeghanaVoicePreset("rakshi_deep", "Rakshika Deep Resonant", "Assistant Style", 0.95f, 0.88f)
)
