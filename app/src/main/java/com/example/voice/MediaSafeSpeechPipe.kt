package com.example.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Arrays

/**
 * Pure-Kotlin audio coexistence policy keeping Reels/YouTube/short-form videos playing
 * with uninterrupted audio while Nexus listens and verifies the speaker's voice.
 */
object MediaSafeAudioPolicy {

    /**
     * Never steal AudioFocus when invoked from the floating mic overlay or while media/video
     * is actively playing (Instagram Reels, YouTube Shorts, etc. pause on transient focus loss).
     */
    fun shouldRequestAudioFocus(
        fromBackgroundOverlay: Boolean,
        isMediaPlaying: Boolean
    ): Boolean = !fromBackgroundOverlay && !isMediaPlaying

    /**
     * On Android 13+ (API 33+), feed SpeechRecognizer from our own AudioRecord pipe so the
     * system recognizer never opens the mic hardware, never steals AudioFocus, and shares the
     * exact same echo-cancelled PCM stream with VoiceLock.
     */
    fun shouldUseAudioSourcePipe(
        sdkInt: Int,
        pipeSupported: Boolean,
        preserveMediaPlayback: Boolean,
        needsVoiceLockCapture: Boolean
    ): Boolean {
        if (sdkInt < Build.VERSION_CODES.TIRAMISU) return false
        if (!pipeSupported) return false
        return preserveMediaPlayback || needsVoiceLockCapture
    }

    /**
     * If an OEM recognizer rejects EXTRA_AUDIO_SOURCE before producing partial speech,
     * seamlessly fall back to standard SpeechRecognizer without stealing AudioFocus.
     */
    fun shouldFallbackFromPipeOnError(
        errorCode: Int,
        hasPartialText: Boolean,
        elapsedMs: Long
    ): Boolean {
        if (hasPartialText) return false
        if (elapsedMs > 2_500L) return false
        return errorCode == -1 ||
            errorCode == 5 /* ERROR_CLIENT */ ||
            errorCode == 3 /* ERROR_AUDIO */ ||
            errorCode == 11 /* ERROR_SERVER_DISCONNECTED */ ||
            errorCode == 12 /* ERROR_LANGUAGE_NOT_SUPPORTED */ ||
            errorCode == 13 /* ERROR_LANGUAGE_UNAVAILABLE */ ||
            errorCode == 14 /* ERROR_CANNOT_CHECK_SUPPORT */
    }
}

/**
 * Single-owner Android 13+ `AudioRecord` -> `ParcelFileDescriptor` pipe feeding BOTH:
 * 1) `SpeechRecognizer` via `RecognizerIntent.EXTRA_AUDIO_SOURCE` (zero AudioFocus theft), AND
 * 2) `VoicePrintEngine` via a bounded zero-on-wipe in-memory frame ring buffer.
 *
 * Automatically enables hardware `AcousticEchoCanceler` and `NoiseSuppressor` when available
 * so playing reel/video speaker audio is suppressed before ASR and speaker verification.
 */
class MediaSafeSpeechPipe {

    private val lock = Any()
    private val frames = ArrayDeque<ShortArray>(MAX_FRAMES)

    @Volatile
    private var streamJob: Job? = null

    @Volatile
    private var activeRecorder: AudioRecord? = null

    @Volatile
    private var writeEndFd: ParcelFileDescriptor? = null

    @Volatile
    private var readEndFd: ParcelFileDescriptor? = null

    @Volatile
    private var echoCanceler: AcousticEchoCanceler? = null

    @Volatile
    private var noiseSuppressor: NoiseSuppressor? = null

    @Volatile
    private var peakRmsDb: Float = -60f

    @Volatile
    private var isStreaming: Boolean = false

    @Volatile
    private var captureFailed: Boolean = false

