package com.example.speech

import android.content.Intent
import android.media.AudioFormat
import android.os.Bundle
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.example.data.AccessibilityPrefs
import com.example.data.AvaDatabase
import com.example.data.AvaVoicePersona
import com.example.data.LexiconEntry
import com.example.data.LocalPrefsDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * System-wide Android TextToSpeechService inspired by mallahyari/tiny-ava.
 * Allows TalkBack and any Android app to select "آوا" as a TTS engine,
 * applying Parisa/Mana voice persona, Persian number/time normalization, and
 * native English switching before delegating PCM synthesis safely to a
 * non-self device TTS backend without recursion.
 */
class AvaSystemTtsService : TextToSpeechService() {

    private var delegateTts: TextToSpeech? = null
    @Volatile
    private var delegateReady = false
    private val stopped = AtomicBoolean(false)
    @Volatile
    private var currentLanguage: Locale = Locale.forLanguageTag("fa-IR")

    override fun onCreate() {
        super.onCreate()
        initDelegateEngine()
    }

    private fun initDelegateEngine() {
        val delegatePkg = findNonSelfTtsPackage() ?: return
        delegateTts = TextToSpeech(applicationContext, { status ->
            delegateReady = status == TextToSpeech.SUCCESS
        }, delegatePkg)
    }

    private fun findNonSelfTtsPackage(): String? {
        val intent = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
        val services = packageManager.queryIntentServices(intent, 0)
        val candidates = services
            .mapNotNull { it.serviceInfo?.packageName }
            .filter { it != packageName }
            .distinct()
        return candidates.firstOrNull { it == "com.google.android.tts" }
            ?: candidates.firstOrNull()
    }

    override fun onIsLanguageAvailable(lang: String?, country: String?, variant: String?): Int {
        val code = lang.orEmpty().lowercase(Locale.US)
        return when (code) {
            "fa", "fas", "per", "en", "eng" -> TextToSpeech.LANG_COUNTRY_AVAILABLE
            else -> TextToSpeech.LANG_NOT_SUPPORTED
        }
    }

    override fun onGetLanguage(): Array<String> {
        val lang = currentLanguage.language.ifBlank { "fa" }
        val country = currentLanguage.country.ifBlank { "IR" }
        return arrayOf(lang, country, "")
    }

    override fun onLoadLanguage(lang: String?, country: String?, variant: String?): Int {
        val availability = onIsLanguageAvailable(lang, country, variant)
        if (availability >= TextToSpeech.LANG_AVAILABLE) {
            currentLanguage = when {
                !lang.isNullOrBlank() && !country.isNullOrBlank() ->
                    Locale.forLanguageTag("$lang-$country")
                !lang.isNullOrBlank() ->
                    Locale.forLanguageTag(lang)
                else -> Locale.forLanguageTag("fa-IR")
            }
        }
        return availability
    }

    override fun onStop() {
        stopped.set(true)
        delegateTts?.stop()
    }

