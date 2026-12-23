package com.example

import com.example.voice.MediaSafeAudioPolicy
import com.example.voice.VoicePrintEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class NexusMediaSafeAudioUnitTest {

    @Test
    fun policyNeverRequestsAudioFocusOverOverlayOrActiveMedia() {
        assertFalse(MediaSafeAudioPolicy.shouldRequestAudioFocus(fromBackgroundOverlay = true, isMediaPlaying = false))
        assertFalse(MediaSafeAudioPolicy.shouldRequestAudioFocus(fromBackgroundOverlay = true, isMediaPlaying = true))
        assertFalse(MediaSafeAudioPolicy.shouldRequestAudioFocus(fromBackgroundOverlay = false, isMediaPlaying = true))
        assertTrue(MediaSafeAudioPolicy.shouldRequestAudioFocus(fromBackgroundOverlay = false, isMediaPlaying = false))
    }

    @Test
    fun policySelectsAudioSourcePipeOnApi33PlusAndFallsBackSafely() {
        assertTrue(
            MediaSafeAudioPolicy.shouldUseAudioSourcePipe(
                sdkInt = 33,
                pipeSupported = true,
                preserveMediaPlayback = true,
                needsVoiceLockCapture = false
            )
        )
        assertTrue(
            MediaSafeAudioPolicy.shouldUseAudioSourcePipe(
                sdkInt = 36,
                pipeSupported = true,
                preserveMediaPlayback = false,
                needsVoiceLockCapture = true
            )
        )
        assertFalse(
            MediaSafeAudioPolicy.shouldUseAudioSourcePipe(
                sdkInt = 32,
                pipeSupported = true,
                preserveMediaPlayback = true,
                needsVoiceLockCapture = true
            )
        )
        assertFalse(
            MediaSafeAudioPolicy.shouldUseAudioSourcePipe(
                sdkInt = 34,
                pipeSupported = false,
                preserveMediaPlayback = true,
                needsVoiceLockCapture = true
            )
        )

        assertTrue(MediaSafeAudioPolicy.shouldFallbackFromPipeOnError(errorCode = 5, hasPartialText = false, elapsedMs = 200L))
        assertFalse(MediaSafeAudioPolicy.shouldFallbackFromPipeOnError(errorCode = 5, hasPartialText = true, elapsedMs = 200L))
        assertFalse(MediaSafeAudioPolicy.shouldFallbackFromPipeOnError(errorCode = 5, hasPartialText = false, elapsedMs = 4000L))
    }

    @Test
    fun vocalBandRatioDistinguishesSpeechFromBassMusicBoom() {
        val bassFrame = synthSineFrame(freqHz = 95.0, amp = 6000.0)
        val speechFrame = synthHarmonicVoiceFrame(f0Hz = 160.0, amp = 6000.0)

        val bassRatio = VoicePrintEngine.vocalBandRatio(bassFrame)
        val speechRatio = VoicePrintEngine.vocalBandRatio(speechFrame)

        assertTrue("Expected speech vocal ratio ($speechRatio) > bass ratio ($bassRatio)", speechRatio > bassRatio + 0.25f)
    }

    @Test
    fun voicePrintExtractsValidEmbeddingOverContinuousReelMusic() {
        val frames = mutableListOf<ShortArray>()
        // 8 frames of continuous loud bass-heavy reel music floor (~1100 RMS)
        repeat(8) {
            frames.add(synthSineFrame(freqHz = 95.0, amp = 1550.0, phaseOffset = it * 0.4))
        }
        // 16 frames of owner-like harmonic voice layered over the same reel music
        repeat(16) { idx ->
            val bg = synthSineFrame(freqHz = 95.0, amp = 1550.0, phaseOffset = idx * 0.5)
            val voice = synthHarmonicVoiceFrame(f0Hz = 155.0, amp = 4800.0, phaseOffset = idx * 0.2)
            frames.add(ShortArray(VoicePrintEngine.FRAME_SIZE) { i ->
                (bg[i] + voice[i]).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            })
        }

        val noisyResult = VoicePrintEngine.analyzeFrames(frames, peakRmsDb = -14f)
        assertNotNull("Voiceprint should still extract embedding over playing reel", noisyResult.featureVector)
        assertEquals(VoicePrintEngine.VECTOR_DIM, noisyResult.featureVector!!.size)
        assertTrue("Expected at least 6 voiced frames, got ${noisyResult.voicedFrameCount}", noisyResult.voicedFrameCount >= 6)

        // Compare against clean reference voice from the same speaker pitch/harmonics
        val cleanFrames = List(16) { idx ->
            synthHarmonicVoiceFrame(f0Hz = 155.0, amp = 4800.0, phaseOffset = idx * 0.2)
        }
        val cleanResult = VoicePrintEngine.analyzeFrames(cleanFrames, peakRmsDb = -14f)
        assertNotNull(cleanResult.featureVector)
        val noisyVec = requireNotNull(noisyResult.featureVector)
        val cleanVec = requireNotNull(cleanResult.featureVector)
        val sim = VoicePrintEngine.cosineSimilarity(cleanVec, noisyVec)
        assertTrue("Expected strong speaker similarity over reel audio, got $sim", sim > 0.70f)
    }

    private fun synthSineFrame(freqHz: Double, amp: Double, phaseOffset: Double = 0.0): ShortArray {
        return ShortArray(VoicePrintEngine.FRAME_SIZE) { i ->
            val v = sin(2.0 * PI * freqHz * i / VoicePrintEngine.SAMPLE_RATE + phaseOffset) * amp
            v.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    private fun synthHarmonicVoiceFrame(f0Hz: Double, amp: Double, phaseOffset: Double = 0.0): ShortArray {
        return ShortArray(VoicePrintEngine.FRAME_SIZE) { i ->
            val t = i.toDouble() / VoicePrintEngine.SAMPLE_RATE
            val wave = 0.30 * sin(2.0 * PI * f0Hz * t + phaseOffset) +
                0.35 * sin(2.0 * PI * (f0Hz * 3.0) * t + phaseOffset) +
                0.22 * sin(2.0 * PI * (f0Hz * 6.0) * t + phaseOffset) +
                0.13 * sin(2.0 * PI * (f0Hz * 10.0) * t + phaseOffset)
            (wave * amp).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }
}
