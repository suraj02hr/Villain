package com.example.security

import com.example.data.OwnerVoiceProfile
import com.example.voice.AcousticCaptureResult
import com.example.voice.AntiSpoofAssessment
import com.example.voice.DetectedLanguage
import com.example.voice.NexusCommand
import com.example.voice.VoicePrintEngine
import kotlin.math.abs

enum class VoiceLockSecurityLayer(val layerNumber: Int, val label: String) {
    LAYER_1_SPEAKER_IDENTITY(1, "Speaker Identity"),
    LAYER_2_ANTI_SPOOFING(2, "Replay & Synthetic Check"),
    LAYER_3_ASR_CONFIDENCE(3, "Speech Confidence"),
    LAYER_4_INTENT_VALIDATION(4, "Command Validation"),
    LAYER_5_STEP_UP_AUTH(5, "Permission & Device Auth")
}

enum class VoiceLockPreset(val label: String, val baseThreshold: Float, val minLiveness: Float) {
    BALANCED("Balanced (74%)", 0.74f, 0.54f),
    STRICT("Strict (82%)", 0.82f, 0.62f)
}

data class VoiceLockLayerOutcome(
    val layer: VoiceLockSecurityLayer,
    val passed: Boolean,
    val scorePercent: Int?,
    val reason: String
)

data class VoiceLockGateDecision(
    val authorized: Boolean,
    val requiresDeviceStepUp: Boolean = false,
    val failedLayer: VoiceLockSecurityLayer? = null,
    val speakerSimilarity: Float? = null,
    val antiSpoof: AntiSpoofAssessment? = null,
    val layers: List<VoiceLockLayerOutcome>,
    val userMessage: String,
    val spokenMessage: String
)

/**
 * Stateless, pure-Kotlin 5-layer VoiceLock gate for fail-closed voice authorization.
 *
 * Security invariants:
 * 1. When VoiceLock is enabled, execution fails closed if profile is absent or unverified.
 * 2. Transcript keywords (wake word or user's name) or high ASR accuracy NEVER prove identity.
 * 3. Thresholds are strictly bounded and never lowered automatically on failures.
 * 4. Every layer evaluates independently; failure in any layer blocks execution immediately.
 * 5. Probabilistic voice biometrics are complemented by Android Biometric/PIN step-up auth
 *    for sensitive operations (payments, security changes, private audit logs, VoiceLock reset).
 */
object VoiceLockSecurityEngine {

    const val MIN_ALLOWED_THRESHOLD = 0.72f
    const val MAX_ALLOWED_THRESHOLD = 0.92f
    private const val MIN_VOICE_ASR_CONFIDENCE = 0.52f
    private const val MIN_SENSITIVE_ASR_CONFIDENCE = 0.64f

