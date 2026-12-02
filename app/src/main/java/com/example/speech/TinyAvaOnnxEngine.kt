package com.example.speech

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.example.data.AvaVoicePersona
import java.io.File
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.LongBuffer
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * On-device ONNX Runtime inference engine for mallahyari/tiny-ava (tiny-ava-parisa.onnx, 24 kHz mono).
 * Dynamically adapts to input/output tensor metadata inside tiny-ava-parisa.onnx and falls back
 * gracefully to null when the ONNX pack has not been downloaded yet.
 */
object TinyAvaOnnxEngine {

    private const val TAG = "TinyAvaOnnx"
    const val SAMPLE_RATE_HZ = 24000

    @Volatile
    private var ortEnv: OrtEnvironment? = null
    @Volatile
    private var ortSession: OrtSession? = null
    @Volatile
    private var cachedSymbolTable: Map<String, Int>? = null
    @Volatile
    private var cachedOnnxLength: Long = -1L

    @Volatile
    private var activeTrack: AudioTrack? = null

    fun isModelReady(context: Context): Boolean {
        val packDir = File(context.filesDir, "persian_pack")
        val onnxFile = File(packDir, "tiny-ava-parisa.onnx")
        return onnxFile.exists() && onnxFile.length() > 100_000L
    }

    @Synchronized
    private fun ensureSession(context: Context): Pair<OrtEnvironment, OrtSession>? {
        val packDir = File(context.filesDir, "persian_pack")
        val onnxFile = File(packDir, "tiny-ava-parisa.onnx")
        val jsonFile = File(packDir, "tiny-ava-parisa.json")
        if (!onnxFile.exists() || onnxFile.length() < 100_000L) return null

        val len = onnxFile.length()
        val existingEnv = ortEnv
        val existingSession = ortSession
        if (existingEnv != null && existingSession != null && cachedOnnxLength == len) {
            return existingEnv to existingSession
        }

        return runCatching {
            existingSession?.close()
            val env = existingEnv ?: OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(2)
            }
            val session = env.createSession(onnxFile.absolutePath, opts)
            val jsonRaw = if (jsonFile.exists()) jsonFile.readText() else null
            cachedSymbolTable = PersianG2pTokenizer.loadSymbolTable(jsonRaw)
            ortEnv = env
            ortSession = session
            cachedOnnxLength = len
            env to session
        }.onFailure { e ->
            Log.e(TAG, "Failed initializing tiny-ava ONNX session", e)
        }.getOrNull()
    }

    /**
     * Synthesizes raw Persian text into 24 kHz mono 16-bit PCM bytes using tiny-ava-parisa.onnx.
     * Returns null if ONNX model is missing or inference cannot execute.
     */
    fun synthesizePcm16(
        context: Context,
        persianText: String,
        speechRate: Float = 1.0f,
        persona: AvaVoicePersona = AvaVoicePersona.PARISA,
    ): ByteArray? {
        val (env, session) = ensureSession(context) ?: return null
        val symbolTable = cachedSymbolTable ?: PersianG2pTokenizer.loadSymbolTable(null)
        val encoded = PersianG2pTokenizer.encodePersianText(persianText, symbolTable)
        if (encoded.phonemeIds.isEmpty()) return null

        val createdTensors = mutableListOf<OnnxTensor>()
        return try {
            val inputs = linkedMapOf<String, OnnxTensor>()
            val tokenLen = encoded.phonemeIds.size
            val effectiveRate = (speechRate * persona.rateMultiplier).coerceIn(0.5f, 2.5f)
            val lengthScale = (1.0f / effectiveRate).coerceIn(0.45f, 2.0f)

            for ((name, nodeInfo) in session.inputInfo) {
                val tensorInfo = nodeInfo.info as? TensorInfo ?: continue
                val lower = name.lowercase()
                val tensor = when {
                    lower.contains("length") -> {
                        createIntOrLongTensor(env, tensorInfo, longArrayOf(tokenLen.toLong()), longArrayOf(1))
                    }
                    lower.contains("stress") || lower.contains("ezafe") || lower.contains("tone") -> {
                        createIntOrLongTensor(env, tensorInfo, encoded.stressEzafeIds, longArrayOf(1, tokenLen.toLong()))
                    }
                    lower.contains("scale") -> {
                        OnnxTensor.createTensor(
                            env,
                            FloatBuffer.wrap(floatArrayOf(0.667f, lengthScale, 0.8f)),
                            longArrayOf(3),
                        )
                    }
                    lower.contains("sid") || lower.contains("speaker") -> {
                        createIntOrLongTensor(env, tensorInfo, longArrayOf(0L), longArrayOf(1))
                    }
                    else -> {
                        val shape = if (tensorInfo.shape.size >= 3) {
                            longArrayOf(1, tokenLen.toLong(), 1)
                        } else {
                            longArrayOf(1, tokenLen.toLong())
                        }
                        createIntOrLongTensor(env, tensorInfo, encoded.phonemeIds, shape)
                    }
                }
                createdTensors.add(tensor)
                inputs[name] = tensor
            }

            session.run(inputs).use { results ->
                val audioValue = results.firstOrNull()?.value ?: return null
                val floats = flattenToFloatArray(audioValue) ?: return null
                if (floats.isEmpty()) return null
                floatsToPcm16(floats)
            }
        } catch (e: Exception) {
            Log.w(TAG, "tiny-ava ONNX inference fallback triggered", e)
            null
        } finally {
            createdTensors.forEach { runCatching { it.close() } }
        }
    }

    fun playPcmBlocking(pcm16Bytes: ByteArray): Boolean {
        if (pcm16Bytes.isEmpty()) return false
        stopPlayback()
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4096)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE_HZ)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        activeTrack = track
        return try {
            track.play()
            var offset = 0
            while (offset < pcm16Bytes.size && activeTrack === track) {
                val chunk = minOf(4096, pcm16Bytes.size - offset)
                val written = track.write(pcm16Bytes, offset, chunk)
                if (written <= 0) break
                offset += written
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "AudioTrack playback failed", e)
            false
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
            if (activeTrack === track) {
                activeTrack = null
            }
        }
    }

    fun stopPlayback() {
        val t = activeTrack
        activeTrack = null
        if (t != null) {
            runCatching { t.pause() }
            runCatching { t.flush() }
            runCatching { t.stop() }
            runCatching { t.release() }
        }
    }

    private fun createIntOrLongTensor(
        env: OrtEnvironment,
        info: TensorInfo,
        values: LongArray,
        shape: LongArray,
    ): OnnxTensor {
        return if (info.type == OnnxJavaType.INT32) {
            val ints = IntArray(values.size) { values[it].toInt() }
            OnnxTensor.createTensor(env, IntBuffer.wrap(ints), shape)
        } else {
            OnnxTensor.createTensor(env, LongBuffer.wrap(values), shape)
        }
    }

    private fun flattenToFloatArray(value: Any?): FloatArray? {
        return when (value) {
            is FloatArray -> value
            is Array<*> -> {
                val collected = mutableListOf<Float>()
                fun walk(node: Any?) {
                    when (node) {
                        is FloatArray -> node.forEach { collected.add(it) }
                        is Array<*> -> node.forEach { walk(it) }
                    }
                }
                walk(value)
                collected.toFloatArray()
            }
            else -> null
        }
    }

    private fun floatsToPcm16(samples: FloatArray): ByteArray {
        var maxAmp = 0.0001f
        for (s in samples) {
            val a = abs(s)
            if (a > maxAmp) maxAmp = a
        }
        val gain = if (maxAmp > 0.95f) 0.95f / maxAmp else 1.0f
        val out = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val clamped = (samples[i] * gain).coerceIn(-1f, 1f)
            val pcm = (clamped * 32767f).roundToInt().toShort().toInt()
            out[i * 2] = (pcm and 0xFF).toByte()
            out[i * 2 + 1] = ((pcm ushr 8) and 0xFF).toByte()
        }
        return out
    }
}
