package com.example.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.data.AvaLanguage
import com.example.data.CaptionSourceLanguage
import com.example.data.OverlineCaptionItem
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

class QuotaExhaustedException(message: String) : IllegalStateException(message)

/**
 * Multilingual Speech-to-Text & Real-Time Caption/Translation engine powered by Firebase AI Logic.
 * Automatically falls back across Gemini 3.x models (gemini-3.5-flash-lite / gemini-3.8-flash)
 * and maps quota/rate-limit errors cleanly so Android's built-in SpeechRecognizer can take over
 * seamlessly for Persian (fa-IR) and English (en-US).
 */
object AvaMultilingualAiEngine {

    private const val TAG = "AvaMultilingualAi"
    private const val MODEL_FLASH = "gemini-3.8-flash"
    private const val MODEL_FLASH_LITE = "gemini-3.5-flash-lite"
    private const val QUOTA_COOLDOWN_MS = 10 * 60 * 1000L

    private val modelCooldownUntil = ConcurrentHashMap<String, Long>()

    private val transcriptionFlashModel by lazy {
        Firebase.ai.generativeModel(MODEL_FLASH)
    }

    private val transcriptionLiteModel by lazy {
        Firebase.ai.generativeModel(MODEL_FLASH_LITE)
    }

    private val captionSchema = Schema.obj(
        properties = mapOf(
            "originalText" to Schema.string(
                description = "Exact spoken or visible caption text in its original language, or empty string if silent/none."
            ),
            "detectedLanguage" to Schema.string(
                description = "Detected language name such as English, Persian, Arabic, Spanish, or Unknown."
            ),
            "translatedText" to Schema.string(
                description = "Natural, fluent translation into the requested target language, keeping technical English brand names clean when appropriate."
            ),
        )
    )

