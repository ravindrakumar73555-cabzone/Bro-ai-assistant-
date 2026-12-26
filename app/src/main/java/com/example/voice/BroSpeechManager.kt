package com.example.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.data.BroLanguage
import com.example.data.WAKE_PHRASES
import java.util.Locale
import java.util.UUID

enum class ListenMode {
    WAKE_WORD,
    COMMAND
}

/**
 * Manages real on-device SpeechRecognizer (wake word + active command capture)
 * and multilingual TextToSpeech (Hindi/Bhojpuri Devanagari via hi-IN, English via en-IN).
 */
class BroSpeechManager(
    context: Context,
    private val onRmsLevel: (Float) -> Unit,
    private val onPartialText: (String) -> Unit,
    private val onWakeWordDetected: (trailingCommand: String) -> Unit,
    private val onCommandResult: (String) -> Unit,
    private val onSpeechError: (code: Int, isRecoverable: Boolean, message: String) -> Unit,
    private val onTtsStart: () -> Unit,
    private val onTtsDone: () -> Unit,
    private val onReadyForSpeech: () -> Unit = {}
) {
    companion object {
        private const val TAG = "BroSpeechManager"
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var currentMode: ListenMode = ListenMode.COMMAND
    private var speechRate: Float = 1.05f
    private var isDestroyed = false
    private var isListeningActive = false
    private var fallbackToDefaultLocale = false

    init {
        initTts()
    }

    private fun initTts() {
        try {
            tts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    tts?.setSpeechRate(speechRate)
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            mainHandler.post { onTtsStart() }
                        }

                        override fun onDone(utteranceId: String?) {
                            mainHandler.post { onTtsDone() }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            mainHandler.post { onTtsDone() }
                        }

                        override fun onError(utteranceId: String?, errorCode: Int) {
                            mainHandler.post { onTtsDone() }
                        }
                    })
                } else {
                    Log.w(TAG, "TextToSpeech init failed with status $status")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize TTS", e)
        }
    }

    fun setSpeechRate(rate: Float) {
        speechRate = rate.coerceIn(0.75f, 1.5f)
        if (ttsReady) tts?.setSpeechRate(speechRate)
    }

    fun speak(text: String, languageTag: String) {
        if (isDestroyed || text.isBlank()) {
            onTtsDone()
            return
        }
        if (!ttsReady) {
            onTtsDone()
            return
        }
        mainHandler.post {
            try {
                stopListening()
                val locale = when {
                    text.any { it in '\u0900'..'\u097F' } ||
                        languageTag == "हिन्दी" || languageTag == "भोजपुरी" -> Locale("hi", "IN")
                    else -> Locale("en", "IN")
                }
                val result = tts?.setLanguage(locale)
                if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.setLanguage(Locale.getDefault())
                }
                tts?.setSpeechRate(speechRate)
                val utteranceId = UUID.randomUUID().toString()
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            } catch (e: Exception) {
                Log.e(TAG, "TTS speak error", e)
                onTtsDone()
            }
        }
    }

    fun stopSpeaking() {
        mainHandler.post {
            try {
                tts?.stop()
            } catch (_: Exception) {
            }
        }
    }

    fun resetLocaleFallback() {
        fallbackToDefaultLocale = false
    }

    fun startListening(mode: ListenMode, language: BroLanguage) {
        if (isDestroyed) return
        mainHandler.post {
            if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
                onSpeechError(
                    SpeechRecognizer.ERROR_CLIENT,
                    false,
                    "इस फ़ोन में Speech Recognition उपलब्ध नहीं है। आप नीचे टाइप करके बात कर सकते हो।"
                )
                return@post
            }
            try {
                currentMode = mode
                destroyRecognizerOnly()
                val recognizer = SpeechRecognizer.createSpeechRecognizer(appContext)
                recognizer.setRecognitionListener(buildListener())
                speechRecognizer = recognizer

                val localeTag = if (fallbackToDefaultLocale) {
                    Locale.getDefault().toLanguageTag()
                } else {
                    language.sttLocale
                }

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    )
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                    if (mode == ListenMode.WAKE_WORD) {
                        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1200L)
                        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 750L)
                    } else {
                        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1300L)
                        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1000L)
                    }
                }
                isListeningActive = true
                recognizer.startListening(intent)
            } catch (e: Exception) {
                isListeningActive = false
                Log.e(TAG, "Failed to start SpeechRecognizer", e)
                onSpeechError(
                    SpeechRecognizer.ERROR_CLIENT,
                    false,
                    e.localizedMessage ?: "माइक शुरू नहीं हो पाया।"
                )
            }
        }
    }

    fun stopListening() {
        mainHandler.post {
            isListeningActive = false
            onRmsLevel(0f)
            destroyRecognizerOnly()
        }
    }

    private fun destroyRecognizerOnly() {
        try {
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }
        speechRecognizer = null
    }

    private fun buildListener() = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            onReadyForSpeech()
        }
        override fun onBeginningOfSpeech() = Unit

        override fun onRmsChanged(rmsdB: Float) {
            val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            onRmsLevel(normalized)
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() {
            onRmsLevel(0f)
        }

        override fun onError(error: Int) {
            isListeningActive = false
            onRmsLevel(0f)
            if (error == 12 || error == 13) { // ERROR_LANGUAGE_NOT_SUPPORTED / UNAVAILABLE
                fallbackToDefaultLocale = true
            }
            val recoverable = error == SpeechRecognizer.ERROR_NO_MATCH ||
                error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                error == 10 || // ERROR_TOO_MANY_REQUESTS
                error == 11 || // ERROR_SERVER_DISCONNECTED
                error == 12 || // ERROR_LANGUAGE_NOT_SUPPORTED
                error == 13    // ERROR_LANGUAGE_UNAVAILABLE
            val message = when (error) {
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                    "भाई, नेटवर्क में दिक्कत आ रही है। इंटरनेट चेक करो।"
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                    "भाई, माइक की Permission नहीं मिली है। Setup में जाकर चालू करो।"
                SpeechRecognizer.ERROR_AUDIO ->
                    "माइक से आवाज़ नहीं आ पा रही है।"
                10 ->
                    "स्पीच सर्विस थोड़ी व्यस्त है, कुछ सेकंड बाद फिर सुनूँगा।"
                11 ->
                    "गूगल वॉइस सर्विस डिस्कनेक्ट हो गई है। दोबारा कनेक्ट कर रहा हूँ, या नीचे टाइप करो।"
                12, 13 ->
                    "इस भाषा का वॉइस पैक उपलब्ध नहीं है, डिफ़ॉल्ट भाषा पर स्विच कर रहा हूँ।"
                SpeechRecognizer.ERROR_NO_MATCH -> "आवाज़ साफ सुनाई नहीं दी।"
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "कुछ सुनाई नहीं दिया।"
                else -> "स्पीच पहचानने में दिक्कत आई ($error)। नीचे टाइप करके भी बोल सकते हो।"
            }
            onSpeechError(error, recoverable, message)
        }

        override fun onResults(results: Bundle?) {
            isListeningActive = false
            onRmsLevel(0f)
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            val best = matches.firstOrNull().orEmpty().trim()
            if (currentMode == ListenMode.WAKE_WORD) {
                val wakeMatch = matchWakePhrase(matches)
                if (wakeMatch != null) {
                    onWakeWordDetected(wakeMatch)
                } else {
                    onSpeechError(SpeechRecognizer.ERROR_NO_MATCH, true, "")
                }
            } else {
                if (best.isNotBlank()) onCommandResult(best)
                else onSpeechError(SpeechRecognizer.ERROR_NO_MATCH, true, "कुछ सुनाई नहीं दिया।")
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            val partial = matches.firstOrNull().orEmpty().trim()
            if (partial.isNotBlank()) {
                if (currentMode == ListenMode.WAKE_WORD) {
                    val wakeMatch = matchWakePhrase(matches)
                    if (wakeMatch != null) {
                        isListeningActive = false
                        destroyRecognizerOnly()
                        onWakeWordDetected(wakeMatch)
                    }
                } else {
                    onPartialText(partial)
                }
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun matchWakePhrase(candidates: List<String>): String? {
        for (raw in candidates) {
            val normalized = raw.lowercase(Locale.ROOT).trim()
            for (phrase in WAKE_PHRASES) {
                val idx = normalized.indexOf(phrase)
                if (idx >= 0) {
                    val after = raw.substring((idx + phrase.length).coerceAtMost(raw.length)).trim()
                    return after
                }
            }
        }
        return null
    }

    fun release() {
        isDestroyed = true
        mainHandler.post {
            destroyRecognizerOnly()
            try {
                tts?.stop()
                tts?.shutdown()
            } catch (_: Exception) {
            }
            tts = null
            ttsReady = false
        }
    }
}
