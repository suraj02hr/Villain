package com.example.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Arrays
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Probabilistic acoustic liveness & anti-spoofing assessment.
 * Note: Heuristic voice anti-spoofing reduces replay and synthetic playback risks
 * but cannot guarantee 100% immunity against sophisticated attacks.
 */
data class AntiSpoofAssessment(
    val livenessScore: Float,
    val replayRisk: Float,
    val syntheticRisk: Float,
    val snrDb: Float,
    val passed: Boolean,
    val flags: List<String> = emptyList(),
    val summary: String
)

data class AcousticCaptureResult(
    val featureVector: FloatArray?,
    val peakRmsDb: Float,
    val voicedFrameCount: Int,
    val errorMessage: String? = null,
    val antiSpoof: AntiSpoofAssessment? = null,
    val snrDb: Float = 0f,
    val hardwareContentionDetected: Boolean = false
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AcousticCaptureResult) return false
        return featureVector.contentEquals(other.featureVector) &&
            peakRmsDb == other.peakRmsDb &&
            voicedFrameCount == other.voicedFrameCount &&
            errorMessage == other.errorMessage &&
            antiSpoof == other.antiSpoof &&
            snrDb == other.snrDb &&
            hardwareContentionDetected == other.hardwareContentionDetected
    }

    override fun hashCode(): Int {
        var result = featureVector?.contentHashCode() ?: 0
        result = 31 * result + peakRmsDb.hashCode()
        result = 31 * result + voicedFrameCount
        result = 31 * result + (errorMessage?.hashCode() ?: 0)
        result = 31 * result + (antiSpoof?.hashCode() ?: 0)
        result = 31 * result + snrDb.hashCode()
        result = 31 * result + hardwareContentionDetected.hashCode()
        return result
    }
}

/**
 * Ephemeral in-memory PCM collector that taps live audio frames asynchronously
 * during speech recognition without saving audio files to disk and zeros all
 * buffers immediately upon extraction or cancellation.
 */
class ParallelAudioTap {
    private val lock = Any()
    private val frames = ArrayDeque<ShortArray>(MAX_FRAMES)
    @Volatile
    private var captureJob: Job? = null
    @Volatile
    private var activeRecorder: AudioRecord? = null
    @Volatile
    private var peakRmsDb: Float = -60f
    @Volatile
    private var hardwareContention: Boolean = false
    @Volatile
    private var isCapturing: Boolean = false

