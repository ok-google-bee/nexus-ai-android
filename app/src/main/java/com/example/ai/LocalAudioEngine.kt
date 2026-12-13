package com.example.ai

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.example.android.NexusDeviceBridge
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class AudioSignalStats(
    val sampleRateHz: Int,
    val durationMs: Long,
    val peakAmplitude: Float,
    val peakDbfs: Float,
    val rmsDbfs: Float,
    val clippedSamples: Int
)

/**
 * Pure-Kotlin 16-bit PCM WAV DSP utilities (unit-tested on JVM without Android runtime).
 */
object WavDsp {
    const val SAMPLE_RATE = 16_000
    const val CHANNELS = 1
    const val BITS_PER_SAMPLE = 16
    const val HEADER_BYTES = 44

    fun buildWavHeader(pcmByteSize: Int, sampleRate: Int = SAMPLE_RATE, channels: Int = CHANNELS): ByteArray {
        val byteRate = sampleRate * channels * (BITS_PER_SAMPLE / 8)
        val blockAlign = channels * (BITS_PER_SAMPLE / 8)
        val totalDataLen = pcmByteSize + 36
        return ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(totalDataLen)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM chunk size
            putShort(1.toShort()) // PCM format
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(BITS_PER_SAMPLE.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(pcmByteSize)
        }.array()
    }

