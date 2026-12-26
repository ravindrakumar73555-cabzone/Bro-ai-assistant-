package com.example.state

import android.content.Intent
import com.example.data.ActionBadge
import com.example.data.BroMode
import com.example.data.BroRuntimeState
import com.example.data.CapturedNotification
import com.example.data.ChatMessage
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

/**
 * Process-wide reactive hub connecting the foreground service, notification listener,
 * and Compose ViewModel cleanly without holding Context or Activity references.
 */
object BroStateHub {
    private const val MAX_MESSAGES = 80
    private const val MAX_NOTIFICATIONS = 25

    private val _runtimeState = MutableStateFlow(BroRuntimeState())
    val runtimeState: StateFlow<BroRuntimeState> = _runtimeState.asStateFlow()

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _notifications = MutableStateFlow<List<CapturedNotification>>(emptyList())
    val notifications: StateFlow<List<CapturedNotification>> = _notifications.asStateFlow()

    private val _simulatedLockEnabled = MutableStateFlow(false)
    val simulatedLockEnabled: StateFlow<Boolean> = _simulatedLockEnabled.asStateFlow()

    private val _launchEvents = MutableSharedFlow<Intent>(extraBufferCapacity = 4)
    val launchEvents: SharedFlow<Intent> = _launchEvents.asSharedFlow()

    @Volatile
    var isAppForeground: Boolean = false

    fun emitLaunchIfForeground(intent: Intent): Boolean {
        if (!isAppForeground) return false
        return _launchEvents.tryEmit(intent)
    }

    fun setSimulatedLockEnabled(enabled: Boolean) {
        _simulatedLockEnabled.value = enabled
    }

    fun isEffectivelyLocked(actualLocked: Boolean): Boolean =
        actualLocked || _simulatedLockEnabled.value

    fun updateRuntime(transform: (BroRuntimeState) -> BroRuntimeState) {
        _runtimeState.update(transform)
    }

    fun setMode(mode: BroMode, statusNote: String = "") {
        _runtimeState.update { state ->
            state.copy(
                mode = mode,
                statusNote = statusNote,
                errorMessage = if (mode == BroMode.ERROR) state.errorMessage else null
            )
        }
    }

    fun addMessage(
        isUser: Boolean,
        text: String,
        languageTag: String? = null,
        actionBadge: ActionBadge? = null,
        isError: Boolean = false
    ) {
        if (text.isBlank()) return
        val entry = ChatMessage(
            id = UUID.randomUUID().toString(),
            isUser = isUser,
            text = text.trim(),
            languageTag = languageTag,
            actionBadge = actionBadge,
            isError = isError
        )
        _messages.update { current -> (current + entry).takeLast(MAX_MESSAGES) }
        if (!isUser && !isError) {
            _runtimeState.update { it.copy(lastBroReply = entry.text, streamingReply = "") }
        }
        if (actionBadge != null) {
            _runtimeState.update { it.copy(lastAction = actionBadge) }
        }
    }

    fun clearMessages() {
        _messages.value = emptyList()
        _runtimeState.update {
            it.copy(
                lastBroReply = "",
                streamingReply = "",
                heardTranscript = "",
                lastAction = null,
                errorMessage = null
            )
        }
    }

    fun upsertNotification(notification: CapturedNotification) {
        _notifications.update { current ->
            val filtered = current.filterNot {
                it.key == notification.key ||
                    (it.packageName == notification.packageName &&
                        it.sender == notification.sender &&
                        it.message == notification.message)
            }
            (listOf(notification) + filtered).take(MAX_NOTIFICATIONS)
        }
        syncNotificationCount()
    }

    fun removeNotificationByKey(key: String) {
        _notifications.update { current -> current.filterNot { it.key == key } }
        syncNotificationCount()
    }

    fun clearNotifications() {
        _notifications.value = emptyList()
        syncNotificationCount()
    }

    private fun syncNotificationCount() {
        val count = _notifications.value.size
        _runtimeState.update { it.copy(activeNotificationsCount = count) }
    }
}
