package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Plays a refined ambient sub-bass intro score alongside a natural, warm baritone
 * TextToSpeech voice announcing: "Developed by Villain. Crafted by Suraj."
 */
class IntroAudioEngine(context: Context) {

    private var tts: TextToSpeech? = null
    private var audioTrack: AudioTrack? = null
    private var released = false

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (!released && status == TextToSpeech.SUCCESS) {
                tts?.apply {
                    configureNaturalVoice(this)
                    // Natural pitch (0.85f) avoids robotic pitch-shift artifacts while remaining deep & warm
                    setPitch(0.85f)
                    setSpeechRate(0.92f)
                    val params = Bundle().apply {
                        putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
                    }
                    // Phonetic "Sooraj" ensures natural pronunciation of SURAJ across English & Indian voices
                    speak(
                        "Developed by Villain... Crafted by Sooraj.",
                        TextToSpeech.QUEUE_FLUSH,
                        params,
                        "nexus_intro_voice"
                    )
                }
            }
        }
    }

    private fun configureNaturalVoice(engine: TextToSpeech) {
        val voices = runCatching { engine.voices }.getOrNull().orEmpty()
        val preferredLocale = Locale("en", "IN")
        val fallbackLocale = Locale.US

        // Pick highest-quality natural voice (preferring en-IN male/neural voices, then en-US)
        val bestVoice = voices
            .filter { v ->
                !v.isNetworkConnectionRequired &&
                    v.quality >= Voice.QUALITY_NORMAL &&
                    v.locale.language == "en"
            }
            .sortedWith(
                compareByDescending<Voice> { it.locale.country == "IN" }
                    .thenByDescending { it.quality }
                    .thenByDescending {
                        val n = it.name.lowercase()
                        n.contains("male") || n.contains("-m-") || n.contains("en-in-x-ene") ||
                            n.contains("en-in-x-end") || n.contains("en-us-x-iom") || n.contains("en-us-x-tpd")
                    }
            )
            .firstOrNull()

        if (bestVoice != null) {
            engine.voice = bestVoice
        } else {
            val res = engine.setLanguage(preferredLocale)
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.setLanguage(fallbackLocale)
            }
        }
    }

    fun playBackgroundScore(scope: CoroutineScope) {
        scope.launch(Dispatchers.Default) {
            if (released) return@launch
            runCatching {
                val sampleRate = 22050
                val durationSec = 3.0f
                val totalSamples = (sampleRate * durationSec).toInt()
                val pcm = ShortArray(totalSamples)

                for (i in 0 until totalSamples) {
                    val t = i.toFloat() / sampleRate
                    val envIn = (t / 0.45f).coerceIn(0f, 1f)
                    val envOut = ((durationSec - t) / 0.8f).coerceIn(0f, 1f)
                    val envelope = envIn * envOut

                    // Warm cinematic pad that stays subtle underneath the human voice
                    val subFreq = 55.0 - (5.0 * (t / durationSec))
                    val sub = sin(2.0 * PI * subFreq * t) * 0.50
                    val fifth = sin(2.0 * PI * 82.41 * t) * 0.25
                    val warmChord = sin(2.0 * PI * 110.0 * t) * exp(-t * 1.1) * 0.16
                    val shimmer = sin(2.0 * PI * 220.0 * t) * sin(2.0 * PI * 1.8 * t) * 0.06

                    val sample = ((sub + fifth + warmChord + shimmer) * envelope * 6200.0)
                        .toInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    pcm[i] = sample.toShort()
                }

                if (released) return@launch
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(pcm.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()

                audioTrack = track
                track.write(pcm, 0, pcm.size)
                track.play()
            }
        }
    }

    fun release() {
        released = true
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        runCatching {
            audioTrack?.stop()
            audioTrack?.release()
        }
        audioTrack = null
    }
}
