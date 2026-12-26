package com.example.data

import android.app.PendingIntent
import android.app.RemoteInput
import androidx.compose.runtime.Immutable

enum class BroMode {
    OFF,
    WAKE_LISTENING,
    COMMAND_LISTENING,
    THINKING,
    SPEAKING,
    ERROR
}

enum class BroLanguage(val code: String, val label: String, val sttLocale: String) {
    AUTO("auto", "Auto", "hi-IN"),
    HINDI("hi", "हिन्दी", "hi-IN"),
    BHOJPURI("bho", "भोजपुरी", "hi-IN"),
    ENGLISH("en", "English", "en-IN")
}

@Immutable
data class ActionBadge(
    val toolName: String,
    val label: String,
    val blockedByLock: Boolean = false,
    val succeeded: Boolean = true
)

@Immutable
data class ChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val languageTag: String? = null,
    val actionBadge: ActionBadge? = null,
    val isError: Boolean = false
)

data class CapturedNotification(
    val key: String,
    val packageName: String,
    val appName: String,
    val sender: String,
    val message: String,
    val timestampMs: Long,
    val replyActionIntent: PendingIntent? = null,
    val remoteInput: RemoteInput? = null
)

@Immutable
data class PermissionSnapshot(
    val hasRecordAudio: Boolean = false,
    val hasPostNotifications: Boolean = true,
    val hasCallPhone: Boolean = false,
    val hasReadContacts: Boolean = false,
    val hasNotificationListener: Boolean = false,
    val isOnline: Boolean = true
) {
    val coreVoiceReady: Boolean
        get() = hasRecordAudio
}

@Immutable
data class BroPreferencesState(
    val ttsEnabled: Boolean = true,
    val naturalVoiceEnabled: Boolean = true,
    val geminiVoiceName: String = "Puck",
    val speechRate: Float = 1.05f,
    val languageMode: BroLanguage = BroLanguage.AUTO,
    val simulateLockGuard: Boolean = false,
    val handsFreeWakeEnabled: Boolean = true
)

@Immutable
data class BroRuntimeState(
    val isServiceEnabled: Boolean = false,
    val mode: BroMode = BroMode.OFF,
    val isDeviceActuallyLocked: Boolean = false,
    val isOnline: Boolean = true,
    val audioLevel: Float = 0f,
    val heardTranscript: String = "",
    val lastBroReply: String = "",
    val streamingReply: String = "",
    val statusNote: String = "",
    val lastAction: ActionBadge? = null,
    val errorMessage: String? = null,
    val activeNotificationsCount: Int = 0
)

val WAKE_PHRASES = listOf(
    "hey bro",
    "he bro",
    "hi bro",
    "a bro",
    "oh bro",
    "oye bro",
    "are bro",
    "hey brother",
    "हे ब्रो",
    "हाय ब्रो",
    "हई ब्रो",
    "ए ब्रो",
    "ओ ब्रो",
    "ओए ब्रो",
    "अरे ब्रो",
    "ब्रो सुनो",
    "सुनो ब्रो"
)
