package com.example.ai

import android.util.Log
import com.example.data.ActionBadge
import com.example.data.BroLanguage
import com.example.system.BroActionExecutor
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionDeclaration
import com.google.firebase.ai.type.FunctionResponsePart
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class BroTurnResult(
    val replyText: String,
    val detectedLanguage: String,
    val actionBadge: ActionBadge? = null,
    val isError: Boolean = false
)

/**
 * Powered by Firebase AI Logic (`Firebase.ai`) with real Gemini Function Calling,
 * split-timeout transient failover (gemini-4-hydrogen LOW -> gemini-3.5-flash-lite MINIMAL),
 * strict Hindi / Bhojpuri / English language mirroring, and lock-screen awareness.
 */
class BroGeminiEngine(private val actionExecutor: BroActionExecutor) {

    companion object {
        private const val TAG = "BroGeminiEngine"
        private const val PRIMARY_TIMEOUT_MS = 25_000L
        private const val FALLBACK_TIMEOUT_MS = 35_000L
        private const val MAX_HISTORY_TURNS = 10

        private val TRANSIENT_HTTP_REGEX = Regex("\\b(?:429|503|504)\\b")
        private val NON_TRANSIENT_HTTP_REGEX = Regex("\\b(?:400|401|403)\\b")
        private val TRANSIENT_PHRASES = listOf(
            "unavailable",
            "overloaded",
            "high demand",
            "resource exhausted",
            "resource_exhausted",
            "quota",
            "rate limit",
            "too many requests",
            "deadline exceeded"
        )

        private val BRO_SYSTEM_INSTRUCTION = """
            You are "Bro", the user's personal, super-fast, loyal best friend AI assistant inside their Android phone.

            LANGUAGE MIRRORING (STRICT):
            - You speak Hindi (हिन्दी), Bhojpuri (भोजपुरी), and English fluently.
            - ALWAYS reply in the EXACT SAME language the user used:
              • Bhojpuri input (e.g., "का हाल बा", "लगा द", "बजा द", "केकर मैसेज आइल बा") -> reply in warm desi Bhojpuri (Devanagari script).
              • Hindi input (or Hinglish Hindi) -> reply in friendly natural Hindi (Devanagari script).
              • English input -> reply in crisp, friendly English.
            - If the user message includes a language preference override like [PREFER_LANG: BHOJPURI], follow that.

            STYLE:
            - Ultra short, fast, human-like spoken replies: strictly 1 to 2 short lines max. No long lectures, no markdown, no bullet lists, no emojis.
            - Talk like a close brother ("भाई" / "Bro").

            PHONE ACTIONS (FUNCTION CALLING):
            - Immediately call the right tool whenever the user asks to perform an action:
              • make_call: call a contact name or phone number
              • read_notifications: check WhatsApp or SMS messages (tell who sent what and ask if they want to reply)
              • reply_notification: reply to a recent message
              • open_youtube: play/search a song or video on YouTube
              • open_app: open any app (WhatsApp, Camera, Maps, Chrome, etc.)
              • set_alarm: set an alarm (24-hour hour & minute)
              • open_settings: open phone settings (wifi, bluetooth, sound, display, notification, general)
              • get_time_and_status: check current time, date, battery, lock state

            LOCK SCREEN SAFETY RULES:
            - Every turn starts with [PHONE_STATUS: LOCKED] or [PHONE_STATUS: UNLOCKED].
            - When LOCKED: you CAN call (`make_call`), read notifications (`read_notifications`), tell time (`get_time_and_status`), and chat normally.
            - When LOCKED and the user asks to open YouTube, private apps, settings, reply, or set alarm: call the tool OR refuse warmly in their language:
              • Hindi: "भाई, पहले फ़ोन का लॉक खोल दो, तभी यह काम कर पाऊँगा।"
              • Bhojpuri: "अरे भाई, पहिले फ़ोन के लॉक खोल दा, तबे ई काम कर पाएब।"
              • English: "Bro, unlock your phone first so I can open that for you."
            - If a tool returns permission_missing or error, explain the exact issue simply in the user's language in 1–2 lines.
        """.trimIndent()
    }

    private val conversationHistory = mutableListOf<Content>()

