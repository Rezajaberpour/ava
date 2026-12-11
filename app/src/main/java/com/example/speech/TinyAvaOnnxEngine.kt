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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.LongBuffer
import kotlin.math.abs
import kotlin.math.ln

/**
 * On-device ONNX Runtime inference engine for:
 * - mallahyari/tiny-ava v2 (tiny-ava-v2.onnx + mehdi-hf/persian-g2p-tiny g2p_encoder/decoder.onnx)
 *   supporting Parisa (voice=0), Mana (voice=2), and English Maya (voice=3) at 24 kHz mono.
 * - Backward-compatible fallback to tiny-ava-parisa.onnx (v1) if already on disk.
 */
object TinyAvaOnnxEngine {

    private const val TAG = "TinyAvaOnnx"
    const val SAMPLE_RATE_HZ = 24_000
    private const val MAX_G2P_LEN = 256
    private const val MAX_TOKENS = 512
    private const val MIN_NEURAL_SPEED = 0.75f
    private const val MAX_NEURAL_SPEED = 1.30f
    private const val PEAK_LIMIT = 0.96f

    private enum class LoadedTier { NONE, V1_PARISA, V2_BILINGUAL }

    private val sessionLock = Any()

    @Volatile
    private var ortEnv: OrtEnvironment? = null
    @Volatile
    private var ttsSession: OrtSession? = null
    @Volatile
    private var g2pEncoder: OrtSession? = null
    @Volatile
    private var g2pDecoder: OrtSession? = null
    @Volatile
    private var englishPhonemizer: EnglishPhonemizer? = null
    @Volatile
    private var cachedV1SymbolTable: Map<String, Int>? = null
    @Volatile
    private var loadedTier: LoadedTier = LoadedTier.NONE
    @Volatile
    private var cachedModelSignature: Long = -1L

    @Volatile
    private var activeTrack: AudioTrack? = null

    fun isV2ModelReady(context: Context): Boolean {
        val dir = File(context.filesDir, "persian_pack")
        val v2 = File(dir, "tiny-ava-v2.onnx")
        val enc = File(dir, "g2p_encoder.onnx")
        val dec = File(dir, "g2p_decoder.onnx")
        return v2.exists() && v2.length() > 1_000_000L &&
            enc.exists() && enc.length() > 100_000L &&
            dec.exists() && dec.length() > 100_000L
    }

    fun isV1ModelReady(context: Context): Boolean {
        val dir = File(context.filesDir, "persian_pack")
        val v1 = File(dir, "tiny-ava-parisa.onnx")
        return v1.exists() && v1.length() > 1_000_000L
    }

    fun isModelReady(context: Context): Boolean = isV2ModelReady(context) || isV1ModelReady(context)

    fun invalidateSessions() {
        synchronized(sessionLock) {
            runCatching { ttsSession?.close() }
            runCatching { g2pEncoder?.close() }
            runCatching { g2pDecoder?.close() }
            ttsSession = null
            g2pEncoder = null
            g2pDecoder = null
            englishPhonemizer = null
            cachedV1SymbolTable = null
            loadedTier = LoadedTier.NONE
            cachedModelSignature = -1L
        }
    }

