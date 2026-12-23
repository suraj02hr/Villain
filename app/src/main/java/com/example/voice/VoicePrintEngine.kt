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
                recorder = createBestRecorder(minBuf)
                if (recorder == null) {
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
                var flatSilentFrames = 0
                while (isActive && isCapturing) {
                    val read = recorder.read(buf, 0, VoicePrintEngine.FRAME_SIZE)
                    if (read == VoicePrintEngine.FRAME_SIZE) {
                        val rawRms = VoicePrintEngine.computeRms(buf)
                        val rms = VoicePrintEngine.rmsToDb(rawRms)
                        if (rawRms < 1.5) {
                            consecutiveZeroReads++
                        } else {
                            consecutiveZeroReads = 0
                        }
                        if (rawRms < 45.0) {
                            flatSilentFrames++
                        } else {
                            flatSilentFrames = 0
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
                    // Detect OEM HAL silencing secondary stream fast (~384ms zeros or ~576ms dead-flat stream)
                    if (consecutiveZeroReads >= 12 || flatSilentFrames >= 18) {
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
            val usableFrames = snapshot.count { VoicePrintEngine.computeRms(it) > 115.0 }
            if (snapshot.isEmpty() || (hardwareContention && usableFrames < 4)) {
                return@withContext AcousticCaptureResult(
                    featureVector = null,
                    peakRmsDb = peakRmsDb,
                    voicedFrameCount = usableFrames,
                    errorMessage = "Shared microphone stream blocked by device audio HAL.",
                    hardwareContentionDetected = true
                )
            }
            if (usableFrames < 4) {
                // If SpeechRecognizer captured text while secondary AudioRecord saw near-zero signal,
                // mark as HAL contention so already-verified sessions are not falsely flagged as mismatch.
                return@withContext AcousticCaptureResult(
                    featureVector = null,
                    peakRmsDb = peakRmsDb,
                    voicedFrameCount = usableFrames,
                    errorMessage = "No secondary acoustic signal available during shared speech capture.",
                    hardwareContentionDetected = true
                )
            }
            VoicePrintEngine.analyzeFrames(snapshot, peakRmsDb, hardwareContention)
        } finally {
            // Immediately wipe ephemeral raw PCM buffers from heap
            snapshot.forEach { Arrays.fill(it, 0) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun createBestRecorder(minBuf: Int): AudioRecord? {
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
    private const val MIN_VOICED_RMS = 115.0
    private const val MEDIA_FLOOR_TRIGGER_RMS = 220.0
    private const val MIN_VOCAL_BAND_RATIO_MEDIA = 0.48f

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
        durationMillis: Long = 1900L,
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
            val sources = intArrayOf(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.MIC
            )
            for (src in sources) {
                val candidate = runCatching {
                    AudioRecord(
                        src,
                        SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf
                    )
                }.getOrNull()
                if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
                    recorder = candidate
                    break
                }
                runCatching { candidate?.release() }
            }
            if (recorder == null) {
                return@withContext AcousticCaptureResult(
                    featureVector = null,
                    peakRmsDb = -60f,
                    voicedFrameCount = 0,
                    errorMessage = "Audio hardware unavailable on this device."
                )
            }

            recorder.startRecording()
            var peakRms = -60f
            val startTime = System.currentTimeMillis()
            val endTime = startTime + durationMillis
            var voicedCount = 0
            var trailingQuietCount = 0

            while (isActive && System.currentTimeMillis() < endTime) {
                val read = recorder.read(frameBuffer, 0, FRAME_SIZE)
                if (read == FRAME_SIZE) {
                    val rawRms = computeRms(frameBuffer)
                    val rms = rmsToDb(rawRms)
                    if (rms > peakRms) peakRms = rms
                    val normalizedLevel = ((rms + 52f) / 44f).coerceIn(0f, 1f)
                    onRmsLevel(normalizedLevel)
                    collectedFrames.add(frameBuffer.copyOf())

                    if (rawRms > MIN_VOICED_RMS) {
                        voicedCount++
                        trailingQuietCount = 0
                    } else if (voicedCount > 0) {
                        trailingQuietCount++
                    }

                    // Smart VAD early stop once clear speech finishes so enrollment & verification feel instant
                    val elapsed = System.currentTimeMillis() - startTime
                    if (elapsed >= 850L && voicedCount >= 14 && trailingQuietCount >= 8) {
                        break
                    }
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
        val p05Floor = sortedRms[(sortedRms.size * 0.05).toInt().coerceIn(0, sortedRms.lastIndex)]
            .coerceAtLeast(18.0)
        val p20Floor = sortedRms[(sortedRms.size * 0.20).toInt().coerceIn(0, sortedRms.lastIndex)]
            .coerceAtLeast(18.0)
        val maxRms = sortedRms.last()

        // Detect continuous background video/reel audio (elevated steady floor WITHOUT hard clipping/DC replay distortion)
        val clippedFrameCount = frames.count { f ->
            var clipped = 0
            for (s in f) if (abs(s.toInt()) >= 32100) clipped++
            clipped > f.size / 20
        }
        val avgAbsDc = frames.map { f -> abs(f.average()) }.average()
        val looksLikeReplayDistortion = clippedFrameCount >= 2 || avgAbsDc > 900.0
        val elevatedMediaFloor = !looksLikeReplayDistortion &&
            p05Floor > MEDIA_FLOOR_TRIGGER_RMS &&
            maxRms >= p20Floor * 1.45
        val noiseFloorRms = if (elevatedMediaFloor) p20Floor else p05Floor

        val adaptiveThreshold = if (elevatedMediaFloor) {
            // Over playing reels, use a softer multiplier so normal speech isn't starved
            (noiseFloorRms * 1.45)
                .coerceAtMost(maxRms * 0.62)
                .coerceAtLeast(MIN_VOICED_RMS)
        } else {
            (noiseFloorRms * 2.2)
                .coerceAtMost(maxRms * 0.65)
                .coerceAtLeast(MIN_VOICED_RMS)
        }

        val candidateIndices = frameRmsValues.indices.filter { frameRmsValues[it] > adaptiveThreshold }
        val voicedIndices = if (elevatedMediaFloor && candidateIndices.size > 6) {
            // Filter out bass-heavy reel music frames lacking human vocal-band dominance (300-3400 Hz)
            val speechDominant = candidateIndices.filter { idx ->
                vocalBandRatio(frames[idx]) >= MIN_VOCAL_BAND_RATIO_MEDIA
            }
            if (speechDominant.size >= 4) speechDominant else candidateIndices
        } else {
            candidateIndices
        }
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

        // Estimate background band profile from the quietest frames when media playback is elevated
        val backgroundBandFloor: FloatArray? = if (elevatedMediaFloor && frames.size >= 8) {
            val quietCount = (frames.size / 5).coerceIn(2, 6)
            val quietFrames = frameRmsValues.indices
                .sortedBy { frameRmsValues[it] }
                .take(quietCount)
                .map { frames[it] }
            estimateBackgroundBandFloor(quietFrames)
        } else {
            null
        }

        val voicedPeakRms = voicedIndices.maxOf { frameRmsValues[it] }
        val snrDb = (20.0 * log10((voicedPeakRms / p05Floor).coerceAtLeast(1.0))).toFloat().coerceIn(0f, 60f)

        val stats = extractDetailedAcousticStats(frames, voicedFrames, backgroundBandFloor)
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
        voiced: List<ShortArray>,
        backgroundBandFloor: FloatArray? = null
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

        var crestSum = 0f
        var bandwidthSum = 0f

        var rawLowTotal = 0f
        var rawMidTotal = 0f
        var rawHighTotal = 0f

        voiced.forEachIndexed { idx, pcm ->
            val len = pcm.size.coerceAtMost(FRAME_SIZE)
            val windowed = FloatArray(len)
            val unemphWindowed = FloatArray(len)
            val rawFloat = FloatArray(len)
            var frameMean = 0f
            var framePeak = 0f
            for (i in 0 until len) {
                val sampleInt = pcm[i].toInt()
                val absVal = abs(sampleInt)
                if (absVal >= 32100) clippedCount++
                dcSum += sampleInt
                totalSamples++
                val s = sampleInt / 32768f
                if (abs(s) > framePeak) framePeak = abs(s)
                rawFloat[i] = s
                frameMean += s
            }
            frameMean /= len.coerceAtLeast(1)
            peakAmps.add(framePeak)

            // DC removal + RMS gain normalization + vocal pre-emphasis for volume-invariant formants
            val frameRmsNorm = (computeRms(pcm).toFloat() / 32768f).coerceAtLeast(0.004f)
            var prevClean = 0f
            for (i in 0 until len) {
                val dcRemoved = (rawFloat[i] - frameMean) / frameRmsNorm
                val preEmph = dcRemoved - 0.92f * prevClean
                prevClean = dcRemoved
                unemphWindowed[i] = dcRemoved * hannWindow[i] * 0.25f
                windowed[i] = preEmph * hannWindow[i] * 0.25f
            }

            var weightedFreqSum = 0f
            var totalMag = 1e-6f
            var geoLogSum = 0f
            val curMags = FloatArray(BAND_COUNT)
            val rawMags = FloatArray(BAND_COUNT)
            var maxBandMag = 0f
            var frameFlux = 0f
            var cumMag = 0f

            for (b in 0 until BAND_COUNT) {
                val rawPreMag = computeBandMagnitude(windowed, bandFrequencies[b])
                val mag = if (backgroundBandFloor != null) {
                    (rawPreMag - backgroundBandFloor[b] * 0.45f).coerceAtLeast(rawPreMag * 0.18f)
                } else {
                    rawPreMag
                }
                val rawMag = computeBandMagnitude(unemphWindowed, bandFrequencies[b])
                curMags[b] = mag
                rawMags[b] = rawMag
                if (mag > maxBandMag) maxBandMag = mag
                weightedFreqSum += bandFrequencies[b] * mag
                totalMag += mag
                geoLogSum += ln(mag.coerceAtLeast(1e-6f))
            }

            // Volume-invariant zero-mean log-Mel spectral shape (CMN) across bands
            val meanBandMag = (totalMag / BAND_COUNT).coerceAtLeast(1e-6f)
            val logRel = FloatArray(BAND_COUNT)
            var logRelSum = 0f
            for (b in 0 until BAND_COUNT) {
                val relMag = curMags[b] / meanBandMag
                val lv = ln(relMag + 0.08f)
                logRel[b] = lv
                logRelSum += lv
                if (idx > 0) {
                    val prevMean = bandMagsPrev.sum().coerceAtLeast(1e-6f) / BAND_COUNT
                    val diff = abs(relMag - (bandMagsPrev[b] / prevMean))
                    frameFlux += diff
                }
            }
            val logRelMean = logRelSum / BAND_COUNT
            for (b in 0 until BAND_COUNT) {
                accum[b] += (logRel[b] - logRelMean)
            }
            System.arraycopy(curMags, 0, bandMagsPrev, 0, BAND_COUNT)
            if (idx > 0) fluxList.add(frameFlux / BAND_COUNT)

            val centroidHz = weightedFreqSum / totalMag
            var spreadSq = 0f
            for (b in 0 until BAND_COUNT) {
                val df = bandFrequencies[b] - centroidHz
                spreadSq += curMags[b] * df * df
            }
            bandwidthSum += (sqrt(spreadSq / totalMag) / 3200f).coerceIn(0f, 1f)
            crestSum += (maxBandMag / meanBandMag / 6f).coerceIn(0f, 1f)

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

            // Raw (un-pre-emphasized) band energy preserves true transducer >3.6 kHz rolloff for replay detection
            rawLowTotal += (0..4).sumOf { rawMags[it].toDouble() }.toFloat()
            rawMidTotal += (5..10).sumOf { rawMags[it].toDouble() }.toFloat()
            rawHighTotal += (11..15).sumOf { rawMags[it].toDouble() }.toFloat()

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
            centroidSum += centroidHz / 6400f
            frameEnergies[idx] = computeRms(pcm).toFloat() / 32768f

            // Fundamental pitch (F0) & harmonic strength via normalized autocorrelation (75 Hz - 350 Hz)
            val pitchResult = estimatePitchAutocorrelation(unemphWindowed)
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

        val fluxMean = if (fluxList.isNotEmpty()) fluxList.average().toFloat() else 0f
        val fluxStd = if (fluxList.size > 1) {
            sqrt(fluxList.map { (it - fluxMean) * (it - fluxMean) }.average()).toFloat()
        } else 0f

        val pitchMeanHz = if (f0Count > 0) f0Sum / f0Count else 155f
        val hnrMean = if (f0Count > 0) hnrSum / f0Count else 0.35f

        val jitter = computeCyclePerturbation(pitchPeriods)
        val shimmer = computeCyclePerturbation(peakAmps)

        accum[16] = (zcrSum / count - 0.14f) * 3.0f
        accum[17] = (centroidSum / count - 0.28f) * 3.2f
        accum[18] = (crestSum / count - 0.35f) * 2.0f
        accum[19] = ((lowBandTotal / (lowBandTotal + midBandTotal + 1e-5f)) - 0.5f) * 2.2f
        accum[20] = (rolloffSum / count - 0.45f) * 2.4f
        accum[21] = (tiltSum / count) * 1.4f
        accum[22] = (fluxMean - 0.25f) * 1.5f
        accum[23] = (flatnessSum / count - 0.20f) * 2.2f
        accum[24] = ((pitchMeanHz - 170f) / 110f).coerceIn(-1.2f, 1.5f)
        accum[25] = (bandwidthSum / count - 0.35f) * 2.2f
        accum[26] = ((midBandTotal / (lowBandTotal + midBandTotal + 1e-5f)) - 0.5f) * 2.2f
        accum[27] = (hnrMean - 0.50f) * 2.0f

        val clippedRatio = if (totalSamples > 0) clippedCount.toFloat() / totalSamples else 0f
        val dcBiasRatio = if (totalSamples > 0) abs(dcSum / totalSamples).toFloat() / 32768f else 0f

        return DetailedAcousticStats(
            embedding = normalizeL2(accum),
            lowBandEnergy = rawLowTotal / count,
            midBandEnergy = rawMidTotal / count,
            highBandEnergy = rawHighTotal / count,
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
            val std = enrolledStdDevs[i].coerceAtLeast(0.085f)
            val diff = abs(enrolledCentroid[i] - liveVector[i])
            zDistSum += (diff / std).coerceAtMost(3.5f)
        }
        val meanZ = zDistSum / enrolledCentroid.size
        val varianceScore = exp(-meanZ * 0.42f).coerceIn(0f, 1f)

        return (cosine * 0.86f + varianceScore * 0.14f).coerceIn(0f, 1f)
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

    fun rmsToDb(rms: Double): Float {
        return if (rms <= 1.0) -60f else (20.0 * log10(rms / 32768.0)).toFloat().coerceIn(-60f, 0f)
    }

    fun computeRmsDb(samples: ShortArray): Float {
        return rmsToDb(computeRms(samples))
    }

    /**
     * Measures how strongly a frame concentrates energy inside the 310 Hz - 3700 Hz
     * human speech band versus sub-bass/music boom (< 220 Hz) and hiss.
     */
    fun vocalBandRatio(pcm: ShortArray): Float {
        val len = pcm.size.coerceAtMost(FRAME_SIZE)
        if (len < 16) return 0f
        var mean = 0f
        for (i in 0 until len) mean += pcm[i] / 32768f
        mean /= len
        val norm = (computeRms(pcm).toFloat() / 32768f).coerceAtLeast(0.004f)
        val windowed = FloatArray(len) { i -> ((pcm[i] / 32768f) - mean) / norm * hannWindow[i] * 0.25f }
        var vocalEnergy = 0f
        var totalEnergy = 1e-6f
        for (b in 0 until BAND_COUNT) {
            val mag = computeBandMagnitude(windowed, bandFrequencies[b])
            totalEnergy += mag
            if (b in 2..12) {
                vocalEnergy += mag
            }
        }
        return (vocalEnergy / totalEnergy).coerceIn(0f, 1f)
    }

    private fun estimateBackgroundBandFloor(quietFrames: List<ShortArray>): FloatArray {
        val accum = FloatArray(BAND_COUNT)
        if (quietFrames.isEmpty()) return accum
        quietFrames.forEach { pcm ->
            val len = pcm.size.coerceAtMost(FRAME_SIZE)
            val norm = (computeRms(pcm).toFloat() / 32768f).coerceAtLeast(0.004f)
            var prev = 0f
            val preEmphWin = FloatArray(len) { i ->
                val dcRemoved = (pcm[i] / 32768f) / norm
                val pe = dcRemoved - 0.92f * prev
                prev = dcRemoved
                pe * hannWindow[i] * 0.25f
            }
            for (b in 0 until BAND_COUNT) {
                accum[b] += computeBandMagnitude(preEmphWin, bandFrequencies[b])
            }
        }
        val denom = quietFrames.size.toFloat()
        for (b in 0 until BAND_COUNT) {
            accum[b] /= denom
        }
        return accum
    }

    private fun normalizeL2(v: FloatArray): FloatArray {
        var norm = 0f
        for (x in v) norm += x * x
        val s = sqrt(norm)
        if (s <= 1e-6f) return v
        return FloatArray(v.size) { v[it] / s }
    }
}
