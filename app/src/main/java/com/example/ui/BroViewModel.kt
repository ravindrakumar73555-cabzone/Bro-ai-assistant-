package com.example.ui

import android.app.Application
import android.content.Intent
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.BroLanguage
import com.example.data.BroPreferences
import com.example.data.BroPreferencesState
import com.example.data.BroRuntimeState
import com.example.data.ChatMessage
import com.example.data.PermissionSnapshot
import com.example.service.BroVoiceService
import com.example.state.BroStateHub
import com.example.system.BroActionExecutor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class BroTab {
    HOME,
    LOG,
    SETUP
}

class BroViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val preferences = BroPreferences(appContext)
    private val actionExecutor = BroActionExecutor(appContext)

    val runtimeState: StateFlow<BroRuntimeState> = BroStateHub.runtimeState
    val messages: StateFlow<List<ChatMessage>> = BroStateHub.messages
    val simulatedLockEnabled: StateFlow<Boolean> = BroStateHub.simulatedLockEnabled

    val preferencesState: StateFlow<BroPreferencesState> = preferences.preferencesFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = BroPreferencesState()
    )

    private val _permissions = MutableStateFlow(actionExecutor.checkPermissions())
    val permissions: StateFlow<PermissionSnapshot> = _permissions.asStateFlow()

    private val _selectedTab = MutableStateFlow(BroTab.HOME)
    val selectedTab: StateFlow<BroTab> = _selectedTab.asStateFlow()

    init {
        refreshEnvironment()
    }

    fun selectTab(tab: BroTab) {
        _selectedTab.value = tab
    }

    fun refreshEnvironment() {
        val snapshot = actionExecutor.checkPermissions()
        _permissions.value = snapshot
        BroStateHub.updateRuntime {
            it.copy(
                isDeviceActuallyLocked = actionExecutor.isDeviceActuallyLocked(),
                isOnline = snapshot.isOnline
            )
        }
    }

    fun setServiceEnabled(enabled: Boolean) {
        refreshEnvironment()
        if (enabled) {
            BroVoiceService.start(appContext)
        } else {
            BroVoiceService.stop(appContext)
        }
    }

    fun triggerVoiceCommand() {
        refreshEnvironment()
        BroVoiceService.triggerTalk(appContext)
    }

    fun sendTextCommand(text: String) {
        val cleaned = text.trim()
        if (cleaned.isBlank()) return
        refreshEnvironment()
        BroVoiceService.sendText(appContext, cleaned)
    }

    fun stopSpeaking() {
        appContext.startService(
            Intent(appContext, BroVoiceService::class.java)
                .setAction(BroVoiceService.ACTION_STOP_SPEAKING)
        )
    }

    fun clearHistory() {
        BroStateHub.clearMessages()
    }

    fun setTtsEnabled(enabled: Boolean) {
        viewModelScope.launch { preferences.setTtsEnabled(enabled) }
    }

    fun setNaturalVoiceEnabled(enabled: Boolean) {
        viewModelScope.launch { preferences.setNaturalVoiceEnabled(enabled) }
    }

    fun setGeminiVoiceName(voiceName: String) {
        viewModelScope.launch { preferences.setGeminiVoiceName(voiceName) }
    }

    fun setSpeechRate(rate: Float) {
        viewModelScope.launch { preferences.setSpeechRate(rate) }
    }

    fun setLanguageMode(language: BroLanguage) {
        viewModelScope.launch { preferences.setLanguageMode(language) }
    }

    fun setSimulateLockGuard(enabled: Boolean) {
        BroStateHub.setSimulatedLockEnabled(enabled)
        viewModelScope.launch { preferences.setSimulateLockGuard(enabled) }
    }

    fun setHandsFreeWakeEnabled(enabled: Boolean) {
        viewModelScope.launch { preferences.setHandsFreeWakeEnabled(enabled) }
    }

    fun openAppInfoSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            android.net.Uri.fromParts("package", appContext.packageName, null)
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            appContext.startActivity(intent)
        } catch (_: Exception) {
            appContext.startActivity(
                Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    fun openBackgroundPermissionSettings() {
        // Try Xiaomi/MIUI/HyperOS permission editor first (Background pop-up / Autostart), else App Info
        val miuiIntent = Intent("miui.intent.action.APP_PERM_EDITOR").apply {
            setClassName(
                "com.miui.securitycenter",
                "com.miui.permcenter.permissions.PermissionsEditorActivity"
            )
            putExtra("extra_pkgname", appContext.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            appContext.startActivity(miuiIntent)
        } catch (_: Exception) {
            openAppInfoSettings()
        }
    }

    fun openNotificationListenerSettings() {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            appContext.startActivity(intent)
        } catch (_: Exception) {
            appContext.startActivity(
                Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    fun openNetworkSettings() {
        val intent = Intent(Settings.ACTION_WIRELESS_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            appContext.startActivity(intent)
        } catch (_: Exception) {
            appContext.startActivity(
                Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