    override fun onSynthesizeText(request: SynthesisRequest?, callback: SynthesisCallback?) {
        if (request == null || callback == null) return
        stopped.set(false)

        val rawText = request.charSequenceText?.toString().orEmpty().trim()
        if (rawText.isEmpty()) {
            callback.start(16000, AudioFormat.ENCODING_PCM_16BIT, 1)
            callback.done()
            return
        }

        val engine = delegateTts
        val hasOnnxModel = TinyAvaOnnxEngine.isModelReady(applicationContext)
        if ((engine == null || !delegateReady) && !hasOnnxModel) {
            callback.error()
            return
        }

        val prefs = runCatching {
            runBlocking { LocalPrefsDataStore(applicationContext).prefsFlow.first() }
        }.getOrDefault(AccessibilityPrefs())

        val lexicon: List<LexiconEntry> = runCatching<List<LexiconEntry>> {
            runBlocking { AvaDatabase.getInstance(applicationContext).lexiconDao().observeAllLexicon().first() }
        }.getOrDefault(emptyList())

        val segments = PersianTextNormalizer.normalizeAndSegmentForSpeech(
            rawText = rawText,
            lexicon = lexicon,
            bilingualAutoDetect = prefs.bilingualAutoDetect,
            fluentPauseMode = false,
            normalizeNumbersAndTime = prefs.normalizePersianNumbersAndTime,
        )
        if (segments.isEmpty()) {
            callback.start(TinyAvaOnnxEngine.SAMPLE_RATE_HZ, AudioFormat.ENCODING_PCM_16BIT, 1)
            callback.done()
            return
        }

        val persona = prefs.voicePersonaEnum
        val rate = ((request.speechRate / 100f) * persona.rateMultiplier).coerceIn(0.5f, 2.5f)
        val pitch = ((request.pitch / 100f) * persona.pitchMultiplier).coerceIn(0.6f, 1.5f)
        engine?.setSpeechRate(rate)
        engine?.setPitch(pitch)

        var callbackStarted = false
        try {
            for ((index, seg) in segments.withIndex()) {
                if (stopped.get()) break

                val shouldUseOnnx = hasOnnxModel && (!seg.isEnglish || TinyAvaOnnxEngine.isV2ModelReady(applicationContext))
                if (shouldUseOnnx) {
                    val onnxPcm = TinyAvaOnnxEngine.synthesizePcm16(
                        context = applicationContext,
                        persianText = seg.text,
                        speechRate = rate,
                        speechPitch = pitch,
                        persona = persona,
                        isEnglish = seg.isEnglish,
                    )
                    if (onnxPcm != null && TinyAvaOnnxEngine.hasAudibleAudio(onnxPcm) && !stopped.get()) {
                        if (!callbackStarted) {
                            callback.start(TinyAvaOnnxEngine.SAMPLE_RATE_HZ, AudioFormat.ENCODING_PCM_16BIT, 1)
                            callbackStarted = true
                        }
                        val maxChunk = callback.maxBufferSize.coerceAtLeast(1024)
                        var offset = 0
                        while (offset < onnxPcm.size && !stopped.get()) {
                            val len = minOf(maxChunk, onnxPcm.size - offset)
                            callback.audioAvailable(onnxPcm, offset, len)
                            offset += len
                        }
                        continue
                    }
                }

                if (engine == null || !delegateReady) continue
                val locale = if (seg.isEnglish) Locale.US else Locale.forLanguageTag("fa-IR")
                engine.language = locale
                selectVoiceForLocale(engine, seg.isEnglish, persona)?.let { voice ->
                    runCatching { engine.voice = voice }
                }

                val tempWav = File(cacheDir, "ava_sys_seg_${System.nanoTime()}_$index.wav")
                val utteranceId = "sys_tts_${System.nanoTime()}_$index"
                val latch = CountDownLatch(1)
                var success = false

                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) = Unit
                    override fun onDone(id: String?) {
                        if (id == utteranceId) {
                            success = true
                            latch.countDown()
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String?) {
                        if (id == utteranceId) {
                            latch.countDown()
                        }
                    }

                    override fun onError(id: String?, errorCode: Int) {
                        if (id == utteranceId) {
                            latch.countDown()
                        }
                    }
                })

                val synthRes = engine.synthesizeToFile(seg.text, Bundle(), tempWav, utteranceId)
                if (synthRes != TextToSpeech.SUCCESS) {
                    tempWav.delete()
                    continue
                }

                latch.await(15, TimeUnit.SECONDS)
                if (!success || stopped.get() || !tempWav.exists()) {
                    tempWav.delete()
                    continue
                }

                val wavBytes = tempWav.readBytes()
                tempWav.delete()
                val parsed = parseWavHeader(wavBytes) ?: continue

                if (!callbackStarted) {
                    val encoding = if (parsed.bitsPerSample == 8) {
                        AudioFormat.ENCODING_PCM_8BIT
                    } else {
                        AudioFormat.ENCODING_PCM_16BIT
                    }
                    callback.start(parsed.sampleRate, encoding, parsed.channels)
                    callbackStarted = true
                }

                val maxChunk = callback.maxBufferSize.coerceAtLeast(1024)
                var offset = parsed.dataOffset
                val end = (parsed.dataOffset + parsed.dataLength).coerceAtMost(wavBytes.size)
                while (offset < end && !stopped.get()) {
                    val len = minOf(maxChunk, end - offset)
                    callback.audioAvailable(wavBytes, offset, len)
                    offset += len
                }
            }

            if (!callbackStarted) {
                callback.start(16000, AudioFormat.ENCODING_PCM_16BIT, 1)
            }
            callback.done()
        } catch (_: Exception) {
            callback.error()
        }
    }

    private fun selectVoiceForLocale(
        engine: TextToSpeech,
        isEnglish: Boolean,
        persona: AvaVoicePersona,
    ): Voice? {
        val targetLang = if (isEnglish) "en" else "fa"
        val matching = runCatching { engine.voices }.getOrNull().orEmpty()
            .filter {
                it.locale?.language?.equals(targetLang, ignoreCase = true) == true &&
                    it.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) != true
            }
            .sortedWith(
                compareByDescending<Voice> { !it.isNetworkConnectionRequired }
                    .thenByDescending { it.quality }
                    .thenBy { it.name }
            )
        if (matching.isEmpty()) return null
        return when (persona) {
            AvaVoicePersona.PARISA -> matching.first()
            AvaVoicePersona.MANA -> matching.getOrElse(1) { matching.first() }
        }
    }

    override fun onDestroy() {
        delegateTts?.stop()
        delegateTts?.shutdown()
        delegateTts = null
        super.onDestroy()
    }

    private data class WavInfo(
        val sampleRate: Int,
        val channels: Int,
        val bitsPerSample: Int,
        val dataOffset: Int,
        val dataLength: Int,
    )

    private fun parseWavHeader(bytes: ByteArray): WavInfo? {
        if (bytes.size < 44) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val channels = buf.getShort(22).toInt().coerceIn(1, 2)
        val sampleRate = buf.getInt(24).coerceAtLeast(8000)
        val bitsPerSample = buf.getShort(34).toInt().coerceIn(8, 16)

        var pos = 12
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val size = buf.getInt(pos + 4)
            if (id == "data") {
                return WavInfo(
                    sampleRate = sampleRate,
                    channels = channels,
                    bitsPerSample = bitsPerSample,
                    dataOffset = pos + 8,
                    dataLength = size.coerceAtLeast(0),
                )
            }
            pos += 8 + size.coerceAtLeast(0)
        }
        return WavInfo(
            sampleRate = sampleRate,
            channels = channels,
            bitsPerSample = bitsPerSample,
            dataOffset = 44,
            dataLength = (bytes.size - 44).coerceAtLeast(0),
        )
    }
}