    @SuppressLint("MissingPermission")
    fun start(scope: CoroutineScope, onRmsLevel: (Float) -> Unit = {}) {
        stopAndWipeRaw()
        isCapturing = true
        hardwareContention = false
        peakRmsDb = -60f

        captureJob = scope.launch(Dispatchers.IO) {
            val minBuf = AudioRecord.getMinBufferSize(
                VoicePrintEngine.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(VoicePrintEngine.FRAME_SIZE * 4)

            var recorder: AudioRecord? = null
            try {
                recorder = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    VoicePrintEngine.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf
                )
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    hardwareContention = true
                    return@launch
                }
                activeRecorder = recorder
                recorder.startRecording()
                if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    hardwareContention = true
                    return@launch
                }

                val buf = ShortArray(VoicePrintEngine.FRAME_SIZE)
                var consecutiveZeroReads = 0
                while (isActive && isCapturing) {
                    val read = recorder.read(buf, 0, VoicePrintEngine.FRAME_SIZE)
                    if (read == VoicePrintEngine.FRAME_SIZE) {
                        val rms = VoicePrintEngine.computeRmsDb(buf)
                        if (rms <= -59.5f) {
                            consecutiveZeroReads++
                        } else {
                            consecutiveZeroReads = 0
                        }
                        if (rms > peakRmsDb) peakRmsDb = rms
                        val norm = ((rms + 50f) / 45f).coerceIn(0f, 1f)
                        onRmsLevel(norm)

                        val copy = buf.copyOf()
                        synchronized(lock) {
                            if (frames.size >= MAX_FRAMES) {
                                val evicted = frames.removeFirst()
                                Arrays.fill(evicted, 0)
                            }
                            frames.addLast(copy)
                        }
                    } else if (read < 0) {
                        hardwareContention = true
                        break
                    }
                    if (consecutiveZeroReads > 45) {
                        // Hardware HAL likely silenced secondary stream in favor of SpeechRecognizer
                        hardwareContention = true
                    }
                }
                Arrays.fill(buf, 0)
            } catch (_: SecurityException) {
                hardwareContention = true
            } catch (_: CancellationException) {
                // Expected cancellation when recognition concludes
            } catch (_: Exception) {
                hardwareContention = true
            } finally {
                runCatching {
                    recorder?.stop()
                    recorder?.release()
                }
                activeRecorder = null
                isCapturing = false
                onRmsLevel(0f)
            }
        }
    }

    suspend fun stopExtractAndWipe(): AcousticCaptureResult = withContext(Dispatchers.Default) {
        isCapturing = false
        runCatching { activeRecorder?.stop() }
        captureJob?.cancel()
        runCatching { captureJob?.join() }
        captureJob = null

        val snapshot: List<ShortArray> = synchronized(lock) {
            val out = frames.toList()
            frames.clear()
            out
        }

        try {
            if (snapshot.isEmpty() || hardwareContention) {
                val hasUsableFrames = snapshot.count { VoicePrintEngine.computeRms(it) > 220.0 } >= 4
                if (!hasUsableFrames) {
                    return@withContext AcousticCaptureResult(
                        featureVector = null,
                        peakRmsDb = peakRmsDb,
                        voicedFrameCount = 0,
                        errorMessage = if (hardwareContention) {
                            "Shared microphone stream blocked by device audio HAL."
                        } else {
                            "No live voice audio captured during command."
                        },
                        hardwareContentionDetected = hardwareContention
                    )
                }
            }
            VoicePrintEngine.analyzeFrames(snapshot, peakRmsDb, hardwareContention)
        } finally {
            // Immediately wipe ephemeral raw PCM buffers from heap
            snapshot.forEach { Arrays.fill(it, 0) }
        }
    }

    fun stopAndWipeRaw() {
        isCapturing = false
        runCatching { activeRecorder?.stop() }
        captureJob?.cancel()
        captureJob = null
        synchronized(lock) {
            frames.forEach { Arrays.fill(it, 0) }
            frames.clear()
        }
    }

    companion object {
        // Bounded 4-second sliding audio ring buffer (~125 frames @ 32ms/frame) -> zero unbounded memory growth
        private const val MAX_FRAMES = 128
    }
}

/**
 * On-device acoustic biometric extractor, calibrated similarity scorer, and heuristic anti-spoofing analyzer.
 *
 * Extracts a 28-dimensional embedding per voiced utterance:
 *  - [0..15]:  16 Mel/bark log-spectral bands (150 Hz – 6400 Hz)
 *  - [16]:     Normalized zero-crossing rate (ZCR)
 *  - [17]:     Spectral centroid
 *  - [18]:     Energy dynamic variance (RMS spread)
 *  - [19]:     Normalized mean RMS
 *  - [20]:     Spectral rolloff (85% energy frequency)
 *  - [21]:     Spectral tilt (low-vs-high slope)
 *  - [22]:     Spectral flux (articulation dynamics)
 *  - [23]:     Spectral flatness mean (harmonic vs noise balance)
 *  - [24]:     Normalized fundamental pitch (F0 via autocorrelation in 75–350 Hz)
 *  - [25]:     Voiced-to-total frame ratio
 *  - [26]:     Formant ratio (high-mid / low-mid resonance)
 *  - [27]:     Harmonic-to-noise proxy (autocorrelation peak strength)
 *
 * Never stores raw PCM audio and clears temporary frame buffers immediately after processing.
 */
object VoicePrintEngine {

    const val SAMPLE_RATE = 16_000
    const val FRAME_SIZE = 512
    const val VECTOR_DIM = 28
    private const val BAND_COUNT = 16
    private const val MIN_VOICED_RMS = 210.0

    // 16 Mel/Bark-spaced probe frequencies from 150 Hz to 6400 Hz
    private val bandFrequencies = floatArrayOf(
        150f, 220f, 310f, 420f, 560f, 730f, 940f, 1200f,
        1520f, 1920f, 2400f, 3000f, 3700f, 4500f, 5400f, 6400f
    )

    // Precomputed trig lookup tables for zero-allocation Goertzel inner loop
    private val hannWindow = FloatArray(FRAME_SIZE) { i ->
        0.5f * (1f - cos((2.0 * PI * i) / (FRAME_SIZE - 1)).toFloat())
    }

