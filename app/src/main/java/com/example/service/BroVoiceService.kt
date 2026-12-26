package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.ai.BroGeminiEngine
import com.example.ai.BroGeminiTts
import com.example.data.BroLanguage
import com.example.data.BroMode
import com.example.data.BroPreferences
import com.example.data.BroPreferencesState
import com.example.state.BroStateHub
import com.example.system.BroActionExecutor
import com.example.voice.BroSpeechManager
import com.example.voice.BroWakeVadListener
import com.example.voice.ListenMode
import com.example.appcheck.configureAppCheck
import com.example.data.WAKE_PHRASES
import com.google.firebase.FirebaseApp
import android.media.AudioManager
import android.media.ToneGenerator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Foreground service keeping "Hey Bro" wake word detection alive in the background
 * and on the lock screen (Android 14+ foregroundServiceType="microphone").
 */
class BroVoiceService : Service() {

    companion object {
        private const val TAG = "BroVoiceService"
        private const val CHANNEL_ID = "bro_voice_channel"
        private const val NOTIF_ID = 7001

        const val ACTION_START = "com.example.bro.START"
        const val ACTION_STOP = "com.example.bro.STOP"
        const val ACTION_TRIGGER_COMMAND = "com.example.bro.TRIGGER_COMMAND"
        const val ACTION_SEND_TEXT = "com.example.bro.SEND_TEXT"
        const val ACTION_STOP_SPEAKING = "com.example.bro.STOP_SPEAKING"
        const val EXTRA_TEXT = "extra_text"

        fun start(context: Context) {
            val intent = Intent(context, BroVoiceService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, BroVoiceService::class.java).setAction(ACTION_STOP)
            )
        }

        fun triggerTalk(context: Context) {
            val intent = Intent(context, BroVoiceService::class.java).setAction(ACTION_TRIGGER_COMMAND)
            context.startService(intent)
        }

        fun sendText(context: Context, text: String) {
            val intent = Intent(context, BroVoiceService::class.java)
                .setAction(ACTION_SEND_TEXT)
                .putExtra(EXTRA_TEXT, text)
            context.startService(intent)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var actionExecutor: BroActionExecutor
    private lateinit var geminiEngine: BroGeminiEngine
    private lateinit var geminiTts: BroGeminiTts
    private lateinit var speechManager: BroSpeechManager
    private lateinit var wakeVadListener: BroWakeVadListener
    private lateinit var preferences: BroPreferences

    private var currentPrefs = BroPreferencesState()
    private var isForegroundActive = false
    private var wakeRestartPending = false
    private var isCapturingFromTap = false
    private var isCommandCaptureActive = false
    private var consecutiveServerErrors = 0
    private var pauseAutoWakeAfterError = false
    private var lastSpokenErrorCode: Int? = null
    private var activeTtsJob: Job? = null
    private var activeCommandJob: Job? = null
    private var wakeRestartJob: Job? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            syncDeviceStatus()
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = syncDeviceStatus()
        override fun onLost(network: Network) = syncDeviceStatus()
    }

