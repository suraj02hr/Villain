package com.example.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private const val SPEECH_TAG = "NexusSpeechEngine"

enum class VoicePipelinePhase(val badgeLabel: String) {
    IDLE("READY"),
    LISTENING("LISTENING"),
    VERIFYING_SPEAKER("VERIFYING SPEAKER"),
    UNDERSTANDING("UNDERSTANDING"),
    EXECUTING("EXECUTING"),
    AWAITING_CONFIRMATION("AWAITING CONFIRMATION"),
    SPEAKING("SPEAKING"),
    COMPLETED("COMPLETED"),
    REJECTED("REJECTED")
}

data class SpeechRecognitionOutcome(
    val bestText: String,
    val alternatives: List<String>,
    val confidence: Float,
    val latencyMs: Long,
    val liveAcousticCapture: AcousticCaptureResult? = null
)

data class SpeechErrorRecord(
    val errorCode: Int,
    val label: String,
    val languagePref: String,
    val timestampMillis: Long = System.currentTimeMillis()
)

data class SpeechEngineState(
    val isListening: Boolean = false,
    val isMicHardwareActive: Boolean = false,
    val phase: VoicePipelinePhase = VoicePipelinePhase.IDLE,
    val partialText: String = "",
    val rmsNormalized: Float = 0f,
    val lastConfidence: Float? = null,
    val lastLatencyMs: Long? = null,
    val activeLocaleTag: String = "en-IN",
    val isRecognizerAvailable: Boolean = true,
    val errorMessage: String? = null,
    val errorHistory: List<SpeechErrorRecord> = emptyList()
)

/**
 * Real-time Android SpeechRecognizer + parallel VoiceLock acoustic coordinator
 * tuned for Indian English (en-IN), Hindi (hi-IN), and Hinglish.
 *
 * Features:
 * - Single coordinated mic lifecycle (never spawns overlapping sessions).
 * - Optional parallel `ParallelAudioTap` during listening so ASR + speaker biometric +
 *   anti-spoofing run concurrently on background threads without blocking UI.
 * - Live partial streaming results with intelligent endpointing tolerances.
 * - N-best hypotheses + CONFIDENCE_SCORES + automatic transient error / offline recovery.
 * - Guaranteed memory buffer wiping when listening completes or aborts.
 */