    private fun ensureLoaded(context: Context): LoadedTier {
        synchronized(sessionLock) {
            val dir = File(context.filesDir, "persian_pack")
            val v2Ready = isV2ModelReady(context)
            val v1Ready = isV1ModelReady(context)
            if (!v2Ready && !v1Ready) return LoadedTier.NONE

            val sig = if (v2Ready) {
                File(dir, "tiny-ava-v2.onnx").length() + File(dir, "g2p_decoder.onnx").length()
            } else {
                File(dir, "tiny-ava-parisa.onnx").length()
            }

            if (loadedTier != LoadedTier.NONE && cachedModelSignature == sig && ttsSession != null) {
                if (!v2Ready || loadedTier == LoadedTier.V2_BILINGUAL) {
                    return loadedTier
                }
            }

            return runCatching {
                runCatching { ttsSession?.close() }
                runCatching { g2pEncoder?.close() }
                runCatching { g2pDecoder?.close() }

                val env = ortEnv ?: OrtEnvironment.getEnvironment()
                ortEnv = env
                val cores = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
                val opts = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(cores)
                    setInterOpNumThreads(1)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                }

                if (v2Ready) {
                    g2pEncoder = env.createSession(File(dir, "g2p_encoder.onnx").absolutePath, opts)
                    g2pDecoder = env.createSession(File(dir, "g2p_decoder.onnx").absolutePath, opts)
                    ttsSession = env.createSession(File(dir, "tiny-ava-v2.onnx").absolutePath, opts)
                    val lexFile = File(dir, "lexicon_en.tsv")
                    englishPhonemizer = EnglishPhonemizer.loadFromFileOrEmpty(lexFile)
                    loadedTier = LoadedTier.V2_BILINGUAL
                } else {
                    g2pEncoder = null
                    g2pDecoder = null
                    englishPhonemizer = null
                    ttsSession = env.createSession(File(dir, "tiny-ava-parisa.onnx").absolutePath, opts)
                    val jsonFile = File(dir, "tiny-ava-parisa.json")
                    val jsonRaw = if (jsonFile.exists()) jsonFile.readText() else null
                    cachedV1SymbolTable = PersianG2pTokenizer.loadSymbolTable(jsonRaw)
                    loadedTier = LoadedTier.V1_PARISA
                }
                cachedModelSignature = sig
                loadedTier
            }.onFailure { e ->
                Log.e(TAG, "Failed loading tiny-ava ONNX session", e)
                loadedTier = LoadedTier.NONE
            }.getOrDefault(LoadedTier.NONE)
        }
    }

    /**
     * Synthesizes Persian (Parisa id=0, Mana id=2) or English (Maya id=3 on v2) into 24 kHz mono 16-bit PCM.
     * Returns null when the model cannot synthesize the segment so callers can fall back seamlessly.
     */
    fun synthesizePcm16(
        context: Context,
        persianText: String,
        speechRate: Float = 1.0f,
        speechPitch: Float = 1.0f,
        persona: AvaVoicePersona = AvaVoicePersona.PARISA,
        isEnglish: Boolean = false,
    ): ByteArray? {
        val tier = ensureLoaded(context)
        if (tier == LoadedTier.NONE) return null
        if (isEnglish && tier != LoadedTier.V2_BILINGUAL) return null

        val effectiveRate = (speechRate * persona.rateMultiplier).coerceIn(0.6f, 2.8f)
        val neuralSpeed = effectiveRate.coerceIn(MIN_NEURAL_SPEED, MAX_NEURAL_SPEED)
        val sonicFactor = effectiveRate / neuralSpeed
        val pitchMultiplier = (speechPitch * persona.pitchMultiplier).coerceIn(0.6f, 1.5f)
        val pitchShift = (12.0 * ln(pitchMultiplier.toDouble()) / ln(2.0)).toFloat().coerceIn(-6f, 6f) * 0.058f
        val pitchRange = 1.05f

        val wave: FloatArray = try {
            when (tier) {
                LoadedTier.V2_BILINGUAL -> {
                    if (isEnglish) {
                        val tok = englishPhonemizer?.phonemize(persianText) ?: return null
                        if (tok.tokenIds.size > MAX_TOKENS) return null
                        synchronized(sessionLock) {
                            runTinyAva6InputSession(
                                env = ortEnv!!,
                                session = ttsSession!!,
                                tokenIds = tok.tokenIds,
                                stressIds = tok.stressIds,
                                voiceId = 3L, // Maya English
                                speed = neuralSpeed,
                                pitchShift = pitchShift,
                                pitchRange = pitchRange,
                            )
                        }
                    } else {
                        synthesizePersianV2(
                            text = persianText,
                            voiceId = if (persona == AvaVoicePersona.MANA) 2L else 0L,
                            neuralSpeed = neuralSpeed,
                            pitchShift = pitchShift,
                            pitchRange = pitchRange,
                        ) ?: return null
                    }
                }
                LoadedTier.V1_PARISA -> {
                    val symbolTable = cachedV1SymbolTable ?: PersianG2pTokenizer.loadSymbolTable(null)
                    val encoded = PersianG2pTokenizer.encodePersianText(persianText, symbolTable)
                    if (encoded.phonemeIds.isEmpty() || encoded.phonemeIds.size > MAX_TOKENS) return null
                    synchronized(sessionLock) {
                        runTinyAva6InputSession(
                            env = ortEnv!!,
                            session = ttsSession!!,
                            tokenIds = encoded.phonemeIds,
                            stressIds = encoded.stressEzafeIds,
                            voiceId = 0L,
                            speed = neuralSpeed,
                            pitchShift = pitchShift,
                            pitchRange = pitchRange,
                        )
                    }
                }
                LoadedTier.NONE -> return null
            }
        } catch (e: Exception) {
            Log.w(TAG, "tiny-ava ONNX inference failed, falling back to device TTS", e)
            return null
        }

        if (wave.isEmpty()) return null
        val stretched = if (abs(sonicFactor - 1.0f) >= 0.02f) {
            SonicTimeStretch.changeSpeed(wave, SAMPLE_RATE_HZ, sonicFactor)
        } else {
            wave
        }
        val pcm = floatsToPcm16(stretched)
        if (!hasAudibleAudio(pcm)) {
            Log.w(TAG, "tiny-ava ONNX returned silent buffer (${pcm.size} bytes)")
            return null
        }
        return pcm
    }

    private fun synthesizePersianV2(
        text: String,
        voiceId: Long,
        neuralSpeed: Float,
        pitchShift: Float,
        pitchRange: Float,
    ): FloatArray? {
        val singleCharRepr1 = PersianKeyboardPhonemes.lookupSingleCharRepr1(text)
        if (singleCharRepr1 != null) {
            val words = PersianPhonemeMapper.repr1ToWords(singleCharRepr1)
            val tokenized = PersianPhonemeMapper.buildTokenSequence(listOf(false to words)) ?: return null
            return synchronized(sessionLock) {
                runTinyAva6InputSession(
                    env = ortEnv!!,
                    session = ttsSession!!,
                    tokenIds = tokenized.tokenIds,
                    stressIds = tokenized.stressIds,
                    voiceId = voiceId,
                    speed = neuralSpeed,
                    pitchShift = pitchShift,
                    pitchRange = pitchRange,
                )
            }
        }

        val cleaned = text.trim()
        if (cleaned.isEmpty()) return null
        val withMark = if (cleaned.last() in ".!؟?…،,;؛:") cleaned else "$cleaned."
        val punctChunks = PersianPhonemeMapper.splitPunctChunks(withMark)
        val assembled = mutableListOf<Pair<Boolean, Any>>()

        synchronized(sessionLock) {
            for ((isPunct, piece) in punctChunks) {
                if (isPunct) {
                    assembled.add(true to piece)
                } else {
                    val repr1 = runG2pClauseLocked(piece)
                    assembled.add(false to PersianPhonemeMapper.repr1ToWords(repr1))
                }
            }
        }

        val tokenized = PersianPhonemeMapper.buildTokenSequence(assembled) ?: return null
        if (tokenized.tokenIds.size > MAX_TOKENS) return null

        return synchronized(sessionLock) {
            runTinyAva6InputSession(
                env = ortEnv!!,
                session = ttsSession!!,
                tokenIds = tokenized.tokenIds,
                stressIds = tokenized.stressIds,
                voiceId = voiceId,
                speed = neuralSpeed,
                pitchShift = pitchShift,
                pitchRange = pitchRange,
            )
        }
    }

    private fun runG2pClauseLocked(clause: String): String {
        val env = ortEnv!!
        val enc = g2pEncoder!!
        val dec = g2pDecoder!!
        val inIds = PersianPhonemeMapper.byt5Encode(clause)
        val srcLen = inIds.size.toLong()
        val attn = LongArray(inIds.size) { 1L }

        val inTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(inIds), longArrayOf(1L, srcLen))
        val attnTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(attn), longArrayOf(1L, srcLen))
        val encOut = try {
            enc.run(mapOf("input_ids" to inTensor, "attention_mask" to attnTensor))
        } finally {
            inTensor.close()
        }

        val encHidden = encOut.get("encoder_hidden_states").get() as OnnxTensor
        val decIds = ArrayList<Int>(96).apply { add(0) }
        try {
            for (step in 0 until MAX_G2P_LEN) {
                val dArr = LongArray(decIds.size) { decIds[it].toLong() }
                val dTensor = OnnxTensor.createTensor(
                    env,
                    LongBuffer.wrap(dArr),
                    longArrayOf(1L, dArr.size.toLong()),
                )
                val nextId = try {
                    dec.run(
                        mapOf(
                            "decoder_input_ids" to dTensor,
                            "encoder_hidden_states" to encHidden,
                            "encoder_attention_mask" to attnTensor,
                        )
                    ).use { decOut ->
                        val logitsTensor = decOut.get("logits").get() as OnnxTensor
                        val vocab = logitsTensor.info.shape[2].toInt()
                        val fb = logitsTensor.floatBuffer
                        val offset = (decIds.size - 1) * vocab
                        var bestIdx = 0
                        var bestVal = Float.NEGATIVE_INFINITY
                        for (v in 0 until vocab) {
                            val value = fb.get(offset + v)
                            if (value > bestVal) {
                                bestVal = value
                                bestIdx = v
                            }
                        }
                        bestIdx
                    }
                } finally {
                    dTensor.close()
                }
                if (nextId == 1) break
                decIds.add(nextId)
            }
        } finally {
            encOut.close()
            attnTensor.close()
        }
        return PersianPhonemeMapper.byt5Decode(decIds.subList(1, decIds.size))
    }

    private fun runTinyAva6InputSession(
        env: OrtEnvironment,
        session: OrtSession,
        tokenIds: LongArray,
        stressIds: LongArray,
        voiceId: Long,
        speed: Float,
        pitchShift: Float,
        pitchRange: Float,
    ): FloatArray {
        val created = mutableListOf<OnnxTensor>()
        val inputs = linkedMapOf<String, OnnxTensor>()
        val n = tokenIds.size.toLong()

        return try {
            for ((name, nodeInfo) in session.inputInfo) {
                val info = nodeInfo.info as? TensorInfo ?: continue
                val lower = name.lowercase()
                val tensor = when {
                    lower == "tokens" || lower.contains("token") || lower.contains("phoneme") -> {
                        val shape = if (info.shape.size >= 3) longArrayOf(1L, n, 1L) else longArrayOf(1L, n)
                        createIntOrLongTensor(env, info, tokenIds, shape)
                    }
                    lower.contains("stress") || lower.contains("ezafe") || lower.contains("tone") -> {
                        createIntOrLongTensor(env, info, stressIds, longArrayOf(1L, n))
                    }
                    lower == "voice" || lower.contains("sid") || lower.contains("speaker") -> {
                        createIntOrLongTensor(env, info, longArrayOf(voiceId), longArrayOf(1L))
                    }
                    lower == "speed" -> {
                        OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(speed)), longArrayOf(1L))
                    }
                    lower == "pitch_shift" || lower.contains("pitch_shift") -> {
                        OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(pitchShift)), longArrayOf(1L))
                    }
                    lower == "pitch_range" || lower.contains("pitch_range") -> {
                        OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(pitchRange)), longArrayOf(1L))
                    }
                    lower.contains("length") -> {
                        createIntOrLongTensor(env, info, longArrayOf(n), longArrayOf(1L))
                    }
                    lower.contains("scale") -> {
                        OnnxTensor.createTensor(
                            env,
                            FloatBuffer.wrap(floatArrayOf(0.667f, (1.0f / speed).coerceIn(0.45f, 2.0f), 0.8f)),
                            longArrayOf(3L),
                        )
                    }
                    else -> {
                        val shape = if (info.shape.size >= 3) longArrayOf(1L, n, 1L) else longArrayOf(1L, n)
                        createIntOrLongTensor(env, info, tokenIds, shape)
                    }
                }
                created.add(tensor)
                inputs[name] = tensor
            }

            session.run(inputs).use { out ->
                val audioObj = out.get("audio")?.let { opt ->
                    if (opt.isPresent) opt.get() else null
                } ?: out.firstOrNull()?.value

                if (audioObj is OnnxTensor) {
                    val fb = audioObj.floatBuffer
                    FloatArray(fb.remaining()).also { fb.get(it) }
                } else {
                    flattenToFloatArray(audioObj) ?: FloatArray(0)
                }
            }
        } finally {
            created.forEach { runCatching { it.close() } }
        }
    }

    fun hasAudibleAudio(pcm16Bytes: ByteArray): Boolean {
        if (pcm16Bytes.size < 800) return false
        var peak = 0
        var sumSq = 0.0
        var count = 0
        var i = 0
        while (i + 1 < pcm16Bytes.size) {
            val lo = pcm16Bytes[i].toInt() and 0xFF
            val hi = pcm16Bytes[i + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort().toInt()
            val a = abs(sample)
            if (a > peak) peak = a
            sumSq += sample.toDouble() * sample.toDouble()
            count++
            i += 2
        }
        if (count == 0) return false
        val rms = kotlin.math.sqrt(sumSq / count) / 32768.0
        return peak >= 180 && rms >= 0.002
    }

    fun playPcmBlocking(pcm16Bytes: ByteArray): Boolean {
        if (!hasAudibleAudio(pcm16Bytes)) return false
        stopPlayback()
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4096)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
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
            val totalFrames = offset / 2
            val expectedDurationMs = (totalFrames * 1000L) / SAMPLE_RATE_HZ
            val deadline = System.currentTimeMillis() + expectedDurationMs + 450L
            while (activeTrack === track &&
                System.currentTimeMillis() < deadline &&
                runCatching { track.playbackHeadPosition }.getOrDefault(totalFrames) < totalFrames
            ) {
                Thread.sleep(25L)
            }
            offset > 0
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
        val gain = if (maxAmp > PEAK_LIMIT) PEAK_LIMIT / maxAmp else 1.0f
        val buf = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) {
            val clamped = (s * gain).coerceIn(-1f, 1f)
            buf.putShort((clamped * 32767f).toInt().toShort())
        }
        return buf.array()
    }
}