    /**
     * Evaluates Layers 1–3 BEFORE intent execution or cloud AI fallback:
     * - Layer 1: Enrolled speaker embedding match
     * - Layer 2: Acoustic replay & synthetic voice liveness check
     * - Layer 3: Speech recognition confidence & acoustic SNR sanity
     */
    fun evaluatePreParseSecurity(
        voiceLockEnabled: Boolean,
        enrolledProfile: OwnerVoiceProfile?,
        liveCapture: AcousticCaptureResult?,
        asrConfidence: Float,
        preset: VoiceLockPreset,
        configuredThreshold: Float,
        sessionAlreadyVerified: Boolean,
        fromVoice: Boolean,
        language: DetectedLanguage,
        allowVerifiedSessionOnHardwareContention: Boolean = false
    ): VoiceLockGateDecision {
        val layers = mutableListOf<VoiceLockLayerOutcome>()

        // Layer 3 runs for all voice inputs regardless of VoiceLock enrollment
        val asrOk = !fromVoice || asrConfidence >= MIN_VOICE_ASR_CONFIDENCE
        val asrLayer = VoiceLockLayerOutcome(
            layer = VoiceLockSecurityLayer.LAYER_3_ASR_CONFIDENCE,
            passed = asrOk,
            scorePercent = (asrConfidence * 100f).toInt().coerceIn(0, 100),
            reason = if (asrOk) {
                "ASR confidence ${(asrConfidence * 100).toInt()}%"
            } else {
                "Speech recognition uncertain (${(asrConfidence * 100).toInt()}%)"
            }
        )

        if (!voiceLockEnabled) {
            layers.add(
                VoiceLockLayerOutcome(
                    layer = VoiceLockSecurityLayer.LAYER_1_SPEAKER_IDENTITY,
                    passed = true,
                    scorePercent = null,
                    reason = "VoiceLock off (Standard mode)"
                )
            )
            layers.add(
                VoiceLockLayerOutcome(
                    layer = VoiceLockSecurityLayer.LAYER_2_ANTI_SPOOFING,
                    passed = true,
                    scorePercent = null,
                    reason = "Anti-spoof standby"
                )
            )
            layers.add(asrLayer)
            return if (!asrOk) {
                VoiceLockGateDecision(
                    authorized = false,
                    failedLayer = VoiceLockSecurityLayer.LAYER_3_ASR_CONFIDENCE,
                    layers = layers,
                    userMessage = "Speech recognition was unclear. Please repeat cleanly.",
                    spokenMessage = if (language == DetectedLanguage.ENGLISH) {
                        "Didn't hear that clearly. Please repeat."
                    } else {
                        "आवाज़ साफ नहीं आई। कृपया दोबारा बोलें।"
                    }
                )
            } else {
                VoiceLockGateDecision(
                    authorized = true,
                    layers = layers,
                    userMessage = "Speech check passed",
                    spokenMessage = ""
                )
            }
        }

        // VoiceLock ENABLED -> Fail closed if no enrolled profile exists
        if (enrolledProfile == null) {
            layers.add(
                VoiceLockLayerOutcome(
                    layer = VoiceLockSecurityLayer.LAYER_1_SPEAKER_IDENTITY,
                    passed = false,
                    scorePercent = 0,
                    reason = "No enrolled VoiceLock profile (fail-closed)"
                )
            )
            return VoiceLockGateDecision(
                authorized = false,
                failedLayer = VoiceLockSecurityLayer.LAYER_1_SPEAKER_IDENTITY,
                layers = layers,
                userMessage = "VoiceLock is armed but no voice profile is enrolled. Enroll or verify device lock.",
                spokenMessage = if (language == DetectedLanguage.ENGLISH) {
                    "VoiceLock active. Enroll your voice profile first."
                } else {
                    "वॉयसलॉक चालू है। पहले अपनी आवाज़ एनरोल करें।"
                }
            )
        }

        val effectiveThreshold = maxOf(
            configuredThreshold.coerceIn(MIN_ALLOWED_THRESHOLD, MAX_ALLOWED_THRESHOLD),
            preset.baseThreshold
        )

        // When typed from UI keyboard while session is verified via VoiceLock / Device Credential
        if (!fromVoice && sessionAlreadyVerified) {
            layers.add(
                VoiceLockLayerOutcome(
                    layer = VoiceLockSecurityLayer.LAYER_1_SPEAKER_IDENTITY,
                    passed = true,
                    scorePercent = null,
                    reason = "Verified owner session"
                )
            )
            layers.add(
                VoiceLockLayerOutcome(
                    layer = VoiceLockSecurityLayer.LAYER_2_ANTI_SPOOFING,
                    passed = true,
                    scorePercent = null,
                    reason = "Typed session verified"
                )
            )
            layers.add(asrLayer)
            return VoiceLockGateDecision(
                authorized = true,
                layers = layers,
                userMessage = "Verified session",
                spokenMessage = ""
            )
        }

        // For voice commands when VoiceLock is armed: require live acoustic vector + anti-spoof
        val liveVec = liveCapture?.featureVector
        val liveAntiSpoof = liveCapture?.antiSpoof

        if (liveVec == null || liveAntiSpoof == null) {
            if (liveCapture?.hardwareContentionDetected == true &&
                allowVerifiedSessionOnHardwareContention &&
                sessionAlreadyVerified
            ) {
                layers.add(
                    VoiceLockLayerOutcome(
                        layer = VoiceLockSecurityLayer.LAYER_1_SPEAKER_IDENTITY,
                        passed = true,
                        scorePercent = null,
                        reason = "Session pre-verified via live scan (OEM HAL exclusive mic)"
                    )
                )
                layers.add(
                    VoiceLockLayerOutcome(
                        layer = VoiceLockSecurityLayer.LAYER_2_ANTI_SPOOFING,
                        passed = true,
                        scorePercent = null,
                        reason = "Verified in unlocked screen session"
                    )
                )
                layers.add(asrLayer)
                return if (!asrOk) {
                    VoiceLockGateDecision(
                        authorized = false,
                        failedLayer = VoiceLockSecurityLayer.LAYER_3_ASR_CONFIDENCE,
                        layers = layers,
                        userMessage = "Speech clarity too low (${(asrConfidence * 100).toInt()}%). Repeat command.",
                        spokenMessage = if (language == DetectedLanguage.ENGLISH) {
                            "Speech unclear. Please repeat."
                        } else {
                            "आवाज़ साफ नहीं थी। दोबारा बोलें।"
                        }
                    )
                } else {
                    VoiceLockGateDecision(
                        authorized = true,
                        layers = layers,
                        userMessage = "Session verified (shared mic HAL fallback)",
                        spokenMessage = ""
                    )
                }
            }

            val detailMsg = when {
                liveCapture?.hardwareContentionDetected == true ->
                    "Shared mic blocked by device HAL. Tap Verify VoiceLock once to unlock this session."
                else -> liveCapture?.errorMessage
                    ?: "Voice sample could not be verified. Please speak clearly."
            }
            layers.add(
                VoiceLockLayerOutcome(
                    layer = VoiceLockSecurityLayer.LAYER_1_SPEAKER_IDENTITY,
                    passed = false,
                    scorePercent = 0,
                    reason = detailMsg
                )
            )
            return VoiceLockGateDecision(
                authorized = false,
                failedLayer = VoiceLockSecurityLayer.LAYER_1_SPEAKER_IDENTITY,
                layers = layers,
                userMessage = detailMsg,
                spokenMessage = if (language == DetectedLanguage.ENGLISH) {
                    "Speaker check required. Please verify your voice."
                } else {
                    "आवाज़ की पुष्टि ज़रूरी है। कृपया पहले अपनी आवाज़ वेरिफाई करें।"
                }
            )
        }

        // Layer 1: Speaker Identity Similarity
        val similarity = VoicePrintEngine.computeCalibratedSimilarity(
            enrolledCentroid = enrolledProfile.featureVector,
            enrolledStdDevs = enrolledProfile.featureStdDevs,
            liveVector = liveVec
        )
        val simPct = (similarity * 100f).toInt().coerceIn(0, 100)
        val thresholdPct = (effectiveThreshold * 100f).toInt()
        val speakerMatched = similarity >= effectiveThreshold

        layers.add(
            VoiceLockLayerOutcome(
                layer = VoiceLockSecurityLayer.LAYER_1_SPEAKER_IDENTITY,
                passed = speakerMatched,
                scorePercent = simPct,
                reason = if (speakerMatched) {
                    "Matched owner ($simPct% >= $thresholdPct%)"
                } else {
                    "Speaker mismatch ($simPct% < $thresholdPct%)"
                }
            )
        )

        if (!speakerMatched) {
            return VoiceLockGateDecision(
                authorized = false,
                failedLayer = VoiceLockSecurityLayer.LAYER_1_SPEAKER_IDENTITY,
                speakerSimilarity = similarity,
                antiSpoof = liveAntiSpoof,
                layers = layers,
                userMessage = "VoiceLock rejected: speaker match $simPct% (required $thresholdPct%).",
                spokenMessage = if (language == DetectedLanguage.ENGLISH) {
                    "Voice not recognized. Command rejected."
                } else {
                    "आवाज़ मालिक से मेल नहीं खाती। कमांड रद्द।"
                }
            )
        }

        // Layer 2: Replay & Synthetic Voice Anti-Spoofing (independent of similarity!)
        val spoofOk = liveAntiSpoof.passed && liveAntiSpoof.livenessScore >= preset.minLiveness
        val livenessPct = (liveAntiSpoof.livenessScore * 100f).toInt().coerceIn(0, 100)
        layers.add(
            VoiceLockLayerOutcome(
                layer = VoiceLockSecurityLayer.LAYER_2_ANTI_SPOOFING,
                passed = spoofOk,
                scorePercent = livenessPct,
                reason = liveAntiSpoof.summary
            )
        )

        if (!spoofOk) {
            return VoiceLockGateDecision(
                authorized = false,
                failedLayer = VoiceLockSecurityLayer.LAYER_2_ANTI_SPOOFING,
                speakerSimilarity = similarity,
                antiSpoof = liveAntiSpoof,
                layers = layers,
                userMessage = "Anti-Spoof rejected: ${liveAntiSpoof.summary}",
                spokenMessage = if (language == DetectedLanguage.ENGLISH) {
                    "Voice liveness check failed. Command rejected."
                } else {
                    "वॉयस लाइवनेस जांच विफल। कमांड रद्द।"
                }
            )
        }

        // Layer 3: ASR confidence & background noise check
        layers.add(asrLayer)
        if (!asrOk) {
            return VoiceLockGateDecision(
                authorized = false,
                failedLayer = VoiceLockSecurityLayer.LAYER_3_ASR_CONFIDENCE,
                speakerSimilarity = similarity,
                antiSpoof = liveAntiSpoof,
                layers = layers,
                userMessage = "Speech clarity too low (${(asrConfidence * 100).toInt()}%). Repeat command.",
                spokenMessage = if (language == DetectedLanguage.ENGLISH) {
                    "Speech unclear. Please repeat."
                } else {
                    "आवाज़ साफ नहीं थी। दोबारा बोलें।"
                }
            )
        }

        return VoiceLockGateDecision(
            authorized = true,
            speakerSimilarity = similarity,
            antiSpoof = liveAntiSpoof,
            layers = layers,
            userMessage = "Verified ($simPct% match • $livenessPct% liveness)",
            spokenMessage = ""
        )
    }

