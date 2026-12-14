package com.example.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

data class AcousticCaptureResult(
    val featureVector: FloatArray?,
    val peakRmsDb: Float,
    val voicedFrameCount: Int,
    val errorMessage: String? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AcousticCaptureResult) return false
        return featureVector.contentEquals(other.featureVector) &&
            peakRmsDb == other.peakRmsDb &&
            voicedFrameCount == other.voicedFrameCount &&
            errorMessage == other.errorMessage
    }

    override fun hashCode(): Int {
        var result = featureVector?.contentHashCode() ?: 0
        result = 31 * result + peakRmsDb.hashCode()
        result = 31 * result + voicedFrameCount
        result = 31 * result + (errorMessage?.hashCode() ?: 0)
        return result
    }
}

/**
 * Lightweight, 100% on-device acoustic voiceprint extractor & cosine similarity verifier.
 * Extracts 16-dimensional spectral/ZCR/centroid signature from voiced 16kHz PCM frames
 * in <5ms with zero cloud transmission.
 */
object VoicePrintEngine {

    private const val SAMPLE_RATE = 16_000
    private const val FRAME_SIZE = 512
    private const val BAND_COUNT = 12
    private const val VECTOR_DIM = 16

    // Precomputed Mel-spaced probe frequencies from 180 Hz to 5200 Hz
    private val bandFrequencies = floatArrayOf(
        180f, 280f, 400f, 550f, 740f, 980f,
        1280f, 1650f, 2120f, 2750f, 3600f, 4800f
    )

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
            val frameBuffer = ShortArray(FRAME_SIZE)
            val collectedFrames = mutableListOf<ShortArray>()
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

            val vector = extractFeatureVector(collectedFrames)
            val voicedCount = countVoicedFrames(collectedFrames)
            if (vector == null || voicedCount < 4) {
                AcousticCaptureResult(
                    featureVector = null,
                    peakRmsDb = peakRms,
                    voicedFrameCount = voicedCount,
                    errorMessage = "Voice sample too quiet. Speak clearly near the microphone."
                )
            } else {
                AcousticCaptureResult(
                    featureVector = vector,
                    peakRmsDb = peakRms,
                    voicedFrameCount = voicedCount
                )
            }
        } catch (e: SecurityException) {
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
            runCatching {
                recorder?.stop()
                recorder?.release()
            }
            onRmsLevel(0f)
        }
    }

    fun extractFeatureVector(frames: List<ShortArray>): FloatArray? {
        if (frames.isEmpty()) return null
        val voiced = frames.filter { computeRms(it) > 220.0 }
        if (voiced.size < 3) return null

        val accum = FloatArray(VECTOR_DIM)
        var zcrSum = 0f
        var centroidSum = 0f
        var energyVarAccum = 0f
        val frameEnergies = FloatArray(voiced.size)

        voiced.forEachIndexed { idx, pcm ->
            val windowed = FloatArray(FRAME_SIZE) { i ->
                val hann = 0.5f * (1f - cos((2.0 * PI * i) / (FRAME_SIZE - 1)).toFloat())
                (pcm[i] / 32768f) * hann
            }

            // 12 spectral bands via Goertzel/DFT at Mel-spaced center frequencies
            var weightedFreqSum = 0f
            var totalMag = 1e-6f
            for (b in 0 until BAND_COUNT) {
                val mag = computeBandMagnitude(windowed, bandFrequencies[b])
                val logMag = ln(1f + mag * 32f)
                accum[b] += logMag
                weightedFreqSum += bandFrequencies[b] * mag
                totalMag += mag
            }

            // Zero-crossing rate
            var crossings = 0
            for (i in 1 until pcm.size) {
                if ((pcm[i] >= 0 && pcm[i - 1] < 0) || (pcm[i] < 0 && pcm[i - 1] >= 0)) {
                    crossings++
                }
            }
            val zcr = crossings.toFloat() / pcm.size
            zcrSum += zcr
            centroidSum += (weightedFreqSum / totalMag) / 5000f
            val rms = computeRms(pcm).toFloat() / 32768f
            frameEnergies[idx] = rms
        }

        val count = voiced.size.toFloat()
        for (b in 0 until BAND_COUNT) {
            accum[b] /= count
        }
        val meanEnergy = frameEnergies.average().toFloat()
        for (e in frameEnergies) {
            val d = e - meanEnergy
            energyVarAccum += d * d
        }

        accum[12] = zcrSum / count
        accum[13] = centroidSum / count
        accum[14] = sqrt(energyVarAccum / count)
        accum[15] = meanEnergy

        return normalizeL2(accum)
    }

    fun averageVectors(vectors: List<FloatArray>): FloatArray {
        require(vectors.isNotEmpty()) { "At least one voiceprint vector is required" }
        val dim = vectors.first().size
        val sum = FloatArray(dim)
        vectors.forEach { vec ->
            for (i in 0 until dim) {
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

    private fun countVoicedFrames(frames: List<ShortArray>): Int =
        frames.count { computeRms(it) > 220.0 }

    private fun computeRms(samples: ShortArray): Double {
        var sum = 0.0
        for (s in samples) {
            sum += s.toDouble() * s.toDouble()
        }
        return sqrt(sum / samples.size)
    }

    private fun computeRmsDb(samples: ShortArray): Float {
        val rms = computeRms(samples)
        return if (rms <= 1.0) -60f else (20.0 * kotlin.math.log10(rms / 32768.0)).toFloat().coerceIn(-60f, 0f)
    }

    private fun normalizeL2(v: FloatArray): FloatArray {
        var norm = 0f
        for (x in v) norm += x * x
        val s = sqrt(norm)
        if (s <= 1e-6f) return v
        return FloatArray(v.size) { v[it] / s }
    }
}