    /**
     * Opens the AudioRecord stream and returns the read-end [ParcelFileDescriptor] for
     * `RecognizerIntent.EXTRA_AUDIO_SOURCE`, or `null` if hardware/pipe setup fails.
     */
    @SuppressLint("MissingPermission")
    fun start(
        scope: CoroutineScope,
        retainFramesForVoiceLock: Boolean,
        onRmsLevel: (Float) -> Unit = {}
    ): ParcelFileDescriptor? {
        stopAndWipeRaw()

        val minBuf = AudioRecord.getMinBufferSize(
            VoicePrintEngine.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(VoicePrintEngine.FRAME_SIZE * 4)

        val recorder = createBestRecorder(minBuf) ?: return null
        val pipe = runCatching { ParcelFileDescriptor.createPipe() }.getOrNull()
        if (pipe == null) {
            runCatching { recorder.release() }
            return null
        }

        val readFd = pipe[0]
        val writeFd = pipe[1]

        // Attach hardware echo cancellation & noise suppression to filter out playing reel audio
        attachAudioEffects(recorder.audioSessionId)

        val started = runCatching {
            recorder.startRecording()
            recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING
        }.getOrDefault(false)

        if (!started) {
            releaseAudioEffects()
            runCatching { recorder.release() }
            runCatching { readFd.close() }
            runCatching { writeFd.close() }
            return null
        }

        activeRecorder = recorder
        readEndFd = readFd
        writeEndFd = writeFd
        peakRmsDb = -60f
        captureFailed = false
        isStreaming = true

        streamJob = scope.launch(Dispatchers.IO) {
            val shortBuf = ShortArray(VoicePrintEngine.FRAME_SIZE)
            val byteBuf = ByteArray(VoicePrintEngine.FRAME_SIZE * 2)
            val converter = ByteBuffer.wrap(byteBuf).order(ByteOrder.LITTLE_ENDIAN)
            val outStream = ParcelFileDescriptor.AutoCloseOutputStream(writeFd)
            val startedMs = System.currentTimeMillis()

            try {
                while (isActive && isStreaming && (System.currentTimeMillis() - startedMs) < MAX_STREAM_MS) {
                    val read = recorder.read(shortBuf, 0, VoicePrintEngine.FRAME_SIZE)
                    if (read > 0) {
                        converter.clear()
                        for (i in 0 until read) {
                            converter.putShort(shortBuf[i])
                        }
                        try {
                            outStream.write(byteBuf, 0, read * 2)
                        } catch (_: IOException) {
                            // Recognizer closed its read end after finishing transcription
                            break
                        }

                        if (read == VoicePrintEngine.FRAME_SIZE) {
                            val rawRms = VoicePrintEngine.computeRms(shortBuf)
                            val rmsDb = VoicePrintEngine.rmsToDb(rawRms)
                            if (rmsDb > peakRmsDb) peakRmsDb = rmsDb
                            onRmsLevel(((rmsDb + 50f) / 45f).coerceIn(0f, 1f))

                            if (retainFramesForVoiceLock) {
                                val copy = shortBuf.copyOf()
                                synchronized(lock) {
                                    if (frames.size >= MAX_FRAMES) {
                                        val evicted = frames.removeFirst()
                                        Arrays.fill(evicted, 0)
                                    }
                                    frames.addLast(copy)
                                }
                            }
                        }
                    } else if (read < 0) {
                        captureFailed = true
                        break
                    }
                }
            } catch (_: CancellationException) {
                // Expected when listening concludes
            } catch (_: SecurityException) {
                captureFailed = true
            } catch (_: Exception) {
                captureFailed = true
            } finally {
                Arrays.fill(shortBuf, 0)
                Arrays.fill(byteBuf, 0.toByte())
                runCatching { outStream.flush() }
                runCatching { outStream.close() }
                releaseAudioEffects()
                runCatching {
                    recorder.stop()
                    recorder.release()
                }
                if (activeRecorder === recorder) activeRecorder = null
                if (writeEndFd === writeFd) writeEndFd = null
                isStreaming = false
                onRmsLevel(0f)
            }
        }

        return readFd
    }

    /**
     * Stops streaming cleanly, extracts the VoiceLock embedding from the captured frames,
     * and wipes every raw PCM buffer from memory immediately.
     */
    suspend fun stopExtractAndWipe(): AcousticCaptureResult = withContext(Dispatchers.Default) {
        stopStreamingHandles()
        streamJob?.cancel()
        runCatching { streamJob?.join() }
        streamJob = null

        val snapshot: List<ShortArray> = synchronized(lock) {
            val out = frames.toList()
            frames.clear()
            out
        }

        try {
            if (snapshot.isEmpty()) {
                return@withContext AcousticCaptureResult(
                    featureVector = null,
                    peakRmsDb = peakRmsDb,
                    voicedFrameCount = 0,
                    errorMessage = "No audio frames captured from media-safe microphone pipe.",
                    hardwareContentionDetected = captureFailed
                )
            }
            VoicePrintEngine.analyzeFrames(
                frames = snapshot,
                peakRmsDb = peakRmsDb,
                hardwareContention = captureFailed
            )
        } finally {
            snapshot.forEach { Arrays.fill(it, 0) }
        }
    }

    fun stopAndWipeRaw() {
        stopStreamingHandles()
        streamJob?.cancel()
        streamJob = null
        synchronized(lock) {
            frames.forEach { Arrays.fill(it, 0) }
            frames.clear()
        }
    }

    private fun stopStreamingHandles() {
        isStreaming = false
        runCatching { activeRecorder?.stop() }
        val w = writeEndFd
        writeEndFd = null
        runCatching { w?.close() }
        val r = readEndFd
        readEndFd = null
        runCatching { r?.close() }
    }

    @SuppressLint("MissingPermission")
    private fun createBestRecorder(minBuf: Int): AudioRecord? {
        // VOICE_RECOGNITION avoids aggressive telephony gating and coexists with media playback
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC
        )
        for (src in sources) {
            val rec = runCatching {
                AudioRecord(
                    src,
                    VoicePrintEngine.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf
                )
            }.getOrNull()
            if (rec != null && rec.state == AudioRecord.STATE_INITIALIZED) {
                return rec
            }
            runCatching { rec?.release() }
        }
        return null
    }

    private fun attachAudioEffects(sessionId: Int) {
        releaseAudioEffects()
        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(sessionId)?.apply {
                    enabled = true
                }
            }
        }
        runCatching {
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(sessionId)?.apply {
                    enabled = true
                }
            }
        }
    }

    private fun releaseAudioEffects() {
        runCatching {
            echoCanceler?.release()
        }
        echoCanceler = null
        runCatching {
            noiseSuppressor?.release()
        }
        noiseSuppressor = null
    }

    companion object {
        // Bounded ~4-second sliding audio ring buffer matching ParallelAudioTap
        private const val MAX_FRAMES = 128
        private const val MAX_STREAM_MS = 15_000L
    }
}
