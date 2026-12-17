package com.example

import com.example.data.OwnerVoiceProfile
import com.example.security.VoiceLockPreset
import com.example.security.VoiceLockSecurityEngine
import com.example.security.VoiceLockSecurityLayer
import com.example.voice.DetectedLanguage
import com.example.voice.NexusCommand
import com.example.voice.NexusIntentParser
import com.example.voice.VoicePrintEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class NexusVoiceLockBenchmarkTest {

    /**
     * Synthesizes a realistic multi-formant natural human utterance at 16 kHz with
     * organic micro-pitch jitter, vibrato/intonation drift, syllable modulation,
     * and rich high-frequency consonant harmonics (> 3.6 kHz).
     */
    private fun synthesizeNaturalVoiceFrames(
        basePitchHz: Float,
        formantScale: Float,
        highBandGain: Float = 0.22f,
        jitterAmount: Float = 0.032f,
        frameCount: Int = 24,
        seed: Int = 42
    ): List<ShortArray> {
        val rng = Random(seed)
        val sr = VoicePrintEngine.SAMPLE_RATE.toFloat()
        var phase1 = 0.0
        var phaseF1 = 0.0
        var phaseF2 = 0.0
        var phaseHi = 0.0

        return List(frameCount) { fIdx ->
            val buf = ShortArray(VoicePrintEngine.FRAME_SIZE)
            val isPauseFrame = fIdx == 0 || fIdx == frameCount - 1
            // Natural organic pitch micro-jitter & syllable contour across frames
            val framePitch = basePitchHz * (1f + 0.10f * sin(fIdx * 0.52f) + (rng.nextFloat() - 0.5f) * jitterAmount * 2.5f)
            val f1Hz = 520f * formantScale + 110f * sin(fIdx * 0.65f)
            val f2Hz = 1650f * formantScale + 210f * cosAngle(fIdx * 0.55f)
            val fHiHz = 4400f * (0.92f + 0.16f * (rng.nextFloat() - 0.5f))

            // Speech syllable amplitude envelope (short ambient lead-in/out + active voiced bursts)
            val envelope = if (isPauseFrame) {
                0.008f
            } else {
                (0.40f + 0.24f * sin(fIdx * 0.55f) + (rng.nextFloat() - 0.5f) * 0.14f)
                    .coerceIn(0.18f, 0.72f)
            }

            for (i in 0 until VoicePrintEngine.FRAME_SIZE) {
                val samplePitch = framePitch * (1f + (rng.nextFloat() - 0.5f) * jitterAmount)
                phase1 += 2.0 * PI * samplePitch / sr
                phaseF1 += 2.0 * PI * f1Hz / sr
                phaseF2 += 2.0 * PI * f2Hz / sr
                phaseHi += 2.0 * PI * fHiHz / sr

                val sig = if (isPauseFrame) {
                    0.04 * (rng.nextFloat() - 0.5f)
                } else {
                    0.46 * sin(phase1) +
                        0.26 * sin(phase1 * 2.0) +
                        0.32 * sin(phaseF1) +
                        0.24 * sin(phaseF2) +
                        highBandGain * sin(phaseHi) +
                        0.055 * (rng.nextFloat() - 0.5f)
                }

                val scaled = (sig * envelope * 18000.0).toInt().coerceIn(-32767, 32767)
                buf[i] = scaled.toShort()
            }
            buf
        }
    }

    /**
     * Simulates an external micro-speaker replay attack:
     * band-limited (< 3.4 kHz), clipped transducer peaks, and slight DC bias.
     */
    private fun synthesizeReplayAttackFrames(
        basePitchHz: Float,
        formantScale: Float,
        frameCount: Int = 24
    ): List<ShortArray> {
        val natural = synthesizeNaturalVoiceFrames(
            basePitchHz = basePitchHz,
            formantScale = formantScale,
            highBandGain = 0.002f, // Sharp high-frequency rolloff above 3.6 kHz
            jitterAmount = 0.025f,
            frameCount = frameCount,
            seed = 77
        )
        return natural.map { frame ->
            ShortArray(frame.size) { i ->
                // Hard amplifier overdrive clipping + transducer DC offset
                val amplified = (frame[i] * 2.8f + 1950f).toInt().coerceIn(-32767, 32767)
                amplified.toShort()
            }
        }
    }

    /**
     * Simulates a synthetic / cloned neural vocoder voice:
     * zero cycle-to-cycle jitter, frozen phase-locked harmonics, and static frame spectrum.
     */
    private fun synthesizeSyntheticVocoderFrames(
        basePitchHz: Float = 150f,
        frameCount: Int = 24
    ): List<ShortArray> {
        val sr = VoicePrintEngine.SAMPLE_RATE.toFloat()
        return List(frameCount) { fIdx ->
            val isPauseFrame = fIdx == 0 || fIdx == frameCount - 1
            ShortArray(VoicePrintEngine.FRAME_SIZE) { i ->
                if (isPauseFrame) {
                    0
                } else {
                    val t = i / sr
                    val sig = 0.55 * sin(2.0 * PI * basePitchHz * t) +
                        0.25 * sin(2.0 * PI * basePitchHz * 2.0 * t) +
                        0.18 * sin(2.0 * PI * basePitchHz * 3.0 * t)
                    (sig * 12000.0).toInt().toShort()
                }
            }
        }
    }

    private fun cosAngle(x: Float): Float = kotlin.math.cos(x.toDouble()).toFloat()

    @Test
    fun benchmarkSpeakerVerificationDistinguishesOwnerFromImpostorsWithLowLatency() {
        // Enroll 4 varied samples from Owner (F0 ~128 Hz, distinct formant structure)
        val enrollSamples = (1..4).map { idx ->
            val frames = synthesizeNaturalVoiceFrames(
                basePitchHz = 128f + idx * 1.5f,
                formantScale = 0.96f,
                frameCount = 24,
                seed = 10 + idx
            )
            val analysis = VoicePrintEngine.analyzeFrames(frames)
            assertNotNull(analysis.featureVector)
            assertTrue("Genuine enrollment sample rejected: ${analysis.antiSpoof?.summary}", analysis.antiSpoof?.passed == true)
            analysis.featureVector!!
        }

        // Verify enrollment consistency
        val base = enrollSamples.first()
        val (consistent, _) = VoiceLockSecurityEngine.validateEnrollmentConsistency(listOf(base), enrollSamples[1])
        assertTrue("Enrollment samples from same speaker must correlate", consistent)

        val centroid = VoicePrintEngine.averageVectors(enrollSamples)
        val stdDevs = VoicePrintEngine.computeFeatureStdDevs(enrollSamples, centroid)
        val calibratedThreshold = VoiceLockSecurityEngine.calibrateEnrollmentThreshold(
            enrollSamples,
            VoiceLockPreset.BALANCED
        )
        assertTrue(calibratedThreshold in VoiceLockSecurityEngine.MIN_ALLOWED_THRESHOLD..VoiceLockSecurityEngine.MAX_ALLOWED_THRESHOLD)

        val profile = OwnerVoiceProfile(
            featureVector = centroid,
            sampleCount = 4,
            updatedAtMillis = 1_000_000L,
            featureStdDevs = stdDevs,
            calibratedThreshold = calibratedThreshold,
            embeddingVersion = 2
        )

        // Benchmark 5 genuine trials vs 5 impostor trials and measure exact latency
        val benchStartNs = System.nanoTime()
        var genuineAccepted = 0
        var impostorAccepted = 0

        for (t in 1..5) {
            val genuineFrames = synthesizeNaturalVoiceFrames(
                basePitchHz = 129f + t,
                formantScale = 0.97f,
                frameCount = 22,
                seed = 100 + t
            )
            val liveCapture = VoicePrintEngine.analyzeFrames(genuineFrames)
            val gate = VoiceLockSecurityEngine.evaluatePreParseSecurity(
                voiceLockEnabled = true,
                enrolledProfile = profile,
                liveCapture = liveCapture,
                asrConfidence = 0.92f,
                preset = VoiceLockPreset.BALANCED,
                configuredThreshold = calibratedThreshold,
                sessionAlreadyVerified = false,
                fromVoice = true,
                language = DetectedLanguage.HINGLISH
            )
            if (gate.authorized) genuineAccepted++
        }

        for (t in 1..5) {
            val impostorFrames = synthesizeNaturalVoiceFrames(
                basePitchHz = 235f + t * 8f,
                formantScale = 1.42f,
                frameCount = 22,
                seed = 200 + t
            )
            val impostorCapture = VoicePrintEngine.analyzeFrames(impostorFrames)
            val gate = VoiceLockSecurityEngine.evaluatePreParseSecurity(
                voiceLockEnabled = true,
                enrolledProfile = profile,
                liveCapture = impostorCapture,
                asrConfidence = 0.99f, // High ASR transcript confidence must NEVER bypass speaker verification
                preset = VoiceLockPreset.BALANCED,
                configuredThreshold = calibratedThreshold,
                sessionAlreadyVerified = false,
                fromVoice = true,
                language = DetectedLanguage.ENGLISH
            )
            if (gate.authorized) impostorAccepted++
        }

        val totalMs = (System.nanoTime() - benchStartNs) / 1_000_000.0
        val avgMsPerVerify = totalMs / 10.0

        assertEquals("Genuine owner should pass all 5 trials (FRR=0)", 5, genuineAccepted)
        assertEquals("Impostor should pass 0 trials (FAR=0)", 0, impostorAccepted)
        assertTrue("Verification latency too slow: $avgMsPerVerify ms/check", avgMsPerVerify < 80.0)
    }

    @Test
    fun antiSpoofingRejectsReplayAndSyntheticVoiceEvenWhenPitchMatchesOwner() {
        val ownerFrames = synthesizeNaturalVoiceFrames(basePitchHz = 132f, formantScale = 1.0f, seed = 55)
        val ownerAnalysis = VoicePrintEngine.analyzeFrames(ownerFrames)
        assertTrue(ownerAnalysis.antiSpoof?.passed == true)

        val profile = OwnerVoiceProfile(
            featureVector = ownerAnalysis.featureVector!!,
            sampleCount = 4,
            updatedAtMillis = 1_000_000L,
            calibratedThreshold = 0.76f
        )

        // 1. Replay attack with owner pitch/formants -> Layer 2 must flag and reject
        val replayFrames = synthesizeReplayAttackFrames(basePitchHz = 132f, formantScale = 1.0f)
        val replayCapture = VoicePrintEngine.analyzeFrames(replayFrames)
        assertNotNull(replayCapture.antiSpoof)
        assertFalse("Replay attack should fail anti-spoofing", replayCapture.antiSpoof!!.passed)

        val replayGate = VoiceLockSecurityEngine.evaluatePreParseSecurity(
            voiceLockEnabled = true,
            enrolledProfile = profile,
            liveCapture = replayCapture,
            asrConfidence = 0.96f,
            preset = VoiceLockPreset.BALANCED,
            configuredThreshold = 0.76f,
            sessionAlreadyVerified = false,
            fromVoice = true,
            language = DetectedLanguage.ENGLISH
        )
        assertFalse("Replay attack must be rejected by VoiceLock", replayGate.authorized)

        // 2. Synthetic vocoder attack -> Layer 2 must flag and reject
        val syntheticFrames = synthesizeSyntheticVocoderFrames(basePitchHz = 132f)
        val syntheticCapture = VoicePrintEngine.analyzeFrames(syntheticFrames)
        assertNotNull(syntheticCapture.antiSpoof)
        assertFalse("Synthetic vocoder voice must fail anti-spoofing", syntheticCapture.antiSpoof!!.passed)

        val synthGate = VoiceLockSecurityEngine.evaluatePreParseSecurity(
            voiceLockEnabled = true,
            enrolledProfile = profile,
            liveCapture = syntheticCapture,
            asrConfidence = 0.96f,
            preset = VoiceLockPreset.BALANCED,
            configuredThreshold = 0.76f,
            sessionAlreadyVerified = false,
            fromVoice = true,
            language = DetectedLanguage.HINGLISH
        )
        assertFalse("Synthetic voice must be rejected by VoiceLock", synthGate.authorized)
    }

    @Test
    fun multiLayerSecurityFailsClosedAndEnforcesDeviceStepUpForSensitiveActions() {
        // 1. Fail-closed when armed without enrolled profile
        val noProfileGate = VoiceLockSecurityEngine.evaluatePreParseSecurity(
            voiceLockEnabled = true,
            enrolledProfile = null,
            liveCapture = null,
            asrConfidence = 0.99f,
            preset = VoiceLockPreset.STRICT,
            configuredThreshold = 0.84f,
            sessionAlreadyVerified = true,
            fromVoice = true,
            language = DetectedLanguage.ENGLISH
        )
        assertFalse(noProfileGate.authorized)
        assertEquals(VoiceLockSecurityLayer.LAYER_1_SPEAKER_IDENTITY, noProfileGate.failedLayer)

        // 2. Fail-closed on hardware contention unless explicit live scan verified in current unlocked session
        val dummyVec = FloatArray(VoicePrintEngine.VECTOR_DIM) { if (it == 0) 1f else 0f }
        val profile = OwnerVoiceProfile(featureVector = dummyVec, sampleCount = 4, updatedAtMillis = 100L)
        val contendedGate = VoiceLockSecurityEngine.evaluatePreParseSecurity(
            voiceLockEnabled = true,
            enrolledProfile = profile,
            liveCapture = VoicePrintEngine.analyzeFrames(emptyList(), hardwareContention = true),
            asrConfidence = 0.95f,
            preset = VoiceLockPreset.BALANCED,
            configuredThreshold = 0.76f,
            sessionAlreadyVerified = false,
            fromVoice = true,
            language = DetectedLanguage.HINGLISH,
            allowVerifiedSessionOnHardwareContention = true
        )
        assertFalse("Unverified contended session must fail closed", contendedGate.authorized)

        // 3. Layer 5 enforces device Biometric/PIN step-up for sensitive voice commands
        val payCmd = NexusIntentParser.parse("Pay 500 rupees via UPI")
        assertTrue(payCmd is NexusCommand.SensitiveActionRequest)

        val lockChangeCmd = NexusIntentParser.parse("Turn off AudioLock")
        assertTrue(lockChangeCmd is NexusCommand.SensitiveActionRequest)

        val stepUpBlocked = VoiceLockSecurityEngine.evaluatePostParseSecurity(
            command = payCmd,
            asrConfidence = 0.92f,
            fromVoice = true,
            preLayers = emptyList(),
            speakerSimilarity = 0.90f,
            antiSpoof = null,
            stepUpVerified = false,
            deviceScreenLockAvailable = true
        )
        assertFalse(stepUpBlocked.authorized)
        assertTrue(stepUpBlocked.requiresDeviceStepUp)
        assertEquals(VoiceLockSecurityLayer.LAYER_5_STEP_UP_AUTH, stepUpBlocked.failedLayer)

        val stepUpAllowed = VoiceLockSecurityEngine.evaluatePostParseSecurity(
            command = payCmd,
            asrConfidence = 0.92f,
            fromVoice = true,
            preLayers = emptyList(),
            speakerSimilarity = 0.90f,
            antiSpoof = null,
            stepUpVerified = true,
            deviceScreenLockAvailable = true
        )
        assertTrue(stepUpAllowed.authorized)
    }

    @Test
    fun offlineParserNormalizesIndianEnglishHinglishAndCatchesIncompleteFragments() {
        // Incomplete command fragments caught cleanly before execution
        assertTrue(NexusIntentParser.parse("whatsapp par") is NexusCommand.ClarificationNeeded)
        assertTrue(NexusIntentParser.parse("call") is NexusCommand.ClarificationNeeded)
        assertTrue(NexusIntentParser.parse("send message to") is NexusCommand.ClarificationNeeded)
        assertTrue(NexusIntentParser.parse("Call Papa Jii") is NexusCommand.CallContact)

        // ASR phonetic normalization ("watsapp" -> "whatsapp", "khol de" -> "kholo")
        val waCmd = NexusIntentParser.parse("watsapp pe Papa ko hello bhej de")
        assertTrue(waCmd is NexusCommand.WhatsAppMessage)
        assertEquals("papa", (waCmd as NexusCommand.WhatsAppMessage).recipientQuery)

        // Sensitive vault audit command routes cleanly to SensitiveActionRequest
        val auditCmd = NexusIntentParser.parse("Open vault audit logs")
        assertTrue(auditCmd is NexusCommand.SensitiveActionRequest)
    }

    @Test
    fun volumeAndDistanceVarianceStillRecognizesEnrolledOwnerAndCapsBalancedThreshold() {
        val enrollSamples = (1..4).map { idx ->
            val frames = synthesizeNaturalVoiceFrames(
                basePitchHz = 134f + idx * 1.2f,
                formantScale = 1.02f,
                frameCount = 24,
                seed = 300 + idx
            )
            val analysis = VoicePrintEngine.analyzeFrames(frames)
            assertNotNull(analysis.featureVector)
            analysis.featureVector!!
        }

        val centroid = VoicePrintEngine.averageVectors(enrollSamples)
        val stdDevs = VoicePrintEngine.computeFeatureStdDevs(enrollSamples, centroid)
        val calibrated = VoiceLockSecurityEngine.calibrateEnrollmentThreshold(
            enrollSamples,
            VoiceLockPreset.BALANCED
        )
        assertTrue(
            "Balanced calibration drifted too high: $calibrated",
            calibrated in VoiceLockPreset.BALANCED.baseThreshold..(VoiceLockPreset.BALANCED.baseThreshold + 0.04f)
        )

        val profile = OwnerVoiceProfile(
            featureVector = centroid,
            sampleCount = 4,
            updatedAtMillis = 1_000_000L,
            featureStdDevs = stdDevs,
            calibratedThreshold = calibrated,
            embeddingVersion = 3
        )

        // Simulate speaking softly or farther from the phone (0.28x amplitude)
        val quietOwnerFrames = synthesizeNaturalVoiceFrames(
            basePitchHz = 135f,
            formantScale = 1.02f,
            frameCount = 20,
            seed = 415
        ).map { frame ->
            ShortArray(frame.size) { i -> (frame[i] * 0.28f).toInt().toShort() }
        }

        val quietCapture = VoicePrintEngine.analyzeFrames(quietOwnerFrames)
        assertNotNull("Quiet voice should still be captured by high-sensitivity mic", quietCapture.featureVector)
        val quietGate = VoiceLockSecurityEngine.evaluatePreParseSecurity(
            voiceLockEnabled = true,
            enrolledProfile = profile,
            liveCapture = quietCapture,
            asrConfidence = 0.88f,
            preset = VoiceLockPreset.BALANCED,
            configuredThreshold = calibrated,
            sessionAlreadyVerified = false,
            fromVoice = true,
            language = DetectedLanguage.HINGLISH
        )
        assertTrue(
            "Quiet/far owner voice rejected (${quietGate.userMessage})",
            quietGate.authorized
        )
    }
}