    fun pcmBytesToSamples(pcmBytes: ByteArray): ShortArray {
        val count = pcmBytes.size / 2
        val out = ShortArray(count)
        ByteBuffer.wrap(pcmBytes, 0, count * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(out)
        return out
    }

    fun samplesToWavBytes(samples: ShortArray, sampleRate: Int = SAMPLE_RATE): ByteArray {
        val pcmSize = samples.size * 2
        val buf = ByteBuffer.allocate(HEADER_BYTES + pcmSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(buildWavHeader(pcmSize, sampleRate, 1))
        samples.forEach { buf.putShort(it) }
        return buf.array()
    }

    fun estimateWavDurationMs(wavBytes: ByteArray, defaultSampleRate: Int = SAMPLE_RATE): Long {
        if (wavBytes.size <= HEADER_BYTES) return 0L
        val rate = if (wavBytes.size >= 28) {
            ByteBuffer.wrap(wavBytes, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int.takeIf { it in 8000..192000 } ?: defaultSampleRate
        } else defaultSampleRate
        val pcmBytes = wavBytes.size - HEADER_BYTES
        val bytesPerSec = rate * 2L
        return ((pcmBytes * 1000L) / bytesPerSec).coerceAtLeast(1L)
    }

    fun trimAndProcessWav(
        wavBytes: ByteArray,
        trimStartMs: Long,
        trimEndMs: Long,
        gainMultiplier: Float,
        fadeInMs: Long,
        fadeOutMs: Long
    ): ByteArray {
        require(wavBytes.size > HEADER_BYTES) { "Invalid or empty WAV audio." }
        val sampleRate = ByteBuffer.wrap(wavBytes, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int
            .takeIf { it in 8000..192000 } ?: SAMPLE_RATE
        val pcm = wavBytes.copyOfRange(HEADER_BYTES, wavBytes.size)
        val allSamples = pcmBytesToSamples(pcm)
        if (allSamples.isEmpty()) return wavBytes

        val startSample = ((trimStartMs.coerceAtLeast(0L) * sampleRate) / 1000L).toInt()
            .coerceIn(0, (allSamples.size - 1).coerceAtLeast(0))
        val requestedEnd = if (trimEndMs <= 0L) allSamples.size else ((trimEndMs * sampleRate) / 1000L).toInt()
        val endSample = requestedEnd.coerceIn(startSample + 1, allSamples.size)

        val slice = allSamples.copyOfRange(startSample, endSample)
        val safeGain = gainMultiplier.coerceIn(0.1f, 3.0f)
        val fadeInSamples = ((fadeInMs.coerceAtLeast(0L) * sampleRate) / 1000L).toInt().coerceAtMost(slice.size / 2)
        val fadeOutSamples = ((fadeOutMs.coerceAtLeast(0L) * sampleRate) / 1000L).toInt().coerceAtMost(slice.size / 2)

        for (i in slice.indices) {
            var env = 1.0f
            if (fadeInSamples > 0 && i < fadeInSamples) {
                env *= i.toFloat() / fadeInSamples.toFloat()
            }
            val fromEnd = slice.size - 1 - i
            if (fadeOutSamples > 0 && fromEnd < fadeOutSamples) {
                env *= fromEnd.toFloat() / fadeOutSamples.toFloat()
            }
            val scaled = (slice[i].toFloat() * safeGain * env).roundToInt()
            slice[i] = scaled.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return samplesToWavBytes(slice, sampleRate)
    }

    private fun extractRate(wavBytes: ByteArray): Int =
        if (wavBytes.size >= 28) {
            ByteBuffer.wrap(wavBytes, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int
                .takeIf { it in 8000..192000 } ?: SAMPLE_RATE
        } else SAMPLE_RATE

    fun analyzeWavStats(wavBytes: ByteArray): AudioSignalStats {
        if (wavBytes.size <= HEADER_BYTES) {
            return AudioSignalStats(SAMPLE_RATE, 0L, 0f, -96f, -96f, 0)
        }
        val rate = extractRate(wavBytes)
        val samples = pcmBytesToSamples(wavBytes.copyOfRange(HEADER_BYTES, wavBytes.size))
        if (samples.isEmpty()) return AudioSignalStats(rate, 0L, 0f, -96f, -96f, 0)

        var maxAbs = 0
        var sumSq = 0.0
        var clipped = 0
        for (s in samples) {
            val a = abs(s.toInt())
            if (a > maxAbs) maxAbs = a
            if (a >= Short.MAX_VALUE - 2) clipped++
            val norm = s.toDouble() / Short.MAX_VALUE.toDouble()
            sumSq += norm * norm
        }
        val peakNorm = (maxAbs.toFloat() / Short.MAX_VALUE.toFloat()).coerceIn(0f, 1f)
        val rmsNorm = sqrt(sumSq / samples.size.toDouble()).toFloat().coerceIn(0f, 1f)
        val peakDb = if (peakNorm > 1e-5f) (20.0 * log10(peakNorm.toDouble())).toFloat() else -96f
        val rmsDb = if (rmsNorm > 1e-5f) (20.0 * log10(rmsNorm.toDouble())).toFloat() else -96f
        return AudioSignalStats(
            sampleRateHz = rate,
            durationMs = estimateWavDurationMs(wavBytes, rate),
            peakAmplitude = peakNorm,
            peakDbfs = peakDb,
            rmsDbfs = rmsDb,
            clippedSamples = clipped
        )
    }

    fun computeWaveformBars(wavBytes: ByteArray, barCount: Int = 48): List<Float> {
        val count = barCount.coerceIn(8, 128)
        if (wavBytes.size <= HEADER_BYTES) return List(count) { 0f }
        val samples = pcmBytesToSamples(wavBytes.copyOfRange(HEADER_BYTES, wavBytes.size))
        if (samples.isEmpty()) return List(count) { 0f }
        val step = max(1, samples.size / count)
        return List(count) { idx ->
            val start = (idx * step).coerceAtMost(samples.size - 1)
            val end = ((idx + 1) * step).coerceAtMost(samples.size)
            var peak = 0
            for (j in start until end) {
                val a = abs(samples[j].toInt())
                if (a > peak) peak = a
            }
            (peak.toFloat() / Short.MAX_VALUE.toFloat()).coerceIn(0.04f, 1f)
        }
    }

    fun normalizeWav(wavBytes: ByteArray, targetPeak: Float = 0.90f): ByteArray {
        require(wavBytes.size > HEADER_BYTES) { "Invalid or empty WAV audio." }
        val rate = extractRate(wavBytes)
        val samples = pcmBytesToSamples(wavBytes.copyOfRange(HEADER_BYTES, wavBytes.size))
        if (samples.isEmpty()) return wavBytes
        var maxAbs = 0
        for (s in samples) {
            val a = abs(s.toInt())
            if (a > maxAbs) maxAbs = a
        }
        if (maxAbs < 16) return wavBytes
        val desiredMax = targetPeak.coerceIn(0.1f, 0.99f) * Short.MAX_VALUE.toFloat()
        val factor = desiredMax / maxAbs.toFloat()
        val out = ShortArray(samples.size) { i ->
            (samples[i].toFloat() * factor).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return samplesToWavBytes(out, rate)
    }

    fun trimSilence(wavBytes: ByteArray, threshold: Float = 0.02f): ByteArray {
        require(wavBytes.size > HEADER_BYTES) { "Invalid or empty WAV audio." }
        val rate = extractRate(wavBytes)
        val samples = pcmBytesToSamples(wavBytes.copyOfRange(HEADER_BYTES, wavBytes.size))
        if (samples.isEmpty()) return wavBytes
        val limit = (threshold.coerceIn(0.002f, 0.25f) * Short.MAX_VALUE).roundToInt()
        val first = samples.indexOfFirst { abs(it.toInt()) >= limit }
        val last = samples.indexOfLast { abs(it.toInt()) >= limit }
        if (first == -1 || last <= first) return wavBytes
        return samplesToWavBytes(samples.copyOfRange(first, last + 1), rate)
    }

    fun reverseWav(wavBytes: ByteArray): ByteArray {
        require(wavBytes.size > HEADER_BYTES) { "Invalid or empty WAV audio." }
        val rate = extractRate(wavBytes)
        val samples = pcmBytesToSamples(wavBytes.copyOfRange(HEADER_BYTES, wavBytes.size))
        if (samples.isEmpty()) return wavBytes
        val reversed = ShortArray(samples.size) { i -> samples[samples.size - 1 - i] }
        return samplesToWavBytes(reversed, rate)
    }
}

class LocalAudioEngine(private val context: Context) {
    private val appContext = context.applicationContext
    private var recorder: AudioRecord? = null
    private var recordThread: Thread? = null
    @Volatile
    private var recording = false
    private var pcmBuffer = ByteArrayOutputStream()
    private var player: MediaPlayer? = null

    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun startRecording(): Result<Unit> {
        if (!hasMicPermission()) {
            return Result.failure(SecurityException("Microphone permission (RECORD_AUDIO) is required."))
        }
        if (recording) return Result.success(Unit)
        return try {
            val minBuf = AudioRecord.getMinBufferSize(
                WavDsp.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)

            val ar = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                WavDsp.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
            if (ar.state != AudioRecord.STATE_INITIALIZED) {
                ar.release()
                return Result.failure(IllegalStateException("AudioRecord failed to initialize on this device."))
            }
            pcmBuffer = ByteArrayOutputStream()
            recording = true
            recorder = ar
            ar.startRecording()
            recordThread = thread(start = true, name = "nexus-wav-rec") {
                val chunk = ByteArray(minBuf)
                while (recording) {
                    val read = ar.read(chunk, 0, chunk.size)
                    if (read > 0) {
                        pcmBuffer.write(chunk, 0, read)
                    }
                }
            }
            Result.success(Unit)
        } catch (e: SecurityException) {
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun stopRecordingToWav(): Result<File> {
        if (!recording) return Result.failure(IllegalStateException("Not currently recording."))
        recording = false
        return try {
            recordThread?.join(800)
            recorder?.runCatching {
                stop()
                release()
            }
            recorder = null
            val pcm = pcmBuffer.toByteArray()
            if (pcm.isEmpty()) {
                return Result.failure(IllegalStateException("Captured audio was empty."))
            }
            val file = File(NexusDeviceBridge.getMediaDir(appContext), "nexus_rec_${System.currentTimeMillis()}.wav")
            FileOutputStream(file).use { out ->
                out.write(WavDsp.buildWavHeader(pcm.size))
                out.write(pcm)
            }
            Result.success(file)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun playFile(file: File, onComplete: () -> Unit): Result<Long> {
        stopPlayback()
        if (!file.exists()) return Result.failure(IllegalArgumentException("Audio file not found."))
        if (!NexusDeviceBridge.isSafeMediaOrCacheFile(appContext, file)) {
            return Result.failure(SecurityException("Audio path outside private media directory."))
        }
        return try {
            val mp = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                prepare()
                setOnCompletionListener { onComplete() }
                start()
            }
            player = mp
            Result.success(mp.duration.toLong().coerceAtLeast(0L))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun stopPlayback() {
        player?.runCatching {
            if (isPlaying) stop()
            release()
        }
        player = null
    }

    fun applyWavEditToNewFile(
        sourceFile: File,
        trimStartMs: Long,
        trimEndMs: Long,
        gain: Float,
        fadeInMs: Long,
        fadeOutMs: Long
    ): Result<File> = transformWavFile(sourceFile, "nexus_edit") { raw ->
        WavDsp.trimAndProcessWav(
            wavBytes = raw,
            trimStartMs = trimStartMs,
            trimEndMs = trimEndMs,
            gainMultiplier = gain,
            fadeInMs = fadeInMs,
            fadeOutMs = fadeOutMs
        )
    }

    fun applyAutoNormalizeToNewFile(sourceFile: File): Result<File> =
        transformWavFile(sourceFile, "nexus_norm") { WavDsp.normalizeWav(it) }

    fun applyTrimSilenceToNewFile(sourceFile: File): Result<File> =
        transformWavFile(sourceFile, "nexus_trim") { WavDsp.trimSilence(it) }

    fun applyReverseToNewFile(sourceFile: File): Result<File> =
        transformWavFile(sourceFile, "nexus_rev") { WavDsp.reverseWav(it) }

    private fun transformWavFile(sourceFile: File, prefix: String, transform: (ByteArray) -> ByteArray): Result<File> {
        return try {
            if (!NexusDeviceBridge.isSafeMediaOrCacheFile(appContext, sourceFile)) {
                return Result.failure(SecurityException("Audio path outside private media directory."))
            }
            val raw = sourceFile.readBytes()
            val edited = transform(raw)
            val outFile = File(NexusDeviceBridge.getMediaDir(appContext), "${prefix}_${System.currentTimeMillis()}.wav")
            outFile.writeBytes(edited)
            Result.success(outFile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun release() {
        recording = false
        recorder?.runCatching { release() }
        recorder = null
        stopPlayback()
    }
}
