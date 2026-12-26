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
        private const val CONSECUTIVE_SPEECH_FRAMES_TO_TRIGGER = 10 // ~200 ms sustained speech
        private const val WARMUP_FRAMES = 15 // ~300 ms to calibrate noise floor
        private const val MIN_SPEECH_RMS = 0.042f
        private const val NOISE_MULTIPLIER = 3.2f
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
                var noiseFloor = 0.015f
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

                    // Smoothly normalize level for the orb breathing visual
                    val now = System.currentTimeMillis()
                    if (now - lastUiUpdateMs >= 80L) {
                        lastUiUpdateMs = now
                        val visual = ((rms - noiseFloor) * 5.0f).coerceIn(0f, 0.7f)
                        mainHandler.post {
                            if (running.get()) onAudioLevel(visual)
                        }
                    }

                    if (framesRead <= WARMUP_FRAMES) {
                        // Establish initial room noise floor calmly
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
                        // Adapt noise floor slowly toward quiet ambient levels
                        val alpha = if (rms < noiseFloor) 0.12f else 0.02f
                        noiseFloor = (noiseFloor * (1f - alpha) + rms * alpha).coerceIn(0.005f, 0.08f)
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
        val sources = listOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC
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
