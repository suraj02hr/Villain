package com.example.voice

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Fast, bilingual (Hindi + Indian English) TextToSpeech engine for Nexus responses.
 * Features:
 * - Selects high-quality local hi-IN and en-IN voices when available.
 * - Keeps spoken output crisp & concise without long verbose monologues.
 * - Exposes isSpeaking state so the user can interrupt anytime and mic sessions never overlap TTS.
 */
class NexusVoiceOutputEngine(context: Context) {

    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null
    private var isReady = false
    private var released = false

    private var cachedIndianEnglishVoice: Voice? = null
    private var cachedHindiVoice: Voice? = null

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    init {
        tts = TextToSpeech(appContext) { status ->
            if (released || status != TextToSpeech.SUCCESS) return@TextToSpeech
            tts?.let { engine ->
                engine.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                engine.setPitch(0.95f)
                engine.setSpeechRate(1.06f)
                indexVoices(engine)
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        _isSpeaking.value = true
                    }

                    override fun onDone(utteranceId: String?) {
                        _isSpeaking.value = false
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        _isSpeaking.value = false
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        _isSpeaking.value = false
                    }
                })
                isReady = true
            }
        }
    }

    private fun indexVoices(engine: TextToSpeech) {
        val voices = runCatching { engine.voices }.getOrNull().orEmpty()
        cachedIndianEnglishVoice = voices
            .filter { !it.isNetworkConnectionRequired && it.locale.language == "en" }
            .sortedWith(
                compareByDescending<Voice> { it.locale.country == "IN" }
                    .thenByDescending { it.quality }
            )
            .firstOrNull()

        cachedHindiVoice = voices
            .filter { !it.isNetworkConnectionRequired && it.locale.language == "hi" }
            .sortedByDescending { it.quality }
            .firstOrNull()

        cachedIndianEnglishVoice?.let { engine.voice = it }
            ?: run { engine.setLanguage(Locale("en", "IN")) }
    }

    /**
     * Speaks a concise assistant message, interrupting any prior utterance cleanly.
     */
    fun speakConcise(text: String, language: DetectedLanguage = DetectedLanguage.ENGLISH) {
        if (released || !isReady) return
        val engine = tts ?: return
        val clean = sanitizeForSpeech(text)
        if (clean.isEmpty()) return

        val hasDevanagari = Regex("[\\u0900-\\u097F]").containsMatchIn(clean)
        if (hasDevanagari || language == DetectedLanguage.HINDI) {
            cachedHindiVoice?.let { engine.voice = it }
                ?: run { engine.setLanguage(Locale("hi", "IN")) }
        } else {
            cachedIndianEnglishVoice?.let { engine.voice = it }
                ?: run { engine.setLanguage(Locale("en", "IN")) }
        }

        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        }
        engine.speak(clean, TextToSpeech.QUEUE_FLUSH, params, "nexus_reply_${System.currentTimeMillis()}")
    }

    fun stopSpeaking() {
        _isSpeaking.value = false
        runCatching { tts?.stop() }
    }

    fun release() {
        released = true
        isReady = false
        _isSpeaking.value = false
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
    }

    private fun sanitizeForSpeech(raw: String): String {
        val condensed = raw
            .replace(Regex("\\s+"), " ")
            .replace("•", ",")
            .trim()
        // Keep spoken feedback short and crisp (max ~140 chars)
        return if (condensed.length <= 140) condensed else condensed.take(137).trimEnd() + "..."
    }
}