    private val broTools: List<Tool> by lazy {
        listOf(
            Tool.functionDeclarations(
                listOf(
                    FunctionDeclaration(
                        name = "make_call",
                        description = "Place a phone call to a contact name or phone number. Allowed even when phone is locked. If the user speaks a Hindi/Bhojpuri name (e.g. मम्मी, पापा, राहुल), also fill english_name with its English/Latin spelling (e.g. Mummy, Mom, Papa, Rahul).",
                        parameters = mapOf(
                            "contact_name" to Schema.string("Contact name exactly as spoken"),
                            "english_name" to Schema.string("English/Latin transliteration or common alias (e.g. Mummy, Mom, Papa, Rahul)"),
                            "phone_number" to Schema.string("Direct phone number digits if spoken")
                        ),
                        optionalParameters = listOf("contact_name", "english_name", "phone_number")
                    ),
                    FunctionDeclaration(
                        name = "read_notifications",
                        description = "Read recent WhatsApp, SMS, or messaging notifications. Allowed even when phone is locked.",
                        parameters = mapOf(
                            "app_filter" to Schema.string("Optional app name filter like WhatsApp or Messages")
                        ),
                        optionalParameters = listOf("app_filter")
                    ),
                    FunctionDeclaration(
                        name = "reply_notification",
                        description = "Send a reply to the latest notification from a sender. Blocked when locked.",
                        parameters = mapOf(
                            "sender" to Schema.string("Name of the sender to reply to"),
                            "message" to Schema.string("Reply message text to send")
                        ),
                        optionalParameters = listOf("sender")
                    ),
                    FunctionDeclaration(
                        name = "open_youtube",
                        description = "Open YouTube and search/play a song or video. Blocked when phone is locked.",
                        parameters = mapOf(
                            "query" to Schema.string("Song or video search query")
                        ),
                        optionalParameters = listOf("query")
                    ),
                    FunctionDeclaration(
                        name = "open_app",
                        description = "Launch an installed Android app by name. Blocked when phone is locked. Always fill english_name with the standard English app name (e.g. WhatsApp, Camera, Chrome, Maps, Gallery, Settings, Calculator, Clock, Phone, Play Store).",
                        parameters = mapOf(
                            "app_name" to Schema.string("App name as spoken by the user"),
                            "english_name" to Schema.string("Standard English app name (e.g. WhatsApp, Chrome, Camera, Gallery, Settings)")
                        ),
                        optionalParameters = listOf("english_name")
                    ),
                    FunctionDeclaration(
                        name = "set_alarm",
                        description = "Set an alarm on the device clock.",
                        parameters = mapOf(
                            "hour" to Schema.integer("Hour in 24-hour format (0 to 23)"),
                            "minute" to Schema.integer("Minute (0 to 59)"),
                            "label" to Schema.string("Optional alarm label")
                        ),
                        optionalParameters = listOf("minute", "label")
                    ),
                    FunctionDeclaration(
                        name = "open_settings",
                        description = "Open Android system settings screen. Blocked when phone is locked.",
                        parameters = mapOf(
                            "setting_type" to Schema.string("wifi, bluetooth, sound, display, battery, notification, or general")
                        ),
                        optionalParameters = listOf("setting_type")
                    ),
                    FunctionDeclaration(
                        name = "get_time_and_status",
                        description = "Get current local time, date, battery percentage, and lock status. Allowed when locked.",
                        parameters = emptyMap()
                    )
                )
            )
        )
    }