    /**
     * Evaluates Layers 4 & 5 AFTER intent parsing (works identically for offline parser & Gemini fallback).
     */
    fun evaluatePostParseSecurity(
        command: NexusCommand,
        asrConfidence: Float,
        fromVoice: Boolean,
        preLayers: List<VoiceLockLayerOutcome>,
        speakerSimilarity: Float?,
        antiSpoof: AntiSpoofAssessment?,
        stepUpVerified: Boolean,
        deviceScreenLockAvailable: Boolean
    ): VoiceLockGateDecision {
        val layers = preLayers.toMutableList()

        // Layer 4: Command-intent validation
        val intentValid = command !is NexusCommand.LegalBlocked &&
            command !is NexusCommand.Unknown &&
            !isCommandPayloadMalformed(command)
        layers.add(
            VoiceLockLayerOutcome(
                layer = VoiceLockSecurityLayer.LAYER_4_INTENT_VALIDATION,
                passed = intentValid,
                scorePercent = null,
                reason = when (command) {
                    is NexusCommand.LegalBlocked -> command.reason
                    is NexusCommand.Unknown -> "Unrecognized command"
                    else -> if (intentValid) "Intent validated" else "Incomplete command parameters"
                }
            )
        )

        if (!intentValid) {
            return VoiceLockGateDecision(
                authorized = false,
                failedLayer = VoiceLockSecurityLayer.LAYER_4_INTENT_VALIDATION,
                speakerSimilarity = speakerSimilarity,
                antiSpoof = antiSpoof,
                layers = layers,
                userMessage = if (command is NexusCommand.LegalBlocked) {
                    command.reason
                } else {
                    "Command intent incomplete or rejected by validation."
                },
                spokenMessage = if (command.language == DetectedLanguage.ENGLISH) {
                    "Command not allowed or incomplete."
                } else {
                    "यह कमांड अधूरा या अस्वीकृत है।"
                }
            )
        }

        // Layer 5: Elevated ASR threshold for sensitive calls/messages + Device Auth for high-risk actions
        val sensitiveForAsr = command is NexusCommand.CallContact ||
            command is NexusCommand.WhatsAppMessage ||
            command is NexusCommand.SensitiveActionRequest ||
            (command is NexusCommand.InstagramControl && command.action.isSensitive)

        if (fromVoice && sensitiveForAsr && asrConfidence < MIN_SENSITIVE_ASR_CONFIDENCE) {
            layers.add(
                VoiceLockLayerOutcome(
                    layer = VoiceLockSecurityLayer.LAYER_5_STEP_UP_AUTH,
                    passed = false,
                    scorePercent = (asrConfidence * 100).toInt(),
                    reason = "Sensitive action requires >=64% speech clarity"
                )
            )
            return VoiceLockGateDecision(
                authorized = false,
                failedLayer = VoiceLockSecurityLayer.LAYER_5_STEP_UP_AUTH,
                speakerSimilarity = speakerSimilarity,
                antiSpoof = antiSpoof,
                layers = layers,
                userMessage = "Speech clarity too low for sensitive action. Repeat clearly.",
                spokenMessage = if (command.language == DetectedLanguage.ENGLISH) {
                    "Please repeat that clearly."
                } else {
                    "कृपया दोबारा साफ बोलें।"
                }
            )
        }

        val requiresStepUp = requiresAdditionalDeviceAuth(command)
        if (requiresStepUp && !stepUpVerified && deviceScreenLockAvailable) {
            layers.add(
                VoiceLockLayerOutcome(
                    layer = VoiceLockSecurityLayer.LAYER_5_STEP_UP_AUTH,
                    passed = false,
                    scorePercent = null,
                    reason = "Requires phone biometric or PIN confirmation"
                )
            )
            return VoiceLockGateDecision(
                authorized = false,
                requiresDeviceStepUp = true,
                failedLayer = VoiceLockSecurityLayer.LAYER_5_STEP_UP_AUTH,
                speakerSimilarity = speakerSimilarity,
                antiSpoof = antiSpoof,
                layers = layers,
                userMessage = "Additional phone Biometric/PIN verification required for this sensitive action.",
                spokenMessage = if (command.language == DetectedLanguage.ENGLISH) {
                    "Confirm your phone biometric or PIN to proceed."
                } else {
                    "आगे बढ़ने के लिए फोन का फिंगरप्रिंट या पिन कन्फर्म करें।"
                }
            )
        }

        layers.add(
            VoiceLockLayerOutcome(
                layer = VoiceLockSecurityLayer.LAYER_5_STEP_UP_AUTH,
                passed = true,
                scorePercent = null,
                reason = if (requiresStepUp) "Device credential verified" else "Standard permissions check passed"
            )
        )

        return VoiceLockGateDecision(
            authorized = true,
            speakerSimilarity = speakerSimilarity,
            antiSpoof = antiSpoof,
            layers = layers,
            userMessage = "All 5 VoiceLock checks passed",
            spokenMessage = ""
        )
    }

