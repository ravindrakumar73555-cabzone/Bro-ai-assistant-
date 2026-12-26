package com.example.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Silent local Voice Activity Detector (VAD) backed by [AudioRecord].
 *
 * Unlike restarting [android.speech.SpeechRecognizer] in a loop, this keeps the
 * microphone smoothly open with zero chimes, zero indicator blinking, and zero
 * server-disconnect spam. Once sustained human speech is detected above the
 * adaptive ambient noise floor, it stops and releases [AudioRecord] cleanly
 * before invoking [onSpeechDetected] so SpeechRecognizer can capture the command.
 */
class BroWakeVadListener(
    private val onAudioLevel: (Float) -> Unit,
    private val onSpeechDetected: () -> Unit,
    private val onFatalError: (String) -> Unit
) {
    companion object {
        private const val TAG = "BroWakeVadListener"
        private const val SAMPLE_RATE = 16_000
        private const val FRAME_SAMPLES = 320 // 20 ms @ 16kHz
        private const val CONSECUTIVE_SPEECH_FRAMES_TO_TRIGGER = 5 // ~100 ms fast trigger
        private const val WARMUP_FRAMES = 10 // ~200 ms quick calibration
        private const val MIN_SPEECH_RMS = 0.016f
        private const val NOISE_MULTIPLIER = 2.2f
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    @Volatile
    private var workerThread: Thread? = null
    @Volatile
    private var audioRecord: AudioRecord? = null

    val isRunning: Boolean
        get() = running.get()

    @SuppressLint("MissingPermission")
    fun start() {
        if (!running.compareAndSet(false, true)) return

        val thread = Thread({
            var record: AudioRecord? = null
            try {
                val minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                if (minBuf <= 0) {
                    throw IllegalStateException("AudioRecord buffer unavailable ($minBuf)")
                }
                val bufferBytes = max(minBuf * 2, FRAME_SAMPLES * 4)

                record = createAudioRecord(bufferBytes)
                    ?: throw IllegalStateException("Unable to initialize AudioRecord")

                if (record.state != AudioRecord.STATE_INITIALIZED) {
                    throw IllegalStateException("AudioRecord not initialized")
                }

                audioRecord = record
                record.startRecording()

                val pcm = ShortArray(FRAME_SAMPLES)
                var noiseFloor = 0.008f
                var speechFrames = 0
                var framesRead = 0
                var lastUiUpdateMs = 0L

                while (running.get()) {
                    val read = record.read(pcm, 0, pcm.size)
                    if (read <= 0) {
                        if (read == AudioRecord.ERROR_INVALID_OPERATION ||
                            read == AudioRecord.ERROR_BAD_VALUE
                        ) {
                            break
                        }
                        continue
                    }

                    val rms = computeRms(pcm, read)
                    framesRead++

                    // Live visual pulse so user sees mic actually hearing their voice
                    val now = System.currentTimeMillis()
                    if (now - lastUiUpdateMs >= 70L) {
                        lastUiUpdateMs = now
                        val visual = (rms * 14.0f).coerceIn(0f, 0.85f)
                        mainHandler.post {
                            if (running.get()) onAudioLevel(visual)
                        }
                    }

                    if (framesRead <= WARMUP_FRAMES) {
                        noiseFloor = if (framesRead == 1) rms else (noiseFloor * 0.7f + rms * 0.3f)
                        continue
                    }

                    val threshold = max(noiseFloor * NOISE_MULTIPLIER, MIN_SPEECH_RMS)
                    if (rms > threshold) {
                        speechFrames++
                        if (speechFrames >= CONSECUTIVE_SPEECH_FRAMES_TO_TRIGGER) {
                            Log.d(TAG, "Speech detected (rms=$rms, floor=$noiseFloor, threshold=$threshold)")
                            running.set(false)
                            safeRelease(record)
                            audioRecord = null
                            mainHandler.post {
                                onAudioLevel(0f)
                                onSpeechDetected()
                            }
                            return@Thread
                        }
                    } else {
                        if (speechFrames > 0) speechFrames = max(0, speechFrames - 1)
                        val alpha = if (rms < noiseFloor) 0.15f else 0.015f
                        noiseFloor = (noiseFloor * (1f - alpha) + rms * alpha).coerceIn(0.003f, 0.05f)
                    }
                }
            } catch (e: SecurityException) {
                Log.e(TAG, "Microphone permission denied for VAD", e)
                if (running.getAndSet(false)) {
                    mainHandler.post {
                        onAudioLevel(0f)
                        onFatalError("भाई, माइक की Permission नहीं मिली है। Setup में जाकर चालू करो।")
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "VAD listener failed", e)
                if (running.getAndSet(false)) {
                    mainHandler.post {
                        onAudioLevel(0f)
                        onFatalError("ऑटो-लिसनिंग इस फ़ोन पर उपलब्ध नहीं है। Mic बटन टैप करके बोलो।")
                    }
                }
            } finally {
                safeRelease(record)
                if (audioRecord === record) audioRecord = null
                running.set(false)
                mainHandler.post { onAudioLevel(0f) }
            }
        }, "BroWakeVadThread")

        workerThread = thread
        thread.isDaemon = true
        thread.start()
    }

    fun stop() {
        running.set(false)
        val record = audioRecord
        if (record != null) {
            try {
                record.stop()
            } catch (_: Exception) {
            }
        }
        val thread = workerThread
        workerThread = null
        if (thread != null && thread !== Thread.currentThread()) {
            try {
                thread.join(250L)
            } catch (_: InterruptedException) {
            }
        }
        safeRelease(record)
        if (audioRecord === record) audioRecord = null
        mainHandler.post { onAudioLevel(0f) }
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(bufferBytes: Int): AudioRecord? {
        // MIC gives fuller conversational gain on Xiaomi/HyperOS than VOICE_RECOGNITION
        val sources = listOf(
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_RECOGNITION
        )
        for (source in sources) {
            try {
                val rec = AudioRecord(
                    source,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferBytes
                )
                if (rec.state == AudioRecord.STATE_INITIALIZED) {
                    return rec
                }
                rec.release()
            } catch (e: Exception) {
                Log.w(TAG, "AudioRecord source $source failed", e)
            }
        }
        return null
    }

    private fun safeRelease(record: AudioRecord?) {
        record ?: return
        try {
            if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                record.stop()
            }
        } catch (_: Exception) {
        }
        try {
            record.release()
        } catch (_: Exception) {
        }
    }

    private fun computeRms(buffer: ShortArray, count: Int): Float {
        var sumSq = 0.0
        var peak = 0
        for (i in 0 until count) {
            val s = buffer[i].toInt()
            val norm = s / 32768.0
            sumSq += norm * norm
            val a = abs(s)
            if (a > peak) peak = a
        }
        if (peak < 100) return 0f
        return sqrt(sumSq / count).toFloat()
    }
}
