package com.example.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SpeechEngineState(
    val isListening: Boolean = false,
    val partialText: String = "",
    val rmsNormalized: Float = 0f,
    val isRecognizerAvailable: Boolean = true,
    val errorMessage: String? = null
)

/**
 * Low-latency SpeechRecognizer engine supporting English, Hinglish, and Hindi.
 * Reuses a pre-warmed SpeechRecognizer Binder connection, tunes silence endpointing
 * for fast (~450ms) response, recovers commands from partial speech on NO_MATCH,
 * and falls back seamlessly to the system voice prompt if inline recognition is blocked.
 */
class NexusSpeechEngine(
    private val context: Context,
    private val onFinalTranscript: (String) -> Unit,
    private val onNeedActivityFallback: (Intent) -> Unit = {}
) {
    private val _state = MutableStateFlow(
        SpeechEngineState(isRecognizerAvailable = SpeechRecognizer.isRecognitionAvailable(context))
    )
    val state: StateFlow<SpeechEngineState> = _state.asStateFlow()

    private var recognizer: SpeechRecognizer? = null
    private var currentLanguagePref: String = "AUTO"
    private var lastPartialText: String = ""
    private var hasDispatchedSessionResult: Boolean = false
    private var retriedBusy: Boolean = false

    fun warmUp() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) return
        ensureRecognizer()
    }

    fun startListening(languagePref: String = "AUTO") {
        currentLanguagePref = languagePref

        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            _state.value = _state.value.copy(
                isListening = false,
                isRecognizerAvailable = false,
                errorMessage = null
            )
            onNeedActivityFallback(buildRecognizerIntent(languagePref))
            return
        }

        val sr = ensureRecognizer()
        if (sr == null) {
            onNeedActivityFallback(buildRecognizerIntent(languagePref))
            return
        }

        lastPartialText = ""
        hasDispatchedSessionResult = false
        retriedBusy = false

        _state.value = _state.value.copy(
            isListening = true,
            partialText = "",
            errorMessage = null
        )

        runCatching {
            sr.cancel()
            sr.startListening(buildRecognizerIntent(languagePref))
        }.onFailure {
            destroyRecognizer()
            _state.value = _state.value.copy(isListening = false, rmsNormalized = 0f)
            onNeedActivityFallback(buildRecognizerIntent(languagePref))
        }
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
            _state.value = _state.value.copy(isListening = false, rmsNormalized = 0f)
        }

        override fun onError(error: Int) {
            if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY && !retriedBusy) {
                retriedBusy = true
                runCatching {
                    recognizer?.cancel()
                    recognizer?.startListening(buildRecognizerIntent(currentLanguagePref))
                    return
                }
            }

            // Fast partial-speech recovery: if Android already streamed a valid command
            // right before timing out or throwing NO_MATCH, execute it immediately!
            if ((error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) &&
                lastPartialText.length >= 2 &&
                !hasDispatchedSessionResult
            ) {
                dispatchFinalOnce(lastPartialText)
                return
            }

            val shouldFallbackToSheet = error == SpeechRecognizer.ERROR_CLIENT ||
                error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED ||
                error == SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT

            if (shouldFallbackToSheet) {
                destroyRecognizer()
                _state.value = _state.value.copy(
                    isListening = false,
                    rmsNormalized = 0f,
                    errorMessage = null
                )
                onNeedActivityFallback(buildRecognizerIntent(currentLanguagePref))
                return
            }

            val msg = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that — tap mic and speak."
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No voice detected. Tap mic to try again."
                SpeechRecognizer.ERROR_AUDIO -> "Microphone busy — tap mic to retry."
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required."
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                    "Speech service needs internet or an offline voice pack."
                else -> "Voice error ($error) — tap mic to retry."
            }
            _state.value = _state.value.copy(
                isListening = false,
                rmsNormalized = 0f,
                errorMessage = msg
            )
        }

        override fun onResults(results: Bundle?) {
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val best = matches?.firstOrNull()?.trim().orEmpty().ifEmpty { lastPartialText }
            if (best.isNotEmpty()) {
                dispatchFinalOnce(best)
            } else {
                _state.value = _state.value.copy(isListening = false, rmsNormalized = 0f)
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

    private fun dispatchFinalOnce(text: String) {
        if (hasDispatchedSessionResult) return
        hasDispatchedSessionResult = true
        lastPartialText = ""
        _state.value = _state.value.copy(
            isListening = false,
            partialText = text,
            rmsNormalized = 0f,
            errorMessage = null
        )
        onFinalTranscript(text)
    }

    fun buildRecognizerIntent(languagePref: String = currentLanguagePref): Intent {
        val localeTag = when (languagePref) {
            "hi-IN" -> "hi-IN"
            "en-IN" -> "en-IN"
            else -> "en-IN"
        }
        return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 400L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 200L)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak your Nexus command...")
        }
    }

    fun handleActivityFallbackResult(matches: List<String>?) {
        val best = matches?.firstOrNull()?.trim().orEmpty()
        hasDispatchedSessionResult = false
        if (best.isNotEmpty()) {
            dispatchFinalOnce(best)
        } else {
            _state.value = _state.value.copy(isListening = false, rmsNormalized = 0f)
        }
    }

    fun stopListening() {
        runCatching { recognizer?.cancel() }
        _state.value = _state.value.copy(isListening = false, rmsNormalized = 0f)
    }

    private fun destroyRecognizer() {
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    fun destroy() {
        destroyRecognizer()
        _state.value = _state.value.copy(isListening = false, rmsNormalized = 0f)
    }
}
