package com.example.ai

import android.graphics.Bitmap
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.content
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import kotlin.math.max

/**
 * Extracts visible Persian and English text from a captured Android screen bitmap
 * using Firebase AI Logic with automatic model fallback (gemini-3.8-flash / gemini-3.5-flash-lite).
 */
object ScreenTextExtractor {

    private const val TAG = "ScreenTextExtractor"

    private val flashModel by lazy {
        Firebase.ai.generativeModel("gemini-3.8-flash")
    }

    private val liteModel by lazy {
        Firebase.ai.generativeModel("gemini-3.5-flash-lite")
    }

    suspend fun extractVisibleText(bitmap: Bitmap): Result<String> {
        val scaled = scaleDownIfNeeded(bitmap, maxDim = 1280)
        val prompt =
            "Extract all readable Persian and English text visible on this mobile screen in natural top-to-bottom reading order. " +
                "Ignore tiny system status bar icons, battery percentage, signal bars, and floating circular buttons. " +
                "Return ONLY the plain readable text without markdown, bullet symbols, or extra explanation. " +
                "If there is no readable text, return an empty string."

        return try {
            for (model in listOf(flashModel, liteModel)) {
                try {
                    val response = withTimeout(30_000L) {
                        model.generateContent(
                            content {
                                image(scaled)
                                text(prompt)
                            }
                        )
                    }
                    return Result.success(response.text.orEmpty().trim())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Screen text extraction attempt failed", e)
                    if (AvaMultilingualAiEngine.isQuotaError(e)) {
                        continue
                    }
                    return Result.failure(
                        IllegalStateException(AvaMultilingualAiEngine.toFriendlyPersianError(e))
                    )
                }
            }
            Result.failure(
                IllegalStateException("سهمیه خواندن تصویری صفحه تکمیل شده است؛ متن را کپی کنید تا آوا از کلیپ‌بورد بخواند.")
            )
        } finally {
            if (scaled !== bitmap) {
                scaled.recycle()
            }
        }
    }

    private fun scaleDownIfNeeded(source: Bitmap, maxDim: Int): Bitmap {
        val largest = max(source.width, source.height)
        if (largest <= maxDim || source.width <= 0 || source.height <= 0) return source
        val ratio = maxDim.toFloat() / largest.toFloat()
        val targetW = (source.width * ratio).toInt().coerceAtLeast(1)
        val targetH = (source.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }
}
