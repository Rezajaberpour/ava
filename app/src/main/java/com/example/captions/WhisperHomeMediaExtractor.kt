package com.example.captions

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import com.example.ai.AvaMultilingualAiEngine
import com.example.ai.PcmAudioRecorder
import com.example.data.AvaLanguage
import com.example.data.CaptionSourceLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * WhisperHome-style local video/audio track extractor & timed SRT subtitle generator.
 * Uses Android's built-in MediaExtractor + MediaCodec to extract PCM audio chunks with
 * VAD segmentation directly from device video/audio files, then generates timed subtitles.
 */
object WhisperHomeMediaExtractor {

    private const val TAG = "WhisperHomeMedia"
    private const val TARGET_SAMPLE_RATE = 16000
    private const val MAX_CHUNK_MS = 10_000L
    private const val MIN_CHUNK_MS = 1_400L

    data class AudioWindow(
        val startMs: Long,
        val endMs: Long,
        val wavBytes: ByteArray,
    )

    suspend fun transcribeMediaFileToSubtitles(
        context: Context,
        mediaUri: Uri,
        sourceLanguage: CaptionSourceLanguage,
        targetLanguage: AvaLanguage,
        onProgress: (stepText: String, cuesSoFar: List<SubtitleCue>) -> Unit,
    ): Result<List<SubtitleCue>> = withContext(Dispatchers.IO) {
        try {
            onProgress("در حال استخراج صدای فیلم/فایل صوتی...", emptyList())
            val windows = extractSpeechWindows(context, mediaUri)
            if (windows.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("تراک صوتی قابل تشخیص در این فایل پیدا نشد.")
                )
            }

            val cues = mutableListOf<SubtitleCue>()
            windows.forEachIndexed { idx, win ->
                onProgress(
                    "در حال تولید زیرنویس بخش ${idx + 1} از ${windows.size}...",
                    cues.toList(),
                )
                val res = AvaMultilingualAiEngine.generateLiveCaptionAndTranslation(
                    audioWavBytes = win.wavBytes,
                    videoFrameBitmap = null,
                    sourceLanguage = sourceLanguage,
                    targetLanguage = targetLanguage,
                )
                res.fold(
                    onSuccess = { item ->
                        if (item != null && (item.originalText.isNotBlank() || item.translatedText.isNotBlank())) {
                            cues.add(
                                SubtitleCue(
                                    index = cues.size + 1,
                                    startMs = win.startMs,
                                    endMs = win.endMs,
                                    text = item.originalText.ifBlank { item.translatedText },
                                    translatedText = item.translatedText.ifBlank { item.originalText },
                                )
                            )
                            onProgress(
                                "بخش ${idx + 1} از ${windows.size} زیرنویس شد (${cues.size} خط)",
                                cues.toList(),
                            )
                        }
                    },
                    onFailure = { err ->
                        Log.w(TAG, "Chunk ${idx + 1} transcription failed", err)
                        if (cues.isEmpty()) {
                            return@withContext Result.failure(
                                IllegalStateException(AvaMultilingualAiEngine.toFriendlyPersianError(err))
                            )
                        }
                        return@withContext Result.success(cues.toList())
                    }
                )
            }

            if (cues.isEmpty()) {
                Result.failure(IllegalStateException("گفتاری در صدای فایل شناسایی نشد."))
            } else {
                Result.success(cues.toList())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "WhisperHome media extraction failed", e)
            Result.failure(
                IllegalStateException("خواندن فایل ویدیویی یا صوتی با خطا مواجه شد: ${e.localizedMessage ?: "فرمت پشتیبانی نشد"}")
            )
        }
    }

    private fun extractSpeechWindows(context: Context, uri: Uri): List<AudioWindow> {
        val extractor = MediaExtractor()
        extractor.setDataSource(context, uri, null)

        var audioTrackIndex = -1
        var audioFormat: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val fmt = extractor.getTrackFormat(i)
            val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith("audio/")) {
                audioTrackIndex = i
                audioFormat = fmt
                break
            }
        }
        if (audioTrackIndex == -1 || audioFormat == null) {
            extractor.release()
            return emptyList()
        }

        extractor.selectTrack(audioTrackIndex)
        val mime = audioFormat.getString(MediaFormat.KEY_MIME)!!
        val srcSampleRate = audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val srcChannels = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
            audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
        } else {
            1
        }

        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(audioFormat, null, null, 0)
        codec.start()

        val windows = mutableListOf<AudioWindow>()
        val currentPcm = ByteArrayOutputStream()
        var currentStartMs = 0L
        var chunkStartSet = false
        var lastPtsMs = 0L

        val bufferInfo = MediaCodec.BufferInfo()
        var sawInputEos = false
        var sawOutputEos = false
        val maxAnalyzeDurationMs = 8 * 60 * 1000L // Cap at first 8 minutes per run to keep memory & time fast

        try {
            while (!sawOutputEos && windows.size < 40) {
                if (!sawInputEos) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0 || extractor.sampleTime / 1000L > maxAnalyzeDurationMs) {
                            codec.queueInputBuffer(
                                inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            sawInputEos = true
                        } else {
                            codec.queueInputBuffer(
                                inIdx, 0, sampleSize, extractor.sampleTime, 0
                            )
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && bufferInfo.size > 0) {
                        val ptsMs = (bufferInfo.presentationTimeUs / 1000L).coerceAtLeast(0L)
                        lastPtsMs = ptsMs

                        outBuf.position(bufferInfo.offset)
                        outBuf.limit(bufferInfo.offset + bufferInfo.size)
                        val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        val rawShorts = ShortArray(shortBuf.remaining())
                        shortBuf.get(rawShorts)

                        val mono16kBytes = downsampleTo16kMonoBytes(rawShorts, srcChannels, srcSampleRate)
                        if (mono16kBytes.isNotEmpty()) {
                            val rms = computeRms(mono16kBytes)
                            if (!chunkStartSet && rms > 0.008f) {
                                currentStartMs = ptsMs
                                chunkStartSet = true
                            }
                            if (chunkStartSet) {
                                currentPcm.write(mono16kBytes)
                                val elapsed = ptsMs - currentStartMs
                                val shouldFlush = elapsed >= MAX_CHUNK_MS ||
                                    (elapsed >= MIN_CHUNK_MS && rms < 0.004f)
                                if (shouldFlush) {
                                    val bytes = currentPcm.toByteArray()
                                    if (bytes.size > 3200) {
                                        windows.add(
                                            AudioWindow(
                                                startMs = currentStartMs,
                                                endMs = (ptsMs).coerceAtLeast(currentStartMs + 1000L),
                                                wavBytes = PcmAudioRecorder.encodePcmToWav(bytes, TARGET_SAMPLE_RATE),
                                            )
                                        )
                                    }
                                    currentPcm.reset()
                                    chunkStartSet = false
                                }
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        sawOutputEos = true
                    }
                }
            }

            if (chunkStartSet && currentPcm.size() > 3200) {
                windows.add(
                    AudioWindow(
                        startMs = currentStartMs,
                        endMs = (lastPtsMs).coerceAtLeast(currentStartMs + 1500L),
                        wavBytes = PcmAudioRecorder.encodePcmToWav(currentPcm.toByteArray(), TARGET_SAMPLE_RATE),
                    )
                )
            }
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            runCatching { extractor.release() }
        }
        return windows
    }

    private fun downsampleTo16kMonoBytes(
        interleaved: ShortArray,
        channels: Int,
        srcRate: Int,
    ): ByteArray {
        val frameCount = interleaved.size / channels
        if (frameCount <= 0 || srcRate <= 0) return ByteArray(0)
        val step = srcRate.toDouble() / TARGET_SAMPLE_RATE.toDouble()
        val outFrames = ((frameCount / step).toInt()).coerceAtLeast(1)
        val out = ByteArray(outFrames * 2)

        for (i in 0 until outFrames) {
            val srcFrame = (i * step).toInt().coerceIn(0, frameCount - 1)
            val base = srcFrame * channels
            var sum = 0
            for (c in 0 until channels) {
                sum += interleaved[base + c].toInt()
            }
            val mono = (sum / channels).toShort().toInt()
            out[i * 2] = (mono and 0xFF).toByte()
            out[i * 2 + 1] = ((mono ushr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun computeRms(pcm: ByteArray): Float {
        if (pcm.size < 2) return 0f
        var sumSq = 0.0
        var count = 0
        var i = 0
        while (i + 1 < pcm.size) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val s = ((hi shl 8) or lo).toShort().toDouble()
            sumSq += s * s
            count++
            i += 2
        }
        if (count == 0) return 0f
        return (sqrt(sumSq / count) / 32768.0).toFloat()
    }
}