class NexusSpeechEngine(
    private val context: Context,
    private val onBeforeStartListening: () -> Unit = {},
    private val onFinalRecognition: (SpeechRecognitionOutcome) -> Unit,
    private val onNeedActivityFallback: (Intent) -> Unit = {},
    private val onBackgroundError: (errorCode: Int, message: String) -> Unit = { _, _ -> }
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val engineErrorHandler = CoroutineExceptionHandler { _, err ->
        Log.e(SPEECH_TAG, "Recovered speech coroutine error: ${err.javaClass.simpleName}")
    }
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + engineErrorHandler)
    private val parallelAudioTap = ParallelAudioTap()
    private val mediaSafeSpeechPipe = MediaSafeSpeechPipe()
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var activeFocusRequest: AudioFocusRequest? = null

    private val _state = MutableStateFlow(
        SpeechEngineState(
            isRecognizerAvailable = SpeechRecognizer.isRecognitionAvailable(context)
        )
    )
    val state: StateFlow<SpeechEngineState> = _state.asStateFlow()

    private var recognizer: SpeechRecognizer? = null
    private var isRecognizerBusy = false
    private var currentLanguagePref: String = "AUTO"
    private var currentVoiceLockTapEnabled: Boolean = false
    private var isBackgroundOverlaySession: Boolean = false
    private var lastPartialText: String = ""
    private var hasDispatchedSessionResult: Boolean = false
    private var retriedBusy: Boolean = false
    private var retriedOfflineOnNetworkError: Boolean = false
    private var sessionStartMs: Long = 0L
    private var lastStartTriggerMs: Long = 0L

    fun warmUp() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) return
        ensureRecognizer()
    }

    private var preferOfflineOnly: Boolean = false
    private var preserveMediaPlayback: Boolean = false
    private var usingAudioSourcePipe: Boolean = false
    private var retriedWithoutPipe: Boolean = false
    private var audioSourcePipeSupported: Boolean = true

    fun startListening(
        languagePref: String = "AUTO",
        enableParallelVoiceLockTap: Boolean = false,
        fromBackgroundOverlay: Boolean = false,
        preferOffline: Boolean = false
    ) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post {
                startListening(languagePref, enableParallelVoiceLockTap, fromBackgroundOverlay, preferOffline)
            }
            return
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            val msg = "Microphone permission required."
            _state.value = _state.value.copy(
                isListening = false,
                isMicHardwareActive = false,
                phase = VoicePipelinePhase.REJECTED,
                errorMessage = msg
            )
            onBackgroundError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS, msg)
            return
        }

        val now = System.currentTimeMillis()
        // Debounce rapid double-taps (< 220ms) and avoid overlapping mic sessions
        if ((now - lastStartTriggerMs) < 220L && _state.value.isListening) return
        lastStartTriggerMs = now
        currentLanguagePref = languagePref
        currentVoiceLockTapEnabled = enableParallelVoiceLockTap
        isBackgroundOverlaySession = fromBackgroundOverlay
        preferOfflineOnly = preferOffline

        // Interrupt any active TTS without touching external video/reel audio focus
        onBeforeStartListening()
        parallelAudioTap.stopAndWipeRaw()
        mediaSafeSpeechPipe.stopAndWipeRaw()

        val isMediaPlaying = runCatching { audioManager?.isMusicActive == true }.getOrDefault(false)
        val shouldRequestFocus = MediaSafeAudioPolicy.shouldRequestAudioFocus(
            fromBackgroundOverlay = fromBackgroundOverlay,
            isMediaPlaying = isMediaPlaying
        )
        preserveMediaPlayback = !shouldRequestFocus
        if (shouldRequestFocus) {
            requestTransientVoiceFocus(gentleDuckOnly = true)
        } else {
            // Never request AudioFocus when watching Reels/videos or using the floating overlay
            abandonVoiceFocus()
        }

        val localeTag = resolveLocaleTag(languagePref)

        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            abandonVoiceFocus()
            _state.value = _state.value.copy(
                isListening = false,
                isMicHardwareActive = false,
                phase = if (fromBackgroundOverlay) VoicePipelinePhase.REJECTED else VoicePipelinePhase.LISTENING,
                activeLocaleTag = localeTag,
                isRecognizerAvailable = false,
                errorMessage = if (fromBackgroundOverlay) "Speech recognition service unavailable." else null
            )
            if (fromBackgroundOverlay) {
                onBackgroundError(SpeechRecognizer.ERROR_CLIENT, "Speech recognition service unavailable.")
            } else {
                onNeedActivityFallback(buildRecognizerIntent(languagePref, preferOffline = false))
            }
            return
        }

        val sr = ensureRecognizer()
        if (sr == null) {
            abandonVoiceFocus()
            if (fromBackgroundOverlay) {
                onBackgroundError(SpeechRecognizer.ERROR_CLIENT, "Could not initialize speech recognizer.")
            } else {
                onNeedActivityFallback(buildRecognizerIntent(languagePref, preferOffline = false))
            }
            return
        }

        lastPartialText = ""
        hasDispatchedSessionResult = false
        retriedBusy = false
        retriedOfflineOnNetworkError = false
        retriedWithoutPipe = false
        usingAudioSourcePipe = false
        sessionStartMs = now

        _state.value = _state.value.copy(
            isListening = true,
            isMicHardwareActive = true,
            phase = VoicePipelinePhase.LISTENING,
            partialText = "",
            activeLocaleTag = localeTag,
            errorMessage = null
        )

        if (!fromBackgroundOverlay) {
            com.example.service.NexusHapticHelper.pulseSoft(context)
        }

        val shouldPipe = MediaSafeAudioPolicy.shouldUseAudioSourcePipe(
            sdkInt = Build.VERSION.SDK_INT,
            pipeSupported = audioSourcePipeSupported,
            preserveMediaPlayback = preserveMediaPlayback,
            needsVoiceLockCapture = enableParallelVoiceLockTap
        )

        var pipeReadFd: ParcelFileDescriptor? = null
        if (shouldPipe) {
            pipeReadFd = mediaSafeSpeechPipe.start(
                scope = engineScope,
                retainFramesForVoiceLock = enableParallelVoiceLockTap,
                onRmsLevel = { level ->
                    if (_state.value.isListening) {
                        _state.value = _state.value.copy(rmsNormalized = level)
                    }
                }
            )
            usingAudioSourcePipe = pipeReadFd != null
        }

        if (!usingAudioSourcePipe && enableParallelVoiceLockTap) {
            parallelAudioTap.start(engineScope)
        }

        runCatching {
            if (isRecognizerBusy) {
                sr.cancel()
            }
            isRecognizerBusy = true
            sr.startListening(
                buildRecognizerIntent(
                    languagePref = languagePref,
                    preferOffline = preferOfflineOnly,
                    audioSourceReadFd = pipeReadFd
                )
            )
        }.onFailure { err ->
            isRecognizerBusy = false
            abandonVoiceFocus()
            Log.e(SPEECH_TAG, "Failed to start SpeechRecognizer", err)
            recordError(-1, "Start failed: ${err.javaClass.simpleName}")
            parallelAudioTap.stopAndWipeRaw()
            mediaSafeSpeechPipe.stopAndWipeRaw()
            val failedWithPipe = usingAudioSourcePipe
            usingAudioSourcePipe = false
            if (failedWithPipe) {
                audioSourcePipeSupported = false
                retryStandardWithoutPipe(languagePref, enableParallelVoiceLockTap, preferOfflineOnly)
                return@onFailure
            }
            destroyRecognizer()
            _state.value = _state.value.copy(
                isListening = false,
                isMicHardwareActive = false,
                phase = VoicePipelinePhase.IDLE,
                rmsNormalized = 0f
            )
            if (fromBackgroundOverlay) {
                onBackgroundError(-1, "Background microphone start failed.")
            } else {
                onNeedActivityFallback(buildRecognizerIntent(languagePref, preferOffline = false))
            }
        }
    }

    private fun retryStandardWithoutPipe(
        languagePref: String,
        enableParallelVoiceLockTap: Boolean,
        preferOffline: Boolean
    ) {
        if (retriedWithoutPipe) return
        retriedWithoutPipe = true
        val sr = ensureRecognizer() ?: return
        if (enableParallelVoiceLockTap) {
            parallelAudioTap.start(engineScope)
        }
        runCatching {
            sr.cancel()
            isRecognizerBusy = true
            sr.startListening(buildRecognizerIntent(languagePref, preferOffline = preferOffline))
        }.onFailure {
            isRecognizerBusy = false
            parallelAudioTap.stopAndWipeRaw()
            _state.value = _state.value.copy(
                isListening = false,
                isMicHardwareActive = false,
                phase = VoicePipelinePhase.IDLE,
                rmsNormalized = 0f
            )
            if (isBackgroundOverlaySession) {
                onBackgroundError(-1, "Background microphone start failed.")
            }
        }
    }

    fun updatePhase(phase: VoicePipelinePhase, errorMessage: String? = null) {
        _state.value = _state.value.copy(
            phase = phase,
            errorMessage = errorMessage
        )
    }

    private fun ensureRecognizer(): SpeechRecognizer? {
        recognizer?.let { return it }
        val sr = runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull() ?: return null
        val bound = runCatching { sr.setRecognitionListener(createListener()) }.isSuccess
        if (!bound) {
            runCatching { sr.destroy() }
            return null
        }
        recognizer = sr
        return sr
    }

    private fun createListener() = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            _state.value = _state.value.copy(
                isListening = true,
                isMicHardwareActive = true,
                phase = VoicePipelinePhase.LISTENING,
                errorMessage = null
            )
        }

        override fun onBeginningOfSpeech() {}

        override fun onRmsChanged(rmsdB: Float) {
            val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            _state.value = _state.value.copy(rmsNormalized = norm)
        }

        override fun onBufferReceived(buffer: ByteArray?) {}

        override fun onEndOfSpeech() {
            _state.value = _state.value.copy(
                isListening = false,
                isMicHardwareActive = false,
                phase = if (!hasDispatchedSessionResult) {
                    if (currentVoiceLockTapEnabled) VoicePipelinePhase.VERIFYING_SPEAKER
                    else VoicePipelinePhase.UNDERSTANDING
                } else {
                    _state.value.phase
                },
                rmsNormalized = 0f
            )
        }

        override fun onError(error: Int) {
            isRecognizerBusy = false
            val elapsedMs = System.currentTimeMillis() - sessionStartMs
            if (usingAudioSourcePipe &&
                !retriedWithoutPipe &&
                MediaSafeAudioPolicy.shouldFallbackFromPipeOnError(
                    errorCode = error,
                    hasPartialText = lastPartialText.isNotBlank(),
                    elapsedMs = elapsedMs
                )
            ) {
                audioSourcePipeSupported = false
                usingAudioSourcePipe = false
                mediaSafeSpeechPipe.stopAndWipeRaw()
                retryStandardWithoutPipe(currentLanguagePref, currentVoiceLockTapEnabled, preferOfflineOnly)
                return
            }

            if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY && !retriedBusy) {
                retriedBusy = true
                mainHandler.postDelayed({
                    if (!hasDispatchedSessionResult) {
                        runCatching {
                            recognizer?.cancel()
                            isRecognizerBusy = true
                            recognizer?.startListening(
                                buildRecognizerIntent(currentLanguagePref, preferOffline = retriedOfflineOnNetworkError)
                            )
                        }.onFailure {
                            isRecognizerBusy = false
                            abandonVoiceFocus()
                            parallelAudioTap.stopAndWipeRaw()
                            mediaSafeSpeechPipe.stopAndWipeRaw()
                            recordError(error, "Busy retry failed")
                        }
                    }
                }, 120L)
                return
            }

            if ((error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT) &&
                !retriedOfflineOnNetworkError &&
                lastPartialText.length < 2
            ) {
                retriedOfflineOnNetworkError = true
                usingAudioSourcePipe = false
                mediaSafeSpeechPipe.stopAndWipeRaw()
                runCatching {
                    recognizer?.cancel()
                    recognizer?.startListening(buildRecognizerIntent(currentLanguagePref, preferOffline = true))
                    return
                }
            }

            if ((error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) &&
                lastPartialText.length >= 2 &&
                !hasDispatchedSessionResult
            ) {
                dispatchFinalOnce(
                    bestText = lastPartialText,
                    alternatives = listOf(lastPartialText),
                    confidence = 0.62f
                )
                return
            }

            abandonVoiceFocus()
            parallelAudioTap.stopAndWipeRaw()
            mediaSafeSpeechPipe.stopAndWipeRaw()
            usingAudioSourcePipe = false

            val shouldFallbackToSheet = error == SpeechRecognizer.ERROR_CLIENT ||
                error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED ||
                error == SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT

            if (shouldFallbackToSheet) {
                recordError(error, "Fallback sheet triggered (code=$error)")
                destroyRecognizer()
                _state.value = _state.value.copy(
                    isListening = false,
                    isMicHardwareActive = false,
                    phase = VoicePipelinePhase.IDLE,
                    rmsNormalized = 0f,
                    errorMessage = null
                )
                if (isBackgroundOverlaySession) {
                    onBackgroundError(error, "Background recognizer error ($error).")
                } else {
                    onNeedActivityFallback(buildRecognizerIntent(currentLanguagePref, preferOffline = false))
                }
                return
            }

            val msg = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that clearly — tap mic and try again."
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech heard — tap mic to speak."
                SpeechRecognizer.ERROR_AUDIO -> "Microphone unavailable — check audio focus and retry."
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required."
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                    "Network issue — connect or use offline Hindi/English voice pack."
                else -> "Voice recognition error ($error) — tap mic to retry."
            }
            recordError(error, msg)
            _state.value = _state.value.copy(
                isListening = false,
                isMicHardwareActive = false,
                phase = if (isBackgroundOverlaySession &&
                    (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                ) {
                    VoicePipelinePhase.IDLE
                } else {
                    VoicePipelinePhase.REJECTED
                },
                rmsNormalized = 0f,
                errorMessage = if (isBackgroundOverlaySession &&
                    (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                ) null else msg
            )
            if (isBackgroundOverlaySession) {
                onBackgroundError(error, msg)
            }
        }

        override fun onResults(results: Bundle?) {
            isRecognizerBusy = false
            abandonVoiceFocus()
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            val scores = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
            val best = matches.firstOrNull().orEmpty().ifEmpty { lastPartialText }
            // Ignore sentinel 0.0f / -1.0f scores returned by some OEM speech recognizers
            val topScore = scores?.firstOrNull()?.takeIf { it > 0.05f && it <= 1f }
                ?: if (matches.isNotEmpty()) 0.88f else 0.64f

            if (best.isNotEmpty()) {
                dispatchFinalOnce(
                    bestText = best,
                    alternatives = if (matches.isNotEmpty()) matches else listOf(best),
                    confidence = topScore
                )
            } else {
                parallelAudioTap.stopAndWipeRaw()
                mediaSafeSpeechPipe.stopAndWipeRaw()
                usingAudioSourcePipe = false
                _state.value = _state.value.copy(
                    isListening = false,
                    isMicHardwareActive = false,
                    phase = VoicePipelinePhase.IDLE,
                    rmsNormalized = 0f
                )
                if (isBackgroundOverlaySession) {
                    onBackgroundError(SpeechRecognizer.ERROR_NO_MATCH, "No speech recognized.")
                }
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val partial = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (partial.isNotBlank()) {
                lastPartialText = partial
                _state.value = _state.value.copy(partialText = partial)
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    private fun dispatchFinalOnce(
        bestText: String,
        alternatives: List<String>,
        confidence: Float
    ) {
        if (hasDispatchedSessionResult) return
        hasDispatchedSessionResult = true
        lastPartialText = ""
        val tapEnabled = currentVoiceLockTapEnabled
        val fromPipe = usingAudioSourcePipe
        usingAudioSourcePipe = false

        _state.value = _state.value.copy(
            isListening = false,
            isMicHardwareActive = false,
            phase = if (tapEnabled) VoicePipelinePhase.VERIFYING_SPEAKER else VoicePipelinePhase.UNDERSTANDING,
            partialText = bestText,
            rmsNormalized = 0f,
            lastConfidence = confidence,
            errorMessage = null
        )

        engineScope.launch {
            val captureResult = if (fromPipe) {
                if (tapEnabled) {
                    mediaSafeSpeechPipe.stopExtractAndWipe()
                } else {
                    mediaSafeSpeechPipe.stopAndWipeRaw()
                    null
                }
            } else if (tapEnabled) {
                parallelAudioTap.stopExtractAndWipe()
            } else {
                parallelAudioTap.stopAndWipeRaw()
                null
            }
            val latency = (System.currentTimeMillis() - sessionStartMs).coerceAtLeast(1L)
            _state.value = _state.value.copy(lastLatencyMs = latency)

            onFinalRecognition(
                SpeechRecognitionOutcome(
                    bestText = bestText,
                    alternatives = alternatives,
                    confidence = confidence,
                    latencyMs = latency,
                    liveAcousticCapture = captureResult
                )
            )
        }
    }

    private fun resolveLocaleTag(languagePref: String): String = when (languagePref) {
        "hi-IN" -> "hi-IN"
        "en-IN" -> "en-IN"
        else -> "en-IN"
    }

    fun buildRecognizerIntent(
        languagePref: String = currentLanguagePref,
        preferOffline: Boolean = false,
        audioSourceReadFd: ParcelFileDescriptor? = null
    ): Intent {
        val localeTag = resolveLocaleTag(languagePref)
        return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            if (preferOffline) {
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            if (audioSourceReadFd != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, audioSourceReadFd)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, VoicePrintEngine.SAMPLE_RATE)
            }
            // Ultra-responsive endpointing: catches 1-word commands cleanly and cuts trailing lag
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 400L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 260L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 120L)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak naturally in Hindi, Hinglish, or English...")
        }
    }

    fun handleActivityFallbackResult(matches: List<String>?) {
        val cleaned = matches.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
        val best = cleaned.firstOrNull().orEmpty()
        hasDispatchedSessionResult = false
        currentVoiceLockTapEnabled = false
        parallelAudioTap.stopAndWipeRaw()
        if (best.isNotEmpty()) {
            dispatchFinalOnce(bestText = best, alternatives = cleaned, confidence = 0.85f)
        } else {
            _state.value = _state.value.copy(
                isListening = false,
                isMicHardwareActive = false,
                phase = VoicePipelinePhase.IDLE,
                rmsNormalized = 0f
            )
        }
    }

    fun stopListening() {
        isRecognizerBusy = false
        usingAudioSourcePipe = false
        abandonVoiceFocus()
        mainHandler.removeCallbacksAndMessages(null)
        parallelAudioTap.stopAndWipeRaw()
        mediaSafeSpeechPipe.stopAndWipeRaw()
        runCatching { recognizer?.cancel() }
        _state.value = _state.value.copy(
            isListening = false,
            isMicHardwareActive = false,
            phase = VoicePipelinePhase.IDLE,
            rmsNormalized = 0f
        )
    }

    private fun requestTransientVoiceFocus(gentleDuckOnly: Boolean = false) {
        val am = audioManager ?: return
        val focusGain = if (gentleDuckOnly) {
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
        } else {
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(focusGain)
                    .setWillPauseWhenDucked(false)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .build()
                activeFocusRequest = req
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    null,
                    AudioManager.STREAM_MUSIC,
                    focusGain
                )
            }
        }
    }

    private fun abandonVoiceFocus() {
        val am = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                activeFocusRequest?.let { am.abandonAudioFocusRequest(it) }
                activeFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(null)
            }
        }
    }

    private fun recordError(code: Int, label: String) {
        Log.w(SPEECH_TAG, "Recognition error [$code]: $label")
        val updated = (_state.value.errorHistory + SpeechErrorRecord(code, label, currentLanguagePref))
            .takeLast(15)
        _state.value = _state.value.copy(errorHistory = updated)
    }

    private fun destroyRecognizer() {
        isRecognizerBusy = false
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    fun destroy() {
        isRecognizerBusy = false
        usingAudioSourcePipe = false
        abandonVoiceFocus()
        mainHandler.removeCallbacksAndMessages(null)
        parallelAudioTap.stopAndWipeRaw()
        mediaSafeSpeechPipe.stopAndWipeRaw()
        destroyRecognizer()
        engineScope.cancel()
        _state.value = _state.value.copy(
            isListening = false,
            isMicHardwareActive = false,
            phase = VoicePipelinePhase.IDLE,
            rmsNormalized = 0f
        )
    }
}