    private val overlineLiteModel by lazy {
        Firebase.ai.generativeModel(
            modelName = MODEL_FLASH_LITE,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = captionSchema
            },
        )
    }

    private val overlineFlashModel by lazy {
        Firebase.ai.generativeModel(
            modelName = MODEL_FLASH,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = captionSchema
            },
        )
    }

    fun isCloudQuotaExhausted(): Boolean {
        val now = System.currentTimeMillis()
        val flashBlocked = (modelCooldownUntil[MODEL_FLASH] ?: 0L) > now
        val liteBlocked = (modelCooldownUntil[MODEL_FLASH_LITE] ?: 0L) > now
        return flashBlocked && liteBlocked
    }

    private fun availableModels(preferLite: Boolean): List<String> {
        val now = System.currentTimeMillis()
        val ordered = if (preferLite) {
            listOf(MODEL_FLASH_LITE, MODEL_FLASH)
        } else {
            listOf(MODEL_FLASH, MODEL_FLASH_LITE)
        }
        return ordered.filter { (modelCooldownUntil[it] ?: 0L) <= now }
    }

    fun transcribeVoiceStream(
        wavBytes: ByteArray,
        primaryLanguage: AvaLanguage,
        keepEnglishWordsInEnglish: Boolean,
    ): Flow<Result<String>> = flow {
        if (wavBytes.size <= 44) {
            emit(Result.failure(IllegalArgumentException("صدایی ضبط نشد. لطفاً دکمه را نگه دارید و صحبت کنید.")))
            return@flow
        }

        val candidates = availableModels(preferLite = false)
        if (candidates.isEmpty()) {
            emit(Result.failure(QuotaExhaustedException(QUOTA_MSG_FA)))
            return@flow
        }

        val promptText = buildDictationPrompt(primaryLanguage, keepEnglishWordsInEnglish)
        var lastError: Throwable? = null

        for (modelId in candidates) {
            val model = if (modelId == MODEL_FLASH_LITE) transcriptionLiteModel else transcriptionFlashModel
            val accumulated = StringBuilder()
            try {
                withTimeout(45_000L) {
                    model.generateContentStream(
                        content {
                            inlineData(wavBytes, "audio/wav")
                            text(promptText)
                        }
                    ).collect { chunk ->
                        val piece = chunk.text.orEmpty()
                        if (piece.isNotEmpty()) {
                            accumulated.append(piece)
                            emit(Result.success(accumulated.toString().trim()))
                        }
                    }
                }
                if (accumulated.isBlank()) {
                    emit(Result.failure(IllegalStateException("گفتاری در صدا تشخیص داده نشد. دوباره امتحان کنید.")))
                }
                return@flow
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Voice transcription stream failed on $modelId", e)
                if (isQuotaError(e)) {
                    modelCooldownUntil[modelId] = System.currentTimeMillis() + QUOTA_COOLDOWN_MS
                    lastError = QuotaExhaustedException(QUOTA_MSG_FA)
                    continue
                }
                emit(Result.failure(IllegalStateException(toFriendlyPersianError(e))))
                return@flow
            }
        }

        emit(Result.failure(lastError ?: QuotaExhaustedException(QUOTA_MSG_FA)))
    }

    suspend fun transcribeVoiceOnce(
        wavBytes: ByteArray,
        primaryLanguage: AvaLanguage,
        keepEnglishWordsInEnglish: Boolean,
    ): Result<String> {
        if (wavBytes.size <= 44) {
            return Result.failure(IllegalArgumentException("صدایی ضبط نشد."))
        }
        val candidates = availableModels(preferLite = true)
        if (candidates.isEmpty()) {
            return Result.failure(QuotaExhaustedException(QUOTA_MSG_FA))
        }

        val promptText = buildDictationPrompt(primaryLanguage, keepEnglishWordsInEnglish)
        var lastError: Throwable? = null

        for (modelId in candidates) {
            val model = if (modelId == MODEL_FLASH_LITE) transcriptionLiteModel else transcriptionFlashModel
            try {
                val response = withTimeout(45_000L) {
                    model.generateContent(
                        content {
                            inlineData(wavBytes, "audio/wav")
                            text(promptText)
                        }
                    )
                }
                val clean = response.text.orEmpty().trim()
                return if (clean.isBlank()) {
                    Result.failure(IllegalStateException("گفتاری تشخیص داده نشد."))
                } else {
                    Result.success(clean)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Single-shot transcription failed on $modelId", e)
                if (isQuotaError(e)) {
                    modelCooldownUntil[modelId] = System.currentTimeMillis() + QUOTA_COOLDOWN_MS
                    lastError = QuotaExhaustedException(QUOTA_MSG_FA)
                    continue
                }
                return Result.failure(IllegalStateException(toFriendlyPersianError(e)))
            }
        }

        return Result.failure(lastError ?: QuotaExhaustedException(QUOTA_MSG_FA))
    }

    suspend fun translateTextOnce(
        text: String,
        sourceLanguage: AvaLanguage?,
        targetLanguage: AvaLanguage,
    ): Result<String> {
        val trimmed = text.trim()
        if (trimmed.isBlank()) return Result.success("")
        if (sourceLanguage == targetLanguage) return Result.success(trimmed)

        val candidates = availableModels(preferLite = true)
        if (candidates.isEmpty()) {
            return Result.failure(QuotaExhaustedException(QUOTA_MSG_FA))
        }

        val prompt = "Translate this live speech caption accurately and concisely into ${targetLanguage.nativeName} (${targetLanguage.bcp47}). " +
            "Return ONLY the translated sentence without quotes or commentary:\n$trimmed"

        var lastError: Throwable? = null
        for (modelId in candidates) {
            val model = if (modelId == MODEL_FLASH_LITE) transcriptionLiteModel else transcriptionFlashModel
            try {
                val response = withTimeout(15_000L) {
                    model.generateContent(prompt)
                }
                val out = response.text.orEmpty().trim()
                if (out.isNotBlank()) return Result.success(out)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Caption translation failed on $modelId", e)
                if (isQuotaError(e)) {
                    modelCooldownUntil[modelId] = System.currentTimeMillis() + QUOTA_COOLDOWN_MS
                    lastError = QuotaExhaustedException(QUOTA_MSG_FA)
                    continue
                }
                return Result.failure(IllegalStateException(toFriendlyPersianError(e)))
            }
        }
        return Result.failure(lastError ?: QuotaExhaustedException(QUOTA_MSG_FA))
    }

    suspend fun generateLiveCaptionAndTranslation(
        audioWavBytes: ByteArray?,
        videoFrameBitmap: Bitmap?,
        sourceLanguage: CaptionSourceLanguage,
        targetLanguage: AvaLanguage,
    ): Result<OverlineCaptionItem?> {
        val hasAudio = audioWavBytes != null && audioWavBytes.size > 44
        if (!hasAudio && videoFrameBitmap == null) {
            return Result.success(null)
        }

        val candidates = availableModels(preferLite = true)
        if (candidates.isEmpty()) {
            return Result.failure(QuotaExhaustedException(QUOTA_MSG_FA))
        }

        val scaledBitmap = videoFrameBitmap?.let { scaleDownIfNeeded(it, maxDim = 960) }
        val prompt = buildOverlinePrompt(
            hasAudio = hasAudio,
            hasFrame = scaledBitmap != null,
            sourceLanguage = sourceLanguage,
            targetLanguage = targetLanguage,
        )

        var lastError: Throwable? = null
        try {
            for (modelId in candidates) {
                val model = if (modelId == MODEL_FLASH_LITE) overlineLiteModel else overlineFlashModel
                try {
                    val response = withTimeout(35_000L) {
                        model.generateContent(
                            content {
                                if (hasAudio && audioWavBytes != null) {
                                    inlineData(audioWavBytes, "audio/wav")
                                }
                                if (scaledBitmap != null) {
                                    image(scaledBitmap)
                                }
                                text(prompt)
                            }
                        )
                    }
                    val rawJson = response.text ?: return Result.success(null)
                    val json = JSONObject(rawJson)
                    val original = json.optString("originalText", "").trim()
                    val detected = json.optString("detectedLanguage", "Unknown").trim()
                    val translated = json.optString("translatedText", "").trim()
                    return if (original.isBlank() && translated.isBlank()) {
                        Result.success(null)
                    } else {
                        Result.success(
                            OverlineCaptionItem(
                                originalText = original.ifBlank { translated },
                                translatedText = translated.ifBlank { original },
                                detectedLanguage = detected,
                                targetLanguage = targetLanguage,
                            )
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Overline captioning failed on $modelId", e)
                    if (isQuotaError(e)) {
                        modelCooldownUntil[modelId] = System.currentTimeMillis() + QUOTA_COOLDOWN_MS
                        lastError = QuotaExhaustedException(QUOTA_MSG_FA)
                        continue
                    }
                    return Result.failure(IllegalStateException(toFriendlyPersianError(e)))
                }
            }
            return Result.failure(lastError ?: QuotaExhaustedException(QUOTA_MSG_FA))
        } finally {
            if (scaledBitmap != null && scaledBitmap !== videoFrameBitmap) {
                scaledBitmap.recycle()
            }
        }
    }

    private fun buildDictationPrompt(
        primaryLanguage: AvaLanguage,
        keepEnglishWordsInEnglish: Boolean,
    ): String {
        val englishRule = if (keepEnglishWordsInEnglish && primaryLanguage != AvaLanguage.ENGLISH) {
            "CRITICAL CODE-SWITCHING RULE: Keep any spoken English words, software terms, brand names, or English phrases in clean English Latin script inside the ${primaryLanguage.nativeName} sentence (for example: 'جلسه Android Studio ساعت ۱۴:۳۰ هست'). Never transliterate English words into Persian/Arabic script."
        } else {
            ""
        }

        return when (primaryLanguage) {
            AvaLanguage.PERSIAN ->
                "You are an expert Persian streaming speech-to-text engine (Utterfinch / Nemotron-ASR-Farsi style). " +
                    "Transcribe the audio accurately into clean, natural Persian with proper Persian letters (ی, ک), zero-width non-joiner (نیم‌فاصله) where natural, and clean punctuation (، . ؟). " +
                    englishRule +
                    " Return ONLY the final transcribed text without explanations, quotes, or markdown."

            AvaLanguage.ARABIC ->
                "You are an expert multilingual Arabic speech-to-text engine (Oncilla AI style). " +
                    "Transcribe the audio accurately into clean, natural Arabic with clear punctuation. " +
                    englishRule +
                    " Return ONLY the final transcribed text without explanations or markdown."

            AvaLanguage.SPANISH ->
                "You are an expert multilingual Spanish speech-to-text engine (Oncilla AI style). " +
                    "Transcribe the audio accurately into clean Spanish with proper accents and punctuation. " +
                    englishRule +
                    " Return ONLY the final transcribed text without explanations or markdown."

            AvaLanguage.ENGLISH ->
                "Transcribe the spoken audio accurately into clean, punctuated English. " +
                    "Return ONLY the transcribed text without explanations or markdown."
        }
    }

    private fun buildOverlinePrompt(
        hasAudio: Boolean,
        hasFrame: Boolean,
        sourceLanguage: CaptionSourceLanguage,
        targetLanguage: AvaLanguage,
    ): String {
        val sourceHint = when (sourceLanguage) {
            CaptionSourceLanguage.AUTO -> "speech in any spoken language (especially English, Persian, Arabic, or Spanish)"
            else -> "speech primarily in ${sourceLanguage.labelFa}"
        }
        val sourceDesc = when {
            hasAudio && hasFrame ->
                "Transcribe the $sourceHint heard in the attached audio clip (and also read any on-screen video dialogue/text if audio is faint)."
            hasAudio ->
                "Transcribe the $sourceHint heard in the attached short browser/video audio clip."
            else ->
                "Extract any spoken-style video captions, titles, or key dialogue visible on screen."
        }
        return "$sourceDesc " +
            "Set originalText to the exact transcribed sentence in its spoken language, and set translatedText to the natural, concise translation into ${targetLanguage.nativeName} (${targetLanguage.bcp47}). " +
            "If the spoken language already matches ${targetLanguage.nativeName}, keep translatedText identical to originalText in clean ${targetLanguage.nativeName}. " +
            "If the clip is silent or contains no speech, set both originalText and translatedText to empty string."
    }

    private fun scaleDownIfNeeded(source: Bitmap, maxDim: Int): Bitmap {
        val largest = max(source.width, source.height)
        if (largest <= maxDim || source.width <= 0 || source.height <= 0) return source
        val ratio = maxDim.toFloat() / largest.toFloat()
        val targetW = (source.width * ratio).toInt().coerceAtLeast(1)
        val targetH = (source.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }

    fun isQuotaError(error: Throwable): Boolean {
        if (error is QuotaExhaustedException) return true
        val msg = generateSequence(error) { it.cause }
            .mapNotNull { it.message }
            .joinToString(" ")
            .lowercase()
        return msg.contains("quota") ||
            msg.contains("rate-limit") ||
            msg.contains("rate limit") ||
            msg.contains("resource_exhausted") ||
            msg.contains("429") ||
            msg.contains("free_tier")
    }

    fun toFriendlyPersianError(error: Throwable): String {
        if (isQuotaError(error)) return QUOTA_MSG_FA
        if (error is TimeoutCancellationException) {
            return "پاسخ سرور طولانی شد. لطفاً از حالت تشخیص زنده دستگاه استفاده کنید."
        }
        return "ارتباط با سرویس ابری برقرار نشد. از تشخیص زنده دستگاه استفاده کنید."
    }

    private const val QUOTA_MSG_FA =
        "سهمیه درخواست روزانه هوش مصنوعی ابری تکمیل شده است؛ سیستم به‌طور خودکار از تشخیص گفتار زنده دستگاه (بدون محدودیت) استفاده می‌کند."
}