    /**
     * Checks whether a set of enrollment samples has consistent intra-speaker embeddings
     * so noisy/impostor captures during enrollment are rejected before saving.
     */
    fun validateEnrollmentConsistency(
        existingSamples: List<FloatArray>,
        candidateSample: FloatArray
    ): Pair<Boolean, Float> {
        if (existingSamples.isEmpty()) return true to 1.0f
        val centroid = VoicePrintEngine.averageVectors(existingSamples)
        val sim = VoicePrintEngine.cosineSimilarity(centroid, candidateSample)
        // Intra-speaker utterances across varied Hindi/English phrases should correlate >= 0.62
        return (sim >= 0.62f) to sim
    }

    /**
     * Calibrates an enrollment threshold based on measured intra-speaker sample similarity
     * and chosen security preset, strictly clamped within preset bounds so Balanced mode never
     * silently locks into an overly strict 90%+ gate.
     */
    fun calibrateEnrollmentThreshold(
        samples: List<FloatArray>,
        preset: VoiceLockPreset
    ): Float {
        if (samples.size < 2) return preset.baseThreshold
        val centroid = VoicePrintEngine.averageVectors(samples)
        val minIntra = samples.minOf { VoicePrintEngine.cosineSimilarity(centroid, it) }
        val margin = if (preset == VoiceLockPreset.STRICT) 0.06f else 0.11f
        val maxCap = (preset.baseThreshold + 0.04f).coerceAtMost(MAX_ALLOWED_THRESHOLD)
        val candidate = (minIntra - margin).coerceIn(preset.baseThreshold, maxCap)
        return maxOf(candidate, MIN_ALLOWED_THRESHOLD)
    }

