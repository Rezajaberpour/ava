package com.example.ai

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Lightweight 16kHz 16-bit mono PCM audio recorder and WAV packager for
 * Utterfinch-style voice dictation and Overline live caption windows.
 */
class PcmAudioRecorder {

    private var audioRecord: AudioRecord? = null
    private var captureJob: Job? = null
    private val pcmBuffer = ByteArrayOutputStream()

    @Volatile
    var isRecording: Boolean = false
        private set

    @SuppressLint("MissingPermission")
    fun startMicrophoneCapture(
        scope: CoroutineScope,
        onAmplitude: (Float) -> Unit = {},
        onError: (Throwable) -> Unit = {},
    ) {
        stopInternal(discard = true)
        synchronized(pcmBuffer) { pcmBuffer.reset() }

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4096)

        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2,
            )
        } catch (e: Exception) {
            onError(e)
            return
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            onError(IllegalStateException("دسترسی به میکروفون آماده نشد."))
            return
        }

        audioRecord = record
        isRecording = true
        runCatching { record.startRecording() }.onFailure { e ->
            isRecording = false
            record.release()
            audioRecord = null
            onError(e)
            return
        }

        captureJob = scope.launch(Dispatchers.IO) {
            val chunk = ByteArray(2048)
            while (isActive && isRecording) {
                val read = record.read(chunk, 0, chunk.size)
                if (read > 0) {
                    synchronized(pcmBuffer) {
                        pcmBuffer.write(chunk, 0, read)
                    }
                    onAmplitude(computeNormalizedRms(chunk, read))
                }
            }
        }
    }

    fun stopAndBuildWav(): ByteArray {
        val pcmBytes = stopInternal(discard = false)
        if (pcmBytes.isEmpty()) return ByteArray(0)
        return encodePcmToWav(pcmBytes, SAMPLE_RATE_HZ)
    }

    private fun stopInternal(discard: Boolean): ByteArray {
        isRecording = false
        captureJob?.cancel()
        captureJob = null
        val record = audioRecord
        audioRecord = null
        if (record != null) {
            runCatching { record.stop() }
            runCatching { record.release() }
        }
        return synchronized(pcmBuffer) {
            val out = if (discard) ByteArray(0) else pcmBuffer.toByteArray()
            pcmBuffer.reset()
            out
        }
    }

    companion object {
        const val SAMPLE_RATE_HZ = 16000

        /**
         * Captures a short window of playing browser/media audio using MediaProjection (API 29+),
         * returning WAV bytes plus whether non-silent audio was detected.
         */
        @RequiresApi(Build.VERSION_CODES.Q)
        @SuppressLint("MissingPermission")
        fun capturePlaybackWindowWav(
            projection: MediaProjection,
            durationMillis: Long = 3400L,
        ): Pair<ByteArray, Boolean> {
            val config = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE_HZ)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()

            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(4096)

            val record = AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(minBuf * 2)
                .setAudioPlaybackCaptureConfig(config)
                .build()

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                return ByteArray(0) to false
            }

            val out = ByteArrayOutputStream()
            var peakAmplitude = 0f
            try {
                record.startRecording()
                val buf = ByteArray(2048)
                val endAt = System.currentTimeMillis() + durationMillis
                while (System.currentTimeMillis() < endAt) {
                    val read = record.read(buf, 0, buf.size)
                    if (read > 0) {
                        out.write(buf, 0, read)
                        val rms = computeNormalizedRms(buf, read)
                        if (rms > peakAmplitude) peakAmplitude = rms
                    }
                }
            } finally {
                runCatching { record.stop() }
                runCatching { record.release() }
            }

            val pcm = out.toByteArray()
            val hasSpeech = peakAmplitude > 0.003f
            return if (pcm.isEmpty()) ByteArray(0) to false else encodePcmToWav(pcm, SAMPLE_RATE_HZ) to hasSpeech
        }

        fun computeNormalizedRms(pcm: ByteArray, length: Int): Float {
            if (length < 2) return 0f
            var sumSq = 0.0
            var samples = 0
            var i = 0
            while (i + 1 < length) {
                val lo = pcm[i].toInt() and 0xFF
                val hi = pcm[i + 1].toInt()
                val sample = ((hi shl 8) or lo).toShort().toDouble()
                sumSq += sample * sample
                samples++
                i += 2
            }
            if (samples == 0) return 0f
            val rms = sqrt(sumSq / samples) / 32768.0
            return (rms * 4.5).toFloat().coerceIn(0f, 1f)
        }

        fun encodePcmToWav(pcmBytes: ByteArray, sampleRate: Int = SAMPLE_RATE_HZ): ByteArray {
            val totalAudioLen = pcmBytes.size
            val totalDataLen = totalAudioLen + 36
            val byteRate = sampleRate * 2 // 16-bit mono

            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(Charsets.US_ASCII))
                putInt(totalDataLen)
                put("WAVE".toByteArray(Charsets.US_ASCII))
                put("fmt ".toByteArray(Charsets.US_ASCII))
                putInt(16) // PCM chunk size
                putShort(1.toShort()) // PCM format
                putShort(1.toShort()) // mono
                putInt(sampleRate)
                putInt(byteRate)
                putShort(2.toShort()) // block align
                putShort(16.toShort()) // bits per sample
                put("data".toByteArray(Charsets.US_ASCII))
                putInt(totalAudioLen)
            }.array()

            return ByteArray(header.size + pcmBytes.size).also { wav ->
                System.arraycopy(header, 0, wav, 0, header.size)
                System.arraycopy(pcmBytes, 0, wav, header.size, pcmBytes.size)
            }
        }
    }
}
