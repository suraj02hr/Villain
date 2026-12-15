package com.example.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val SPEECH_TAG = "NexusSpeechEngine"

enum class VoicePipelinePhase {
    IDLE,
    LISTENING,
    PROCESSING,
    AWAITING_CONFIRMATION,
    SPEAKING,
    SUCCESS,
    ERROR
}

data class SpeechRecognitionOutcome(
    val bestText: String,
    val alternatives: List<String>,
    val confidence: Float,
    val latencyMs: Long
)

data class SpeechErrorRecord(
    val errorCode: Int,
    val label: String,
    val languagePref: String,
    val timestampMillis: Long = System.currentTimeMillis()
)

data class SpeechEngineState(
    val isListening: Boolean = false,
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
 * Real-time Android SpeechRecognizer engine tuned for Indian English (en-IN) & Hindi (hi-IN).
 * Features:
 * - Pre-warmed Binder connection & debounced session guard (prevents duplicate listening).
 * - Partial streaming results for immediate UI responsiveness & timeout recovery.
 * - N-best hypotheses + Android CONFIDENCE_SCORES forwarding.
 * - Natural pause tolerance & automatic transient busy/offline fallback recovery.
 * - Non-PII error logging (never stores private audio).
 */
class NexusSpeechEngine(
    private val context: Context,
    private val onBeforeStartListening: () -> Unit = {},
    private val onFinalRecognition: (SpeechRecognitionOutcome) -> Unit,
    private val onNeedActivityFallback: (Intent) -> Unit = {}
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _state = MutableStateFlow(
        SpeechEngineState(
            isRecognizerAvailable = SpeechRecognizer.isRecognitionAvailable(context)
        )
    )
    val state: StateFlow<SpeechEngineState> = _state.asStateFlow()

    private var recognizer: SpeechRecognizer? = null
    private var currentLanguagePref: String = "AUTO"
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

    fun startListening(languagePref: String = "AUTO") {
        val now = System.currentTimeMillis()
        // Debounce rapid double-taps (< 320ms) and avoid overlapping sessions
        if ((now - lastStartTriggerMs) < 320L && _state.value.isListening) return
        lastStartTriggerMs = now
        currentLanguagePref = languagePref

        // Stop any active TextToSpeech before opening the microphone
        onBeforeStartListening()

        val localeTag = resolveLocaleTag(languagePref)

        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            _state.value = _state.value.copy(
                isListening = false,
                phase = VoicePipelinePhase.LISTENING,
                activeLocaleTag = localeTag,
                isRecognizerAvailable = false,
                errorMessage = null
            )
            onNeedActivityFallback(buildRecognizerIntent(languagePref, preferOffline = false))
            return
        }

        val sr = ensureRecognizer()
        if (sr == null) {
            onNeedActivityFallback(buildRecognizerIntent(languagePref, preferOffline = false))
            return
        }

        lastPartialText = ""
        hasDispatchedSessionResult = false
        retriedBusy = false
        retriedOfflineOnNetworkError = false
        sessionStartMs = now

        _state.value = _state.value.copy(
            isListening = true,
            phase = VoicePipelinePhase.LISTENING,
            partialText = "",
            activeLocaleTag = localeTag,
            errorMessage = null
        )

        runCatching {
            sr.cancel()
            sr.startListening(buildRecognizerIntent(languagePref, preferOffline = false))
        }.onFailure { err ->
            Log.e(SPEECH_TAG, "Failed to start SpeechRecognizer", err)
            recordError(-1, "Start failed: ${err.javaClass.simpleName}")
            destroyRecognizer()
            _state.value = _state.value.copy(
                isListening = false,
                phase = VoicePipelinePhase.IDLE,
                rmsNormalized = 0f
            )
            onNeedActivityFallback(buildRecognizerIntent(languagePref, preferOffline = false))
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
        sr.setRecognitionListener(createListener())
        recognizer = sr
        return sr
    }

    private fun createListener() = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            _state.value = _state.value.copy(
                isListening = true,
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
                phase = if (!hasDispatchedSessionResult) VoicePipelinePhase.PROCESSING else _state.value.phase,
                rmsNormalized = 0f
            )
        }

        override fun onError(error: Int) {
            if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY && !retriedBusy) {
                retriedBusy = true
                mainHandler.postDelayed({
                    if (!hasDispatchedSessionResult) {
                        runCatching {
                            recognizer?.cancel()
                            recognizer?.startListening(
                                buildRecognizerIntent(currentLanguagePref, preferOffline = retriedOfflineOnNetworkError)
                            )
                        }.onFailure {
                            recordError(error, "Busy retry failed")
                        }
                    }
                }, 160L)
                return
            }

            // Network outage/timeout recovery: attempt once with offline speech pack before failing
            if ((error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT) &&
                !retriedOfflineOnNetworkError &&
                lastPartialText.length < 2
            ) {
                retriedOfflineOnNetworkError = true
                runCatching {
                    recognizer?.cancel()
                    recognizer?.startListening(buildRecognizerIntent(currentLanguagePref, preferOffline = true))
                    return
                }
            }

            // Partial transcript recovery on timeout / no-match when user already spoke usable tokens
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
                    phase = VoicePipelinePhase.IDLE,
                    rmsNormalized = 0f,
                    errorMessage = null
                )
                onNeedActivityFallback(buildRecognizerIntent(currentLanguagePref, preferOffline = false))
                return
            }

            val msg = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that clearly — tap mic and try again."
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech heard — tap mic to speak."
                SpeechRecognizer.ERROR_AUDIO -> "Microphone unavailable — check audio focus and retry."
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required."
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                    "Network issue — connect to internet or enable offline Hindi/English voice pack."
                else -> "Voice recognition error ($error) — tap mic to retry."
            }
            recordError(error, msg)
            _state.value = _state.value.copy(
                isListening = false,
                phase = VoicePipelinePhase.ERROR,
                rmsNormalized = 0f,
                errorMessage = msg
            )
        }

        override fun onResults(results: Bundle?) {
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            val scores = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
            val best = matches.firstOrNull().orEmpty().ifEmpty { lastPartialText }
            val topScore = scores?.firstOrNull()?.takeIf { it in 0f..1f } ?: if (matches.isNotEmpty()) 0.86f else 0.60f

            if (best.isNotEmpty()) {
                dispatchFinalOnce(
                    bestText = best,
                    alternatives = if (matches.isNotEmpty()) matches else listOf(best),
                    confidence = topScore
                )
            } else {
                _state.value = _state.value.copy(
                    isListening = false,
                    phase = VoicePipelinePhase.IDLE,
                    rmsNormalized = 0f
                )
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
        val latency = (System.currentTimeMillis() - sessionStartMs).coerceAtLeast(1L)
        _state.value = _state.value.copy(
            isListening = false,
            phase = VoicePipelinePhase.PROCESSING,
            partialText = bestText,
            rmsNormalized = 0f,
            lastConfidence = confidence,
            lastLatencyMs = latency,
            errorMessage = null
        )
        onFinalRecognition(
            SpeechRecognitionOutcome(
                bestText = bestText,
                alternatives = alternatives,
                confidence = confidence,
                latencyMs = latency
            )
        )
    }

    private fun resolveLocaleTag(languagePref: String): String = when (languagePref) {
        "hi-IN" -> "hi-IN"
        "en-IN" -> "en-IN"
        else -> "en-IN"
    }

    fun buildRecognizerIntent(
        languagePref: String = currentLanguagePref,
        preferOffline: Boolean = false
    ): Intent {
        val localeTag = resolveLocaleTag(languagePref)
        return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            if (preferOffline) {
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            // Balanced endpointing: quick response while forgiving natural Hinglish/Hindi pauses
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 750L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 550L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 280L)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak in Hindi or English...")
        }
    }

    fun handleActivityFallbackResult(matches: List<String>?) {
        val cleaned = matches.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
        val best = cleaned.firstOrNull().orEmpty()
        hasDispatchedSessionResult = false
        if (best.isNotEmpty()) {
            dispatchFinalOnce(bestText = best, alternatives = cleaned, confidence = 0.85f)
        } else {
            _state.value = _state.value.copy(
                isListening = false,
                phase = VoicePipelinePhase.IDLE,
                rmsNormalized = 0f
            )
        }
    }

    fun stopListening() {
        mainHandler.removeCallbacksAndMessages(null)
        runCatching { recognizer?.cancel() }
        _state.value = _state.value.copy(
            isListening = false,
            phase = VoicePipelinePhase.IDLE,
            rmsNormalized = 0f
        )
    }

    private fun recordError(code: Int, label: String) {
        Log.w(SPEECH_TAG, "Recognition error [$code]: $label")
        val updated = (_state.value.errorHistory + SpeechErrorRecord(code, label, currentLanguagePref))
            .takeLast(15)
        _state.value = _state.value.copy(errorHistory = updated)
    }

    private fun destroyRecognizer() {
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    fun destroy() {
        mainHandler.removeCallbacksAndMessages(null)
        destroyRecognizer()
        _state.value = _state.value.copy(
            isListening = false,
            phase = VoicePipelinePhase.IDLE,
            rmsNormalized = 0f
        )
    }
}