    override fun onCreate() {
        super.onCreate()
        if (FirebaseApp.getApps(this).isEmpty()) {
            configureAppCheck(this, null)
        }
        actionExecutor = BroActionExecutor(this)
        geminiEngine = BroGeminiEngine(actionExecutor)
        geminiTts = BroGeminiTts()
        preferences = BroPreferences(this)

        speechManager = BroSpeechManager(
            context = this,
            onRmsLevel = { level ->
                BroStateHub.updateRuntime { it.copy(audioLevel = level) }
            },
            onPartialText = { partial ->
                consecutiveServerErrors = 0
                BroStateHub.updateRuntime { it.copy(heardTranscript = partial) }
            },
            onWakeWordDetected = { trailing ->
                consecutiveServerErrors = 0
                lastSpokenErrorCode = null
                handleWakeWord(trailing)
            },
            onCommandResult = { spoken ->
                consecutiveServerErrors = 0
                lastSpokenErrorCode = null
                isCommandCaptureActive = false
                handleRecognizedSpeech(spoken)
            },
            onSpeechError = { code, recoverable, msg ->
                isCommandCaptureActive = false
                handleSpeechError(code, recoverable, msg)
            },
            onTtsStart = {
                BroStateHub.setMode(BroMode.SPEAKING, getString(R.string.state_speaking))
            },
            onTtsDone = {
                if (pauseAutoWakeAfterError) {
                    pauseAutoWakeAfterError = false
                    BroStateHub.updateRuntime { it.copy(mode = BroMode.ERROR) }
                } else if (isForegroundActive) {
                    scheduleWakeListening(750L)
                } else {
                    BroStateHub.setMode(BroMode.OFF)
                }
            },
            onReadyForSpeech = {
                if (!isCapturingFromTap) {
                    playSoftWakeBeep()
                }
            }
        )

        wakeVadListener = BroWakeVadListener(
            onAudioLevel = { level ->
                if (!isCommandCaptureActive) {
                    BroStateHub.updateRuntime { it.copy(audioLevel = level) }
                }
            },
            onSpeechDetected = {
                if (!isForegroundActive || !currentPrefs.handsFreeWakeEnabled) return@BroWakeVadListener
                if (isCommandCaptureActive || activeCommandJob?.isActive == true || activeTtsJob?.isActive == true) {
                    return@BroWakeVadListener
                }
                startCommandCapture(fromTap = false)
            },
            onFatalError = { message ->
                Log.w(TAG, "Silent VAD stopped: $message")
                BroStateHub.updateRuntime {
                    it.copy(
                        mode = BroMode.OFF,
                        statusNote = message
                    )
                }
            }
        )

        createNotificationChannel()
        registerSystemMonitors()
        observePreferences()
        syncDeviceStatus()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                shutdownService()
                return START_NOT_STICKY
            }
            ACTION_TRIGGER_COMMAND -> {
                consecutiveServerErrors = 0
                pauseAutoWakeAfterError = false
                lastSpokenErrorCode = null
                ensureForeground()
                startCommandCapture(fromTap = true)
            }
            ACTION_SEND_TEXT -> {
                val text = intent.getStringExtra(EXTRA_TEXT).orEmpty().trim()
                if (text.isNotBlank()) handleUserCommand(text)
            }
            ACTION_STOP_SPEAKING -> {
                stopAllSpeaking()
                if (isForegroundActive && !pauseAutoWakeAfterError) scheduleWakeListening(400L)
            }
            else -> {
                consecutiveServerErrors = 0
                pauseAutoWakeAfterError = false
                lastSpokenErrorCode = null
                speechManager.resetLocaleFallback()
                ensureForeground()
                scheduleWakeListening(300L)
            }
        }
        return START_STICKY
    }

    private fun ensureForeground() {
        if (isForegroundActive) return
        val notif = buildNotification(getString(R.string.service_notif_listening))
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIF_ID,
                    notif,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIF_ID, notif)
            }
            isForegroundActive = true
            BroStateHub.updateRuntime { it.copy(isServiceEnabled = true) }
        } catch (e: Exception) {
            Log.e(TAG, "Unable to enter microphone foreground service", e)
            BroStateHub.updateRuntime {
                it.copy(
                    isServiceEnabled = false,
                    mode = BroMode.ERROR,
                    errorMessage = "माइक permission चालू करें ताकि Bro बैकग्राउंड में सुन सके।"
                )
            }
            stopSelf()
        }
    }

    private fun shutdownService() {
        isForegroundActive = false
        pauseAutoWakeAfterError = false
        isCommandCaptureActive = false
        isCapturingFromTap = false
        consecutiveServerErrors = 0
        lastSpokenErrorCode = null
        wakeRestartJob?.cancel()
        wakeRestartPending = false
        activeCommandJob?.cancel()
        stopAllSpeaking()
        wakeVadListener.stop()
        speechManager.stopListening()
        BroStateHub.updateRuntime {
            it.copy(
                isServiceEnabled = false,
                mode = BroMode.OFF,
                audioLevel = 0f,
                statusNote = ""
            )
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun handleRecognizedSpeech(spoken: String) {
        val cleaned = spoken.trim()
        if (cleaned.isBlank()) {
            scheduleWakeListening(1_200L)
            return
        }
        val lower = cleaned.lowercase(java.util.Locale.ROOT).trim('.', '!', '?', ',')
        if (lower == "bro" || lower == "ब्रो" || lower == "हे ब्रो" || lower == "हाय ब्रो") {
            handleWakeWord("")
            return
        }
        for (phrase in WAKE_PHRASES) {
            val idx = lower.indexOf(phrase)
            if (idx >= 0) {
                val trailing = cleaned.substring((idx + phrase.length).coerceAtMost(cleaned.length)).trim()
                handleWakeWord(trailing)
                return
            }
        }
        // Directly execute spoken command (whether from Tap or Hands-Free VAD!)
        handleUserCommand(cleaned)
    }

    private fun playSoftWakeBeep() {
        try {
            val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 40)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, 70)
            serviceScope.launch {
                delay(150L)
                try {
                    tone.release()
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun handleWakeWord(trailingCommand: String) {
        syncDeviceStatus()
        if (trailingCommand.length >= 2) {
            handleUserCommand(trailingCommand)
        } else {
            val greet = when (currentPrefs.languageMode) {
                BroLanguage.BHOJPURI -> "बोलऽ भाई!"
                BroLanguage.ENGLISH -> "Yeah bro, listening!"
                else -> "हाँ भाई, बोलो!"
            }
            BroStateHub.updateRuntime { it.copy(heardTranscript = "Hey Bro") }
            BroStateHub.setMode(BroMode.COMMAND_LISTENING, greet)
            startCommandCapture(fromTap = true)
        }
    }

    private fun startCommandCapture(fromTap: Boolean) {
        if (!actionExecutor.checkPermissions().hasRecordAudio) {
            val msg = "भाई, माइक की Permission नहीं है। Setup में जाकर Allow करो।"
            BroStateHub.updateRuntime { it.copy(mode = BroMode.ERROR, errorMessage = msg) }
            return
        }
        wakeRestartJob?.cancel()
        wakeRestartPending = false
        wakeVadListener.stop()
        activeCommandJob?.cancel()
        stopAllSpeaking()
        pauseAutoWakeAfterError = false
        isCapturingFromTap = fromTap
        isCommandCaptureActive = true
        BroStateHub.updateRuntime { it.copy(heardTranscript = "", errorMessage = null) }
        BroStateHub.setMode(BroMode.COMMAND_LISTENING, getString(R.string.state_command_listening))
        speechManager.startListening(ListenMode.COMMAND, currentPrefs.languageMode)
    }

    private fun handleUserCommand(userText: String) {
        wakeRestartJob?.cancel()
        wakeRestartPending = false
        wakeVadListener.stop()
        speechManager.stopListening()
        isCommandCaptureActive = false
        stopAllSpeaking()
        activeCommandJob?.cancel()
        syncDeviceStatus()
        pauseAutoWakeAfterError = false
        BroStateHub.updateRuntime {
            it.copy(
                heardTranscript = userText,
                streamingReply = "",
                errorMessage = null
            )
        }
        BroStateHub.addMessage(isUser = true, text = userText)
        BroStateHub.setMode(BroMode.THINKING, getString(R.string.state_thinking))

        activeCommandJob = serviceScope.launch {
            val result = geminiEngine.processCommand(
                userText = userText,
                languageMode = currentPrefs.languageMode,
                onPartialText = { partial ->
                    BroStateHub.updateRuntime { it.copy(streamingReply = partial) }
                },
                onActionExecuted = { badge ->
                    BroStateHub.updateRuntime { it.copy(lastAction = badge) }
                }
            )
            BroStateHub.addMessage(
                isUser = false,
                text = result.replyText,
                languageTag = result.detectedLanguage,
                actionBadge = result.actionBadge,
                isError = result.isError
            )
            if (result.isError) {
                BroStateHub.updateRuntime {
                    it.copy(mode = BroMode.ERROR, errorMessage = result.replyText)
                }
            }
            if (currentPrefs.ttsEnabled) {
                speakReply(result.replyText, result.detectedLanguage)
            } else if (isForegroundActive && !pauseAutoWakeAfterError) {
                scheduleWakeListening(550L)
            } else {
                BroStateHub.setMode(BroMode.OFF)
            }
        }
    }

    private fun speakReply(text: String, languageTag: String) {
        stopAllSpeaking()
        if (!currentPrefs.naturalVoiceEnabled || !actionExecutor.isNetworkAvailable()) {
            BroStateHub.setMode(BroMode.SPEAKING, getString(R.string.state_speaking))
            speechManager.speak(text, languageTag)
            return
        }

        BroStateHub.setMode(BroMode.SPEAKING, getString(R.string.state_speaking))
        activeTtsJob = serviceScope.launch {
            val played = geminiTts.synthesizeAndPlay(
                text = text,
                voiceName = currentPrefs.geminiVoiceName,
                onLevel = { lvl ->
                    BroStateHub.updateRuntime { it.copy(audioLevel = lvl) }
                },
                onStart = {
                    BroStateHub.setMode(BroMode.SPEAKING, getString(R.string.state_speaking))
                }
            )
            if (played) {
                if (pauseAutoWakeAfterError) {
                    pauseAutoWakeAfterError = false
                    BroStateHub.updateRuntime { it.copy(mode = BroMode.ERROR, audioLevel = 0f) }
                } else if (isForegroundActive) {
                    BroStateHub.updateRuntime { it.copy(audioLevel = 0f) }
                    scheduleWakeListening(400L)
                } else {
                    BroStateHub.setMode(BroMode.OFF)
                }
            } else {
                // Seamless fallback to local TTS if Gemini TTS isn't reachable
                speechManager.speak(text, languageTag)
            }
        }
    }

    private fun stopAllSpeaking() {
        activeTtsJob?.cancel()
        activeTtsJob = null
        geminiTts.stop()
        speechManager.stopSpeaking()
        BroStateHub.updateRuntime { it.copy(audioLevel = 0f) }
    }

    private fun handleSpeechError(errorCode: Int, recoverable: Boolean, message: String) {
        if (!isForegroundActive) return
        val wasTap = isCapturingFromTap
        isCapturingFromTap = false

        // Quietly return to silent AudioRecord VAD on normal silence / no-match
        if (errorCode == android.speech.SpeechRecognizer.ERROR_NO_MATCH ||
            errorCode == android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT
        ) {
            if (wasTap) {
                BroStateHub.updateRuntime {
                    it.copy(
                        mode = if (currentPrefs.handsFreeWakeEnabled) BroMode.WAKE_LISTENING else BroMode.OFF,
                        statusNote = "कुछ सुनाई नहीं दिया — Mic दबाकर दोबारा बोलो।"
                    )
                }
            }
            scheduleWakeListening(1_200L)
            return
        }

        // Handle server disconnects (11), rate limits (10), busy (8), and locale fallbacks (12/13) quietly
        if (errorCode == 11 || errorCode == 10 || errorCode == 12 || errorCode == 13 ||
            errorCode == android.speech.SpeechRecognizer.ERROR_RECOGNIZER_BUSY
        ) {
            consecutiveServerErrors++
            Log.w(TAG, "SpeechRecognizer error=$errorCode (count=$consecutiveServerErrors): $message")
            if (consecutiveServerErrors >= 3) {
                val pauseMsg = if (errorCode == 11) {
                    "इस फ़ोन की वॉइस सर्विस अभी डिस्कनेक्ट है। Mic बटन टैप करके फिर आज़माओ या नीचे टाइप करो।"
                } else message
                pauseAutoWakeAfterError = true
                BroStateHub.updateRuntime {
                    it.copy(
                        mode = BroMode.ERROR,
                        errorMessage = pauseMsg,
                        statusNote = pauseMsg
                    )
                }
                if (currentPrefs.ttsEnabled && lastSpokenErrorCode != errorCode) {
                    lastSpokenErrorCode = errorCode
                    speechManager.speak(pauseMsg, "हिन्दी")
                }
                return
            }
            BroStateHub.updateRuntime { it.copy(statusNote = message) }
            scheduleWakeListening(2_200L)
            return
        }

        if (recoverable) {
            scheduleWakeListening(1_500L)
        } else {
            pauseAutoWakeAfterError = true
            BroStateHub.updateRuntime {
                it.copy(
                    mode = BroMode.ERROR,
                    errorMessage = message,
                    statusNote = message
                )
            }
            if (currentPrefs.ttsEnabled && message.isNotBlank() && lastSpokenErrorCode != errorCode) {
                lastSpokenErrorCode = errorCode
                speechManager.speak(message, "हिन्दी")
            }
        }
    }

    private fun scheduleWakeListening(delayMs: Long) {
        if (!isForegroundActive) return
        wakeRestartJob?.cancel()

        // Tap-to-Talk mode: keep mic completely idle until user taps the orb
        if (!currentPrefs.handsFreeWakeEnabled) {
            wakeRestartPending = false
            wakeVadListener.stop()
            BroStateHub.setMode(BroMode.OFF, getString(R.string.state_idle))
            return
        }

        if (!actionExecutor.checkPermissions().hasRecordAudio) {
            BroStateHub.updateRuntime {
                it.copy(
                    mode = BroMode.ERROR,
                    errorMessage = "भाई, माइक की Permission नहीं मिली है। Setup में जाकर चालू करो।"
                )
            }
            return
        }

        wakeRestartPending = true
        wakeRestartJob = serviceScope.launch {
            delay(delayMs)
            wakeRestartPending = false
            if (isForegroundActive && currentPrefs.handsFreeWakeEnabled &&
                !isCommandCaptureActive && activeCommandJob?.isActive != true &&
                activeTtsJob?.isActive != true
            ) {
                BroStateHub.setMode(BroMode.WAKE_LISTENING, getString(R.string.state_wake_listening))
                wakeVadListener.start()
            }
        }
    }

    private fun observePreferences() {
        serviceScope.launch {
            preferences.preferencesFlow.collectLatest { prefs ->
                val prevHandsFree = currentPrefs.handsFreeWakeEnabled
                currentPrefs = prefs
                speechManager.setSpeechRate(prefs.speechRate)
                BroStateHub.setSimulatedLockEnabled(prefs.simulateLockGuard)
                if (isForegroundActive && prevHandsFree != prefs.handsFreeWakeEnabled) {
                    if (prefs.handsFreeWakeEnabled && !isCommandCaptureActive && activeTtsJob?.isActive != true) {
                        scheduleWakeListening(350L)
                    } else if (!prefs.handsFreeWakeEnabled) {
                        wakeRestartJob?.cancel()
                        wakeRestartPending = false
                        wakeVadListener.stop()
                        if (!isCommandCaptureActive && activeCommandJob?.isActive != true && activeTtsJob?.isActive != true) {
                            BroStateHub.setMode(BroMode.OFF, getString(R.string.state_idle))
                        }
                    }
                }
            }
        }
    }

    private fun registerSystemMonitors() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(screenReceiver, filter)
        }
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.registerDefaultNetworkCallback(networkCallback)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to register network callback", e)
        }
    }

    private fun syncDeviceStatus() {
        BroStateHub.updateRuntime {
            it.copy(
                isDeviceActuallyLocked = actionExecutor.isDeviceActuallyLocked(),
                isOnline = actionExecutor.isNetworkAvailable()
            )
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.service_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.service_channel_desc)
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopPending = PendingIntent.getService(
            this,
            2,
            Intent(this, BroVoiceService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val talkPending = PendingIntent.getService(
            this,
            3,
            Intent(this, BroVoiceService::class.java).setAction(ACTION_TRIGGER_COMMAND),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.service_notif_title))
            .setContentText(text)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openApp)
            .addAction(0, getString(R.string.service_action_talk), talkPending)
            .addAction(0, getString(R.string.service_action_stop), stopPending)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: Exception) {
        }
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.unregisterNetworkCallback(networkCallback)
        } catch (_: Exception) {
        }
        wakeRestartJob?.cancel()
        activeTtsJob?.cancel()
        activeCommandJob?.cancel()
        wakeVadListener.stop()
        geminiTts.stop()
        speechManager.release()
        serviceScope.cancel()
        super.onDestroy()
    }
}