    fun requiresAdditionalDeviceAuth(command: NexusCommand): Boolean {
        if (command is NexusCommand.SensitiveActionRequest) return true
        if (command is NexusCommand.InstagramControl && command.action.isSensitive) return true
        val lower = command.strippedText.lowercase()
        val sensitiveKeywords = Regex(
            "\\b(upi|pay|payment|paise|money|transfer|bank|pin|password|otp|" +
                "voicelock|voice lock|audiolock|audio lock|security|vault|audit|" +
                "reset|wipe|delete voice|reenroll|re-enroll)\\b"
        )
        return sensitiveKeywords.containsMatchIn(lower)
    }

    private fun isCommandPayloadMalformed(command: NexusCommand): Boolean {
        return when (command) {
            is NexusCommand.CallContact -> command.contactQuery.isBlank()
            is NexusCommand.WhatsAppMessage -> command.recipientQuery.isBlank() || command.messageBody.isBlank()
            is NexusCommand.MessageDraftNeeded -> command.recipientQuery.isBlank()
            is NexusCommand.GoogleSearch -> command.query.isBlank()
            is NexusCommand.YouTubeSearch -> command.query.isBlank()
            is NexusCommand.OpenApp -> command.appQuery.isBlank()
            is NexusCommand.NavigateMaps -> command.destination.isBlank()
            else -> false
        }
    }
}
