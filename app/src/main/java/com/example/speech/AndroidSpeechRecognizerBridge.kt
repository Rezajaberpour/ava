package com.example.speech

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.example.data.AvaLanguage

/**
 * Native Android SpeechRecognizer wrapper supporting both Persian (fa-IR) and
 * English/multilingual continuous & single-utterance speech recognition with zero cloud quota.
 */
class AndroidSpeechRecognizerBridge(context: Context) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private var recognizer: SpeechRecognizer? = null
    private var continuousMode = false
    private var activeLocaleTag: String = AvaLanguage.PERSIAN.bcp47
    private var activeLanguage: AvaLanguage = AvaLanguage.PERSIAN
    private var isStopped = true

    private var partialCb: ((String) -> Unit)? = null
    private var finalCb: ((String) -> Unit)? = null
    private var errorCb: ((String) -> Unit)? = null
    private var rmsCb: ((Float) -> Unit)? = null

    fun startSingleUtterance(
        language: AvaLanguage,
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onRmsChanged: (Float) -> Unit = {},
        onError: (String) -> Unit,
    ) {
        mainHandler.post {
            stopInternal()
            if (!isAvailable(appContext)) {
                onError("سرویس تشخیص گفتار دستگاه در دسترس نیست. سرویس Google Speech را فعال یا به‌روزرسانی کنید.")
                return@post
            }
            continuousMode = false
            isStopped = false
            activeLanguage = language
            activeLocaleTag = language.bcp47
            partialCb = onPartial
            finalCb = onFinal
            rmsCb = onRmsChanged
            errorCb = onError
            createAndStartRecognizer()
        }
    }

    fun startContinuousCaptions(
        localeTag: String,
        languageHint: AvaLanguage,
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        mainHandler.post {
            stopInternal()
            if (!isAvailable(appContext)) {
                onError("سرویس تشخیص گفتار برای زیرنویس زنده روی این دستگاه فعال نیست.")
                return@post
            }
            continuousMode = true
            isStopped = false
            activeLanguage = languageHint
            activeLocaleTag = localeTag
            partialCb = onPartial
            finalCb = onFinal
            rmsCb = null
            errorCb = onError
            createAndStartRecognizer()
        }
    }

    fun updateContinuousLanguage(localeTag: String, languageHint: AvaLanguage) {
        mainHandler.post {
            if (activeLocaleTag == localeTag && activeLanguage == languageHint) return@post
            activeLocaleTag = localeTag
            activeLanguage = languageHint
            if (!isStopped && continuousMode) {
                destroyRecognizerOnly()
                createAndStartRecognizer()
            }
        }
    }

    fun stopListening() {
        mainHandler.post {
            continuousMode = false
            runCatching { recognizer?.stopListening() }
        }
    }

    fun stop() {
        mainHandler.post {
            stopInternal()
        }
    }

    private fun stopInternal() {
        isStopped = true
        continuousMode = false
        mainHandler.removeCallbacksAndMessages(null)
        destroyRecognizerOnly()
        partialCb = null
        finalCb = null
        errorCb = null
        rmsCb = null
    }

    private fun destroyRecognizerOnly() {
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    private fun createAndStartRecognizer() {
        if (isStopped) return
        destroyRecognizerOnly()

        val sr = try {
            when {
                SpeechRecognizer.isRecognitionAvailable(appContext) ->
                    SpeechRecognizer.createSpeechRecognizer(appContext)
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext) ->
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
                else -> null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed creating SpeechRecognizer", e)
            null
        }

        if (sr == null) {
            isStopped = true
            errorCb?.invoke("سرویس تشخیص گفتار در این دستگاه آماده نیست.")
            return
        }

        recognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit

            override fun onRmsChanged(rmsdB: Float) {
                val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                rmsCb?.invoke(norm)
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit

            override fun onPartialResults(partialResults: Bundle?) {
                if (isStopped) return
                val text = extractBestText(partialResults)
                if (text.isNotBlank()) {
                    partialCb?.invoke(cleanRecognizedText(text, activeLanguage))
                }
            }

            override fun onResults(results: Bundle?) {
                if (isStopped) return
                val text = extractBestText(results)
                if (text.isNotBlank()) {
                    finalCb?.invoke(cleanRecognizedText(text, activeLanguage))
                } else if (!continuousMode) {
                    errorCb?.invoke("گفتاری در صدا تشخیص داده نشد. لطفاً نزدیک‌تر به میکروفون صحبت کنید.")
                }

                if (continuousMode && !isStopped) {
                    scheduleNextContinuousCycle(delayMs = 180L)
                } else {
                    isStopped = true
                    destroyRecognizerOnly()
                }
            }

            override fun onError(error: Int) {
                if (isStopped) return
                val recoverableInContinuous = error == SpeechRecognizer.ERROR_NO_MATCH ||
                    error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                    error == SpeechRecognizer.ERROR_AUDIO
                if (continuousMode && recoverableInContinuous) {
                    scheduleNextContinuousCycle(delayMs = 300L)
                    return
                }
                if (continuousMode && error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
                    scheduleNextContinuousCycle(delayMs = 650L)
                    return
                }

                isStopped = true
                destroyRecognizerOnly()
                errorCb?.invoke(mapErrorToPersian(error, activeLanguage))
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, activeLocaleTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, activeLocaleTag)
            putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1400L)
        }

        runCatching {
            sr.startListening(intent)
        }.onFailure { e ->
            Log.e(TAG, "startListening failed", e)
            isStopped = true
            destroyRecognizerOnly()
            errorCb?.invoke("شروع میکروفون تشخیص گفتار با خطا مواجه شد.")
        }
    }

    private fun scheduleNextContinuousCycle(delayMs: Long) {
        mainHandler.postDelayed({
            if (!isStopped && continuousMode) {
                createAndStartRecognizer()
            }
        }, delayMs)
    }

    private fun extractBestText(bundle: Bundle?): String {
        val list = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
        return list.firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()
    }

    private fun mapErrorToPersian(error: Int, language: AvaLanguage): String {
        return when (error) {
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                "لطفاً مجوز میکروفون را برای آوا فعال کنید."
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                "بسته تشخیص گفتار ${language.displayNameFa} روی سرویس گفتار گوگل نصب نیست. از بخش تنظیمات گفتار گوشی یا اتصال اینترنت استفاده کنید."
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                "برای تشخیص گفتار ${language.displayNameFa} اتصال اینترنت پایدار لازم است."
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                "صدایی شنیده نشد. دکمه را نگه دارید و واضح‌تر صحبت کنید."
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                "سرویس تشخیص گفتار مشغول است؛ یک لحظه صبر کنید و دوباره بزنید."
            else ->
                "خطا در تشخیص گفتار (کد $error). دوباره امتحان کنید."
        }
    }

    companion object {
        private const val TAG = "AvaSpeechRecognizer"

        fun isAvailable(context: Context): Boolean {
            val std = runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)
            if (std) return true
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
            } else {
                false
            }
        }

        fun cleanRecognizedText(raw: String, language: AvaLanguage): String {
            var text = raw.trim().replace(Regex("\\s+"), " ")
            if (language == AvaLanguage.PERSIAN) {
                text = text
                    .replace('\u064A', '\u06CC') // Arabic Yeh -> Persian Yeh
                    .replace('\u0643', '\u06A9') // Arabic Kaf -> Persian Kaf
                    .replace(" ?", "؟")
                    .replace(" ,", "،")
            }
            return text
        }
    }
}