    @SuppressLint("MissingPermission")
    suspend fun captureVoiceSample(
        durationMillis: Long = 2200L,
        onRmsLevel: (Float) -> Unit = {}
    ): AcousticCaptureResult = withContext(Dispatchers.IO) {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(FRAME_SIZE * 4)

        var recorder: AudioRecord? = null
        val collectedFrames = mutableListOf<ShortArray>()
        val frameBuffer = ShortArray(FRAME_SIZE)
        try {
            recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                return@withContext AcousticCaptureResult(
                    featureVector = null,
                    peakRmsDb = -60f,
                    voicedFrameCount = 0,
                    errorMessage = "Audio hardware unavailable on this device."
                )
            }

            recorder.startRecording()
            var peakRms = -60f
            val endTime = System.currentTimeMillis() + durationMillis

            while (isActive && System.currentTimeMillis() < endTime) {
                val read = recorder.read(frameBuffer, 0, FRAME_SIZE)
                if (read == FRAME_SIZE) {
                    val rms = computeRmsDb(frameBuffer)
                    if (rms > peakRms) peakRms = rms
                    val normalizedLevel = ((rms + 50f) / 45f).coerceIn(0f, 1f)
                    onRmsLevel(normalizedLevel)
                    collectedFrames.add(frameBuffer.copyOf())
                }
            }

            analyzeFrames(collectedFrames, peakRms, hardwareContention = false)
        } catch (_: SecurityException) {
            AcousticCaptureResult(
                featureVector = null,
                peakRmsDb = -60f,
                voicedFrameCount = 0,
                errorMessage = "Microphone permission not granted."
            )
        } catch (e: Exception) {
            AcousticCaptureResult(
                featureVector = null,
                peakRmsDb = -60f,
                voicedFrameCount = 0,
                errorMessage = e.localizedMessage ?: "Audio capture error."
            )
        } finally {
            Arrays.fill(frameBuffer, 0)
            collectedFrames.forEach { Arrays.fill(it, 0) }
            collectedFrames.clear()
            runCatching {
                recorder?.stop()
                recorder?.release()
            }
            onRmsLevel(0f)
        }
    }

    /**
     * Pure JVM-safe acoustic analysis (fully unit-testable without Android hardware).
     * Extracts 28-dim speaker embedding + anti-spoofing liveness assessment.
     */
    fun analyzeFrames(
        frames: List<ShortArray>,
        peakRmsDb: Float = -12f,
        hardwareContention: Boolean = false
    ): AcousticCaptureResult {
        if (frames.isEmpty()) {
            return AcousticCaptureResult(
                featureVector = null,
                peakRmsDb = peakRmsDb,
                voicedFrameCount = 0,
                errorMessage = "No audio frames recorded.",
                hardwareContentionDetected = hardwareContention
            )
        }

        val frameRmsValues = DoubleArray(frames.size) { computeRms(frames[it]) }
        val sortedRms = frameRmsValues.sortedArray()
        val noiseFloorRms = sortedRms[(sortedRms.size * 0.05).toInt().coerceIn(0, sortedRms.lastIndex)]
            .coerceAtLeast(18.0)

        val maxRms = sortedRms.last()
        // Adaptive voice threshold scales mildly with ambient noise floor without filtering out continuous voiced bursts
        val adaptiveThreshold = (noiseFloorRms * 2.2)
            .coerceAtMost(maxRms * 0.65)
            .coerceAtLeast(MIN_VOICED_RMS)
        val voicedIndices = frameRmsValues.indices.filter { frameRmsValues[it] > adaptiveThreshold }
        val voicedFrames = voicedIndices.map { frames[it] }

        if (voicedFrames.size < 4) {
            return AcousticCaptureResult(
                featureVector = null,
                peakRmsDb = peakRmsDb,
                voicedFrameCount = voicedFrames.size,
                errorMessage = "Voice sample too quiet or short. Speak clearly near the microphone.",
                hardwareContentionDetected = hardwareContention
            )
        }

        val voicedPeakRms = voicedIndices.maxOf { frameRmsValues[it] }
        val snrDb = (20.0 * log10((voicedPeakRms / noiseFloorRms).coerceAtLeast(1.0))).toFloat().coerceIn(0f, 60f)

        val stats = extractDetailedAcousticStats(frames, voicedFrames)
        val antiSpoof = evaluateAntiSpoofing(frames, voicedFrames, stats, snrDb)

        return AcousticCaptureResult(
            featureVector = stats.embedding,
            peakRmsDb = peakRmsDb,
            voicedFrameCount = voicedFrames.size,
            antiSpoof = antiSpoof,
            snrDb = snrDb,
            hardwareContentionDetected = hardwareContention
        )
    }

    fun extractFeatureVector(frames: List<ShortArray>): FloatArray? {
        if (frames.isEmpty()) return null
        val voiced = frames.filter { computeRms(it) > MIN_VOICED_RMS }
        if (voiced.size < 3) return null
        return extractDetailedAcousticStats(frames, voiced).embedding
    }

    private data class DetailedAcousticStats(
        val embedding: FloatArray,
        val lowBandEnergy: Float,
        val midBandEnergy: Float,
        val highBandEnergy: Float,
        val spectralFluxMean: Float,
        val spectralFluxStd: Float,
        val spectralFlatnessMean: Float,
        val pitchJitter: Float,
        val amplitudeShimmer: Float,
        val hnrMean: Float,
        val clippedSampleRatio: Float,
        val dcBiasRatio: Float
    )

    private fun extractDetailedAcousticStats(
        allFrames: List<ShortArray>,
        voiced: List<ShortArray>
    ): DetailedAcousticStats {
        val accum = FloatArray(VECTOR_DIM)
        val bandMagsPrev = FloatArray(BAND_COUNT)
        val fluxList = ArrayList<Float>(voiced.size)
        val pitchPeriods = ArrayList<Float>(voiced.size)
        val peakAmps = ArrayList<Float>(voiced.size)

        var zcrSum = 0f
        var centroidSum = 0f
        var rolloffSum = 0f
        var tiltSum = 0f
        var flatnessSum = 0f
        var f0Sum = 0f
        var f0Count = 0
        var hnrSum = 0f
        var lowBandTotal = 0f
        var midBandTotal = 0f
        var highBandTotal = 0f

        val frameEnergies = FloatArray(voiced.size)
        var totalSamples = 0L
        var clippedCount = 0L
        var dcSum = 0.0

        voiced.forEachIndexed { idx, pcm ->
            val len = pcm.size.coerceAtMost(FRAME_SIZE)
            val windowed = FloatArray(len)
            var framePeak = 0f
            for (i in 0 until len) {
                val sampleInt = pcm[i].toInt()
                val absVal = abs(sampleInt)
                if (absVal >= 32100) clippedCount++
                dcSum += sampleInt
                totalSamples++
                val s = sampleInt / 32768f
                if (abs(s) > framePeak) framePeak = abs(s)
                windowed[i] = s * hannWindow[i]
            }
            peakAmps.add(framePeak)

            var weightedFreqSum = 0f
            var totalMag = 1e-6f
            var geoLogSum = 0f
            val curMags = FloatArray(BAND_COUNT)
            var frameFlux = 0f
            var cumMag = 0f

            for (b in 0 until BAND_COUNT) {
                val mag = computeBandMagnitude(windowed, bandFrequencies[b])
                curMags[b] = mag
                val logMag = ln(1f + mag * 32f)
                accum[b] += logMag
                weightedFreqSum += bandFrequencies[b] * mag
                totalMag += mag
                geoLogSum += ln(mag.coerceAtLeast(1e-6f))
                if (idx > 0) {
                    val diff = abs(mag - bandMagsPrev[b])
                    frameFlux += diff
                }
            }
            System.arraycopy(curMags, 0, bandMagsPrev, 0, BAND_COUNT)
            if (idx > 0) fluxList.add(frameFlux / BAND_COUNT)

            // Spectral rolloff (85% cumulative energy)
            val targetCum = totalMag * 0.85f
            var rolloffFreq = bandFrequencies.last()
            for (b in 0 until BAND_COUNT) {
                cumMag += curMags[b]
                if (cumMag >= targetCum) {
                    rolloffFreq = bandFrequencies[b]
                    break
                }
            }
            rolloffSum += (rolloffFreq / 6400f)

            val lowE = (0..4).sumOf { curMags[it].toDouble() }.toFloat()
            val midE = (5..10).sumOf { curMags[it].toDouble() }.toFloat()
            val highE = (11..15).sumOf { curMags[it].toDouble() }.toFloat()
            lowBandTotal += lowE
            midBandTotal += midE
            highBandTotal += highE

            tiltSum += ((lowE - highE) / (lowE + highE + 1e-5f))

            val arithMean = totalMag / BAND_COUNT
            val geoMean = exp((geoLogSum / BAND_COUNT).toDouble()).toFloat()
            flatnessSum += (geoMean / (arithMean + 1e-6f)).coerceIn(0f, 1f)

            // Zero-crossing rate
            var crossings = 0
            for (i in 1 until len) {
                if ((pcm[i] >= 0 && pcm[i - 1] < 0) || (pcm[i] < 0 && pcm[i - 1] >= 0)) {
                    crossings++
                }
            }
            zcrSum += crossings.toFloat() / len
            centroidSum += (weightedFreqSum / totalMag) / 6400f
            frameEnergies[idx] = computeRms(pcm).toFloat() / 32768f

            // Fundamental pitch (F0) & harmonic strength via normalized autocorrelation (75 Hz - 350 Hz)
            val pitchResult = estimatePitchAutocorrelation(windowed)
            if (pitchResult != null) {
                f0Sum += pitchResult.first
                f0Count++
                pitchPeriods.add(SAMPLE_RATE / pitchResult.first)
                hnrSum += pitchResult.second
            }
        }

        val count = voiced.size.toFloat()
        for (b in 0 until BAND_COUNT) {
            accum[b] /= count
        }
        val meanEnergy = frameEnergies.average().toFloat()
        var energyVarAccum = 0f
        for (e in frameEnergies) {
            val d = e - meanEnergy
            energyVarAccum += d * d
        }

        val fluxMean = if (fluxList.isNotEmpty()) fluxList.average().toFloat() else 0f
        val fluxStd = if (fluxList.size > 1) {
            sqrt(fluxList.map { (it - fluxMean) * (it - fluxMean) }.average()).toFloat()
        } else 0f

        val pitchMeanHz = if (f0Count > 0) f0Sum / f0Count else 155f
        val hnrMean = if (f0Count > 0) hnrSum / f0Count else 0.35f

        val jitter = computeCyclePerturbation(pitchPeriods)
        val shimmer = computeCyclePerturbation(peakAmps)

        accum[16] = zcrSum / count
        accum[17] = centroidSum / count
        accum[18] = sqrt(energyVarAccum / count)
        accum[19] = meanEnergy
        accum[20] = rolloffSum / count
        accum[21] = (tiltSum / count + 1f) * 0.5f
        accum[22] = (fluxMean * 18f).coerceIn(0f, 1.5f)
        accum[23] = flatnessSum / count
        accum[24] = ((pitchMeanHz - 75f) / 275f).coerceIn(0f, 1f)
        accum[25] = (voiced.size.toFloat() / allFrames.size.coerceAtLeast(1)).coerceIn(0f, 1f)
        accum[26] = (midBandTotal / (lowBandTotal + midBandTotal + 1e-5f)).coerceIn(0f, 1f)
        accum[27] = hnrMean.coerceIn(0f, 1f)

        val clippedRatio = if (totalSamples > 0) clippedCount.toFloat() / totalSamples else 0f
        val dcBiasRatio = if (totalSamples > 0) abs(dcSum / totalSamples).toFloat() / 32768f else 0f

        return DetailedAcousticStats(
            embedding = normalizeL2(accum),
            lowBandEnergy = lowBandTotal / count,
            midBandEnergy = midBandTotal / count,
            highBandEnergy = highBandTotal / count,
            spectralFluxMean = fluxMean,
            spectralFluxStd = fluxStd,
            spectralFlatnessMean = flatnessSum / count,
            pitchJitter = jitter,
            amplitudeShimmer = shimmer,
            hnrMean = hnrMean,
            clippedSampleRatio = clippedRatio,
            dcBiasRatio = dcBiasRatio
        )
    }

    /**
     * Layer 2 heuristic anti-spoofing analyzer checking replay & synthetic voice cues.
     */
    private fun evaluateAntiSpoofing(
        allFrames: List<ShortArray>,
        voicedFrames: List<ShortArray>,
        stats: DetailedAcousticStats,
        snrDb: Float
    ): AntiSpoofAssessment {
        val flags = mutableListOf<String>()
        var replayPenalty = 0f
        var syntheticPenalty = 0f

        // 1. Replay detection: micro-speaker playback & phone recordings attenuate >3.6 kHz sharply
        val highToLowRatio = stats.highBandEnergy / (stats.lowBandEnergy + stats.midBandEnergy + 1e-5f)
        if (highToLowRatio < 0.018f && voicedFrames.size >= 6) {
            replayPenalty += 0.34f
            flags.add("High-band codec cutoff")
        }

        // 2. Speaker clipping / DC transducer distortion from external playback speaker
        if (stats.clippedSampleRatio > 0.025f) {
            replayPenalty += 0.38f
            flags.add("Playback clipping distortion")
        }
        if (stats.dcBiasRatio > 0.05f) {
            replayPenalty += 0.22f
            flags.add("Transducer DC offset")
        }

        // 3. Synthetic / cloned vocoder detection: unnatural mechanical periodicity (near-zero jitter/shimmer)
        if (voicedFrames.size >= 6 && stats.hnrMean > 0.72f && stats.pitchJitter < 0.0022f) {
            syntheticPenalty += 0.42f
            flags.add("Over-periodic vocoder pitch stability")
        }
        if (voicedFrames.size >= 6 && stats.spectralFluxMean < 0.00055f && stats.amplitudeShimmer < 0.012f) {
            syntheticPenalty += 0.35f
            flags.add("Static frame-to-frame spectrum")
        }

        // 4. Flat mechanical tone or neural-vocoder buzz check
        if (stats.spectralFlatnessMean < 0.045f && stats.pitchJitter < 0.003f) {
            syntheticPenalty += 0.30f
            flags.add("Low harmonic complexity")
        }

        // 5. Severe background-noise masking penalty
        if (snrDb < 6f && allFrames.size >= 8) {
            replayPenalty += 0.16f
            flags.add("High background noise (${snrDb.toInt()} dB SNR)")
        }

        val replayRisk = replayPenalty.coerceIn(0f, 1f)
        val syntheticRisk = syntheticPenalty.coerceIn(0f, 1f)
        val combinedRisk = (replayRisk * 0.55f + syntheticRisk * 0.55f).coerceIn(0f, 1f)
        val livenessScore = (1f - combinedRisk).coerceIn(0f, 1f)
        val passed = livenessScore >= 0.58f && replayRisk < 0.52f && syntheticRisk < 0.52f

        val summary = when {
            passed -> "Liveness ${(livenessScore * 100).toInt()}% • Natural speech cues"
            replayRisk >= syntheticRisk -> "Potential replay/cutoff detected (${flags.firstOrNull() ?: "low bandwidth"})"
            else -> "Potential synthetic/cloned cues (${flags.firstOrNull() ?: "static pitch"})"
        }

        return AntiSpoofAssessment(
            livenessScore = livenessScore,
            replayRisk = replayRisk,
            syntheticRisk = syntheticRisk,
            snrDb = snrDb,
            passed = passed,
            flags = flags,
            summary = summary
        )
    }

    /**
     * Calibrated hybrid speaker score combining Cosine similarity (80%) and
     * variance-normalized feature closeness (20% when per-dimension variance is available).
     * Automatically adapts seamlessly for legacy 16-dim enrolled profiles.
     */
    fun computeCalibratedSimilarity(
        enrolledCentroid: FloatArray,
        enrolledStdDevs: FloatArray?,
        liveVector: FloatArray
    ): Float {
        if (enrolledCentroid.isEmpty() || liveVector.isEmpty()) return 0f

        // Graceful backward compatibility if profile is legacy 16-dim
        if (enrolledCentroid.size != liveVector.size) {
            val common = minOf(enrolledCentroid.size, liveVector.size)
            val a = normalizeL2(enrolledCentroid.copyOf(common))
            val b = normalizeL2(liveVector.copyOf(common))
            return cosineSimilarity(a, b)
        }

        val cosine = cosineSimilarity(enrolledCentroid, liveVector)
        if (enrolledStdDevs == null || enrolledStdDevs.size != enrolledCentroid.size) {
            return cosine
        }

        var zDistSum = 0f
        for (i in enrolledCentroid.indices) {
            val std = enrolledStdDevs[i].coerceAtLeast(0.035f)
            val diff = abs(enrolledCentroid[i] - liveVector[i])
            zDistSum += (diff / std).coerceAtMost(4.0f)
        }
        val meanZ = zDistSum / enrolledCentroid.size
        val varianceScore = exp((-meanZ * 0.55).toDouble()).toFloat().coerceIn(0f, 1f)

        return (cosine * 0.78f + varianceScore * 0.22f).coerceIn(0f, 1f)
    }

    /**
     * Computes per-dimension standard deviation across multi-sample enrollment vectors
     * for calibrated speaker matching.
     */
    fun computeFeatureStdDevs(vectors: List<FloatArray>, centroid: FloatArray): FloatArray {
        val dim = centroid.size
        if (vectors.size < 2) return FloatArray(dim) { 0.06f }
        val stds = FloatArray(dim)
        for (d in 0 until dim) {
            var varSum = 0f
            vectors.forEach { vec ->
                if (d < vec.size) {
                    val diff = vec[d] - centroid[d]
                    varSum += diff * diff
                }
            }
            stds[d] = sqrt(varSum / vectors.size).coerceIn(0.025f, 0.25f)
        }
        return stds
    }

    fun averageVectors(vectors: List<FloatArray>): FloatArray {
        require(vectors.isNotEmpty()) { "At least one voiceprint vector is required" }
        val dim = vectors.first().size
        val sum = FloatArray(dim)
        vectors.forEach { vec ->
            for (i in 0 until minOf(dim, vec.size)) {
                sum[i] += vec[i]
            }
        }
        for (i in 0 until dim) {
            sum[i] /= vectors.size.toFloat()
        }
        return normalizeL2(sum)
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.isEmpty()) return 0f
        var dot = 0f
        var normA = 0f
        var normB = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        val denom = sqrt(normA) * sqrt(normB)
        return if (denom <= 1e-6f) 0f else (dot / denom).coerceIn(0f, 1f)
    }

    private fun estimatePitchAutocorrelation(samples: FloatArray): Pair<Float, Float>? {
        val minLag = SAMPLE_RATE / 350 // ~45 samples (~350 Hz)
        val maxLag = (SAMPLE_RATE / 75).coerceAtMost(samples.size / 2) // ~213 samples (~75 Hz)
        if (maxLag <= minLag) return null

        var r0 = 0f
        for (s in samples) r0 += s * s
        if (r0 <= 1e-5f) return null

        var bestLag = -1
        var bestNormCorr = 0f
        for (lag in minLag..maxLag) {
            var corr = 0f
            for (n in 0 until samples.size - lag) {
                corr += samples[n] * samples[n + lag]
            }
            val norm = corr / r0
            if (norm > bestNormCorr) {
                bestNormCorr = norm
                bestLag = lag
            }
        }

        if (bestLag <= 0 || bestNormCorr < 0.25f) return null
        return (SAMPLE_RATE.toFloat() / bestLag) to bestNormCorr
    }

    private fun computeCyclePerturbation(values: List<Float>): Float {
        if (values.size < 3) return 0f
        var diffSum = 0f
        var magSum = 0f
        for (i in 1 until values.size) {
            diffSum += abs(values[i] - values[i - 1])
            magSum += abs(values[i])
        }
        return if (magSum <= 1e-6f) 0f else (diffSum / magSum).coerceIn(0f, 1f)
    }

    private fun computeBandMagnitude(samples: FloatArray, freqHz: Float): Float {
        val omega = (2.0 * PI * freqHz / SAMPLE_RATE).toFloat()
        var real = 0f
        var imag = 0f
        for (n in samples.indices) {
            val angle = omega * n
            real += samples[n] * cos(angle)
            imag -= samples[n] * sin(angle)
        }
        return sqrt(real * real + imag * imag) / samples.size
    }

    fun computeRms(samples: ShortArray): Double {
        var sum = 0.0
        for (s in samples) {
            sum += s.toDouble() * s.toDouble()
        }
        return sqrt(sum / samples.size.coerceAtLeast(1))
    }

    fun computeRmsDb(samples: ShortArray): Float {
        val rms = computeRms(samples)
        return if (rms <= 1.0) -60f else (20.0 * log10(rms / 32768.0)).toFloat().coerceIn(-60f, 0f)
    }

    private fun normalizeL2(v: FloatArray): FloatArray {
        var norm = 0f
        for (x in v) norm += x * x
        val s = sqrt(norm)
        if (s <= 1e-6f) return v
        return FloatArray(v.size) { v[it] / s }
    }
}
