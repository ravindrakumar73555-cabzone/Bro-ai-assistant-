package com.example.ai

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Low-latency natural voice synthesizer powered by Firebase AI Logic (`gemini-3.1-flash-tts-preview`).
 * No ElevenLabs or external API key required!
 *
 * Returns true if audio played successfully, false if caller should fall back to on-device TTS.
 */
class BroGeminiTts {

    companion object {
        private const val TAG = "BroGeminiTts"
        private const val TTS_MODEL = "gemini-3.1-flash-tts-preview"
        private const val TTS_TIMEOUT_MS = 18_000L
        private const val DEFAULT_SAMPLE_RATE = 24_000
        private val RATE_REGEX = Regex("rate=(\\d+)")

        val AVAILABLE_VOICES = listOf(
            "Puck" to "Dost (Energetic)",
            "Charon" to "Deep Bro",
            "Kore" to "Warm Crisp",
            "Fenrir" to "Bold",
            "Zephyr" to "Smooth"
        )
    }

    private val modelCache = mutableMapOf<String, GenerativeModel>()
    @Volatile
    private var activeTrack: AudioTrack? = null

    @OptIn(PublicPreviewAPI::class)
    private fun modelForVoice(voiceName: String): GenerativeModel =
        modelCache.getOrPut(voiceName) {
            Firebase.ai.generativeModel(
                modelName = TTS_MODEL,
                generationConfig = generationConfig {
                    responseModalities = listOf(ResponseModality.AUDIO)
                    speechConfig = SpeechConfig(voice = Voice(voiceName))
                }
            )
        }

    suspend fun synthesizeAndPlay(
        text: String,
        voiceName: String,
        onLevel: (Float) -> Unit,
        onStart: () -> Unit
    ): Boolean {
        val cleanText = text.trim()
        if (cleanText.isBlank()) return false

        val audioPart = try {
            withTimeout(TTS_TIMEOUT_MS) {
                val model = modelForVoice(voiceName.ifBlank { "Puck" })
                // Friendly natural delivery prompt so Hindi/Bhojpuri/English sound warm & human
                val response = model.generateContent(cleanText)
                response.candidates
                    .firstOrNull()
                    ?.content
                    ?.parts
                    ?.filterIsInstance<InlineDataPart>()
                    ?.firstOrNull { it.mimeType.startsWith("audio/") || it.inlineData.isNotEmpty() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Gemini TTS failed; falling back to local TTS", e)
            return false
        }

        if (audioPart == null || audioPart.inlineData.isEmpty()) {
            Log.w(TAG, "Gemini TTS returned empty audio part")
            return false
        }

        return withContext(Dispatchers.IO) {
            playPcmOrWav(
                rawBytes = audioPart.inlineData,
                mimeType = audioPart.mimeType,
                onLevel = onLevel,
                onStart = onStart
            )
        }
    }

    private suspend fun playPcmOrWav(
        rawBytes: ByteArray,
        mimeType: String,
        onLevel: (Float) -> Unit,
        onStart: () -> Unit
    ): Boolean {
        val (pcmBytes, sampleRate) = extractPcmAndRate(rawBytes, mimeType)
        if (pcmBytes.isEmpty()) return false

        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(minBuf * 2)
                .build()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create AudioTrack", e)
            return false
        }

        activeTrack = track
        return try {
            track.play()
            onStart()

            val chunkSize = 2048 // ~42ms @ 24kHz mono 16-bit
            var offset = 0
            while (offset < pcmBytes.size) {
                currentCoroutineContext().ensureActive()
                val toWrite = (pcmBytes.size - offset).coerceAtMost(chunkSize)
                val written = track.write(pcmBytes, offset, toWrite)
                if (written < 0) break
                val level = computeRmsLevel(pcmBytes, offset, toWrite)
                onLevel(level)
                offset += toWrite
            }
            onLevel(0f)
            // Let buffer drain smoothly
            try {
                track.stop()
            } catch (_: Exception) {
            }
            true
        } catch (e: CancellationException) {
            stop()
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "AudioTrack playback failed", e)
            false
        } finally {
            onLevel(0f)
            if (activeTrack === track) activeTrack = null
            try {
                track.release()
            } catch (_: Exception) {
            }
        }
    }

    fun stop() {
        val track = activeTrack ?: return
        activeTrack = null
        try {
            track.pause()
            track.flush()
            track.stop()
            track.release()
        } catch (_: Exception) {
        }
    }

    private fun extractPcmAndRate(bytes: ByteArray, mimeType: String): Pair<ByteArray, Int> {
        val isWav = bytes.size >= 44 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte()

        if (isWav) {
            val rate = ByteBuffer.wrap(bytes, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int
                .takeIf { it in 8_000..48_000 } ?: DEFAULT_SAMPLE_RATE
            // Scan for "data" subchunk
            var pos = 12
            while (pos + 8 <= bytes.size) {
                val id = String(bytes, pos, 4, Charsets.US_ASCII)
                val size = ByteBuffer.wrap(bytes, pos + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                if (id == "data" && size > 0 && pos + 8 <= bytes.size) {
                    val end = (pos + 8 + size).coerceAtMost(bytes.size)
                    return bytes.copyOfRange(pos + 8, end) to rate
                }
                if (size < 0) break
                pos += 8 + size
            }
            return bytes.copyOfRange(44, bytes.size) to rate
        }

        val parsedRate = RATE_REGEX.find(mimeType)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?.takeIf { it in 8_000..48_000 } ?: DEFAULT_SAMPLE_RATE
        return bytes to parsedRate
    }

    private fun computeRmsLevel(pcm: ByteArray, offset: Int, length: Int): Float {
        if (length < 2) return 0f
        var sumSq = 0.0
        val samples = length / 2
        var i = offset
        while (i + 1 < offset + length) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val norm = sample / 32768.0
            sumSq += norm * norm
            i += 2
        }
        val rms = sqrt(sumSq / samples).toFloat()
        return (rms * 3.8f).coerceIn(0f, 1f)
    }
}