    private fun createModel(
        modelName: String,
        level: ThinkingLevel,
        tokenLimit: Int
    ): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                temperature = 0.6f
                maxOutputTokens = tokenLimit
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = content { text(BRO_SYSTEM_INSTRUCTION) },
            tools = broTools
        )

    private val primaryModel by lazy {
        // Ultra-fast model with MINIMAL thinking for real-time voice replies and instant actions.
        createModel(
            modelName = "gemini-3.5-flash-lite",
            level = ThinkingLevel.MINIMAL,
            tokenLimit = 1024
        )
    }

    private val fallbackModel by lazy {
        // Hydrogen LOW shares maxOutputTokens with thinking tokens, so give ample headroom.
        createModel(
            modelName = "gemini-4-hydrogen",
            level = ThinkingLevel.LOW,
            tokenLimit = 2048
        )
    }

    fun clearHistory() {
        conversationHistory.clear()
    }

    suspend fun processCommand(
        userText: String,
        languageMode: BroLanguage,
        onPartialText: (String) -> Unit = {},
        onActionExecuted: (ActionBadge) -> Unit = {}
    ): BroTurnResult {
        val detectedLang = detectLanguageTag(userText, languageMode)
        val locked = actionExecutor.isEffectivelyLocked()

        if (!actionExecutor.isNetworkAvailable()) {
            val offlineMsg = when (detectedLang) {
                "भोजपुरी" -> "भाई, नेट ना चल रहल बा। इंटरनेट चालू कर के फिर बोला।"
                "English" -> "Bro, there's no internet connection right now. Turn on Wi-Fi or mobile data."
                else -> "भाई, इंटरनेट कनेक्शन नहीं है। नेटवर्क चालू करके फिर बोलो।"
            }
            return BroTurnResult(replyText = offlineMsg, detectedLanguage = detectedLang, isError = true)
        }

        val timeNow = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date())
        val langHint = if (languageMode != BroLanguage.AUTO) " [PREFER_LANG: ${languageMode.name}]" else ""
        val contextualPrompt = "[PHONE_STATUS: ${if (locked) "LOCKED" else "UNLOCKED"}] [TIME: $timeNow]$langHint\n$userText"

        return try {
            val result = runWithFallback { model ->
                executeAgentTurn(model, contextualPrompt, detectedLang, onPartialText, onActionExecuted)
            }
            val cleanReply = result.first.replace("**", "").replace("*", "").trim()
            val finalLang = detectLanguageTag(cleanReply.ifBlank { userText }, languageMode)
            if (cleanReply.isNotBlank()) {
                conversationHistory.add(content("user") { text(contextualPrompt) })
                conversationHistory.add(content("model") { text(cleanReply) })
                trimHistory()
            }
            BroTurnResult(
                replyText = cleanReply.ifBlank { fallbackAck(finalLang) },
                detectedLanguage = finalLang,
                actionBadge = result.second
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Bro Gemini request timed out after failover", e)
            val msg = when (detectedLang) {
                "भोजपुरी" -> "भाई, जवाब आवे में देर हो गइल। एक बार फिर बोल दा।"
                "English" -> "Bro, that took too long to respond. Try saying it again."
                else -> "भाई, जवाब आने में थोड़ा टाइम लग गया। एक बार फिर बोलो।"
            }
            BroTurnResult(msg, detectedLang, isError = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Bro Gemini call failed", e)
            val detail = e.localizedMessage.orEmpty()
            val userMsg = when {
                detail.contains("FirebaseApp is not initialized", ignoreCase = true) ->
                    "भाई, इस APK में Firebase config (google-services.json) नहीं जुड़ा है। GitHub Secrets में GOOGLE_SERVICES_JSON डालकर नया APK बनाओ।"
                detail.contains("403") || detail.contains("app check", ignoreCase = true) ->
                    "App Check error (403): Firebase ने इस APK की जांच रोकी है। Firebase Console में App Check debug token जोड़ें या enforcement चेक करें।"
                detectedLang == "भोजपुरी" ->
                    "भाई, कुछ दिक्कत आ गइल: ${detail.ifBlank { "फिर से कोशिश करऽ।" }}"
                detectedLang == "English" ->
                    "Bro, something went wrong: ${detail.ifBlank { "please try again." }}"
                else ->
                    "भाई, कुछ दिक्कत आ गई: ${detail.ifBlank { "फिर से कोशिश करो।" }}"
            }
            BroTurnResult(userMsg, detectedLang, isError = true)
        }
    }

    private suspend fun executeAgentTurn(
        model: GenerativeModel,
        prompt: String,
        detectedLang: String,
        onPartialText: (String) -> Unit,
        onActionExecuted: (ActionBadge) -> Unit
    ): Pair<String, ActionBadge?> {
        val chat = model.startChat(history = conversationHistory.toList())
        var response = chat.sendMessage(prompt)
        var lastBadge: ActionBadge? = null
        var lastStatusNote = ""

        // Up to 3 tool-execution rounds using role="user" and matching call.id
        // (verified directly against firebase-ai-18.1.0 Chat.kt bytecode).
        repeat(3) {
            val calls = response.functionCalls
            if (calls.isEmpty()) {
                val replyText = response.text.orEmpty().trim()
                if (replyText.isNotBlank()) {
                    onPartialText(replyText)
                    return replyText to lastBadge
                }
                return lastStatusNote.ifBlank { fallbackAck(detectedLang) } to lastBadge
            }

            val responseParts = mutableListOf<FunctionResponsePart>()
            for (call: FunctionCallPart in calls) {
                val stringArgs = call.args.mapValues { (_, element) ->
                    try {
                        element.jsonPrimitive.contentOrNull ?: element.toString().trim('"')
                    } catch (_: Exception) {
                        element.toString().trim('"')
                    }
                }
                Log.d(TAG, "Executing tool ${call.name} args=$stringArgs")
                onPartialText(toolProgressText(call.name, detectedLang))
                val execResult = actionExecutor.executeTool(call.name, stringArgs)
                lastBadge = execResult.badge
                lastStatusNote = execResult.payload["reason"]
                    ?: execResult.payload["instruction_hi"]
                    ?: execResult.badge.label
                onActionExecuted(execResult.badge)
                val jsonPayload = buildJsonObject {
                    execResult.payload.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
                }
                responseParts.add(FunctionResponsePart(call.name, jsonPayload, call.id))
            }

            val followUpContent = content("user") {
                responseParts.forEach { part(it) }
            }
            response = chat.sendMessage(followUpContent)
        }

        val finalText = response.text.orEmpty().trim()
        if (finalText.isNotBlank()) onPartialText(finalText)
        return finalText.ifBlank { lastStatusNote.ifBlank { fallbackAck(detectedLang) } } to lastBadge
    }

    private fun toolProgressText(toolName: String, lang: String): String = when (toolName) {
        "make_call" -> if (lang == "English") "Placing call…" else "कॉल लगा रहा हूँ…"
        "open_youtube" -> if (lang == "English") "Opening YouTube…" else "YouTube खोल रहा हूँ…"
        "open_app" -> if (lang == "English") "Opening app…" else "ऐप खोल रहा हूँ…"
        "read_notifications" -> if (lang == "English") "Checking messages…" else "मैसेज चेक कर रहा हूँ…"
        "reply_notification" -> if (lang == "English") "Sending reply…" else "रिप्लाई भेज रहा हूँ…"
        "set_alarm" -> if (lang == "English") "Setting alarm…" else "अलार्म लगा रहा हूँ…"
        "open_settings" -> if (lang == "English") "Opening settings…" else "सेटिंग्स खोल रहा हूँ…"
        else -> if (lang == "English") "Checking…" else "कर रहा हूँ…"
    }

    private suspend fun <T> runWithFallback(block: suspend (GenerativeModel) -> T): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out; failing over to gemini-3.5-flash-lite", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary model hit transient failure; failing over", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase(Locale.ROOT)
            if ("app check" in message || NON_TRANSIENT_HTTP_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_REGEX.containsMatchIn(message) ||
                TRANSIENT_PHRASES.any { it in message }
        }
        return false
    }

    private fun trimHistory() {
        val maxEntries = MAX_HISTORY_TURNS * 2
        while (conversationHistory.size > maxEntries) {
            conversationHistory.removeAt(0)
        }
    }

    private fun fallbackAck(lang: String): String = when (lang) {
        "भोजपुरी" -> "ठीक बा भाई, हो गइल!"
        "English" -> "Done, bro!"
        else -> "ठीक है भाई, हो गया!"
    }

    private fun detectLanguageTag(text: String, mode: BroLanguage): String {
        if (mode == BroLanguage.BHOJPURI) return "भोजपुरी"
        if (mode == BroLanguage.HINDI) return "हिन्दी"
        if (mode == BroLanguage.ENGLISH) return "English"

        val lower = text.lowercase(Locale.ROOT)
        val bhojpuriMarkers = listOf(
            "बा ", "बा।", "बा?", "बानी", "रहल", "का हाल", "हमार", "तोहार", "कवन",
            "लगा द", "बजा द", "खोल दा", "तबे", "पहिले", "केकर", "आइल", "चल रहल",
            "रउआ", "का कर", "करऽ", "दऽ", "हो गइल", "पाएब", "kaa haal", "baani", "khol da", "baja da"
        )
        if (bhojpuriMarkers.any { lower.contains(it) }) return "भोजपुरी"

        val hasDevanagari = text.any { it in '\u0900'..'\u097F' }
        if (hasDevanagari) return "हिन्दी"

        val hinglishMarkers = listOf(
            "bhai", "kya", "hai", "karo", "laga", "chalao", "check", "batao",
            "mera", "kaise", "nahi", "haan", "theek", "sunao", "abhi", "karna"
        )
        val words = lower.split(Regex("\\s+"))
        val hindiHits = words.count { it in hinglishMarkers }
        return if (hindiHits >= 2 || (words.size <= 3 && hindiHits >= 1)) "हिन्दी" else "English"
    }
}
