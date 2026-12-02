package com.example.speech

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.example.data.AvaVoicePersona
import com.example.data.LexiconEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

data class SpeechUiState(
    val isReady: Boolean = false,
    val isSpeaking: Boolean = false,
    val activeUtteranceId: String? = null,
    val currentClauseText: String = "",
    val persianVoiceAvailable: Boolean = false,
    val englishVoiceAvailable: Boolean = false,
    val tinyAvaOnnxActive: Boolean = false,
    val voiceStatusLabel: String = "در حال آماده‌سازی موتور آوا...",
)

class AvaSpeechEngine(context: Context) {

    private val appContext = context.applicationContext
    private val speechScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var onnxSpeakJob: Job? = null

    private var tts: TextToSpeech? = null
    private val utteranceTexts = ConcurrentHashMap<String, String>()
    private val utteranceGroupMap = ConcurrentHashMap<String, String>()
    private val exportCallbacks = ConcurrentHashMap<String, Pair<File, (Result<Unit>) -> Unit>>()
    private val exportOutputUris = ConcurrentHashMap<String, Uri>()

    private var persianLocale: Locale = Locale.forLanguageTag("fa-IR")
    private var englishLocale: Locale = Locale.US

    private val _state = MutableStateFlow(SpeechUiState())
    val state: StateFlow<SpeechUiState> = _state.asStateFlow()

    private var triedGoogleFallback = false

    init {
        initTtsEngine(enginePackage = null)
    }

    private fun initTtsEngine(enginePackage: String?) {
        val listener = TextToSpeech.OnInitListener { status ->
            if (status == TextToSpeech.SUCCESS) {
                configureLocaleAndListener(allowGoogleFallback = enginePackage == null)
            } else {
                Log.w("AvaSpeech", "TextToSpeech init failed with status=$status pkg=$enginePackage")
                val hasOnnx = TinyAvaOnnxEngine.isModelReady(appContext)
                _state.update {
                    it.copy(
                        isReady = hasOnnx,
                        persianVoiceAvailable = hasOnnx,
                        tinyAvaOnnxActive = hasOnnx,
                        voiceStatusLabel = if (hasOnnx) {
                            "موتور محلی فارسی tiny-ava (fa-IR) آماده است"
                        } else {
                            "موتور گفتار دستگاه در دسترس نیست"
                        }
                    )
                }
            }
        }
        tts = if (enginePackage != null) {
            TextToSpeech(appContext, listener, enginePackage)
        } else {
            TextToSpeech(appContext, listener)
        }
    }

    fun refreshEngine() {
        val engine = tts
        if (engine != null && _state.value.isReady) {
            configureLocaleAndListener(allowGoogleFallback = false)
        } else {
            triedGoogleFallback = false
            initTtsEngine(enginePackage = null)
        }
    }

    private fun configureLocaleAndListener(allowGoogleFallback: Boolean = false) {
        val engine = tts ?: return
        val faIR = Locale.forLanguageTag("fa-IR")
        val faGeneric = Locale.forLanguageTag("fa")
        val availableVoices = runCatching { engine.voices }.getOrNull().orEmpty()
        val hasFaVoiceObject = availableVoices.any {
            it.locale?.language?.equals("fa", ignoreCase = true) == true
        }
        val hasFaIr = engine.isLanguageAvailable(faIR) >= TextToSpeech.LANG_AVAILABLE
        val hasFaSystem = hasFaIr ||
            engine.isLanguageAvailable(faGeneric) >= TextToSpeech.LANG_AVAILABLE ||
            hasFaVoiceObject

        if (!hasFaSystem && allowGoogleFallback && !triedGoogleFallback &&
            engine.defaultEngine != "com.google.android.tts"
        ) {
            val hasGoogleTts = engine.engines.any { it.name == "com.google.android.tts" }
            if (hasGoogleTts) {
                triedGoogleFallback = true
                runCatching { engine.shutdown() }
                tts = null
                initTtsEngine("com.google.android.tts")
                return
            }
        }

        // Explicitly bind fa-IR when supported, falling back cleanly if system engine omits fa-IR
        persianLocale = if (hasFaSystem) faIR else Locale.getDefault()
        runCatching { engine.language = persianLocale }

        val hasEnUs = engine.isLanguageAvailable(Locale.US) >= TextToSpeech.LANG_AVAILABLE
        val hasEn = hasEnUs || engine.isLanguageAvailable(Locale.ENGLISH) >= TextToSpeech.LANG_AVAILABLE ||
            availableVoices.any { it.locale?.language?.equals("en", ignoreCase = true) == true }
        englishLocale = if (hasEnUs) Locale.US else if (hasEn) Locale.ENGLISH else Locale.getDefault()

        val hasTinyAvaOnnx = TinyAvaOnnxEngine.isModelReady(appContext)
        val hasFa = hasFaSystem || hasTinyAvaOnnx

        val label = when {
            hasTinyAvaOnnx && hasEn -> "موتور فارسی tiny-ava (fa-IR) و انگلیسی آماده"
            hasTinyAvaOnnx -> "صدای محلی فارسی tiny-ava (fa-IR) آماده"
            hasFa && hasEn -> "موتور دوزبانه فارسی (fa-IR) و انگلیسی آماده"
            hasFa -> "صدای فارسی (fa-IR) آماده"
            hasEn -> "صدای انگلیسی آماده (نصب بسته فارسی tiny-ava یا TTS توصیه می‌شود)"
            else -> "حالت پیش‌فرض دستگاه (بسته زبان فارسی tiny-ava را دریافت کنید)"
        }

        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                val id = utteranceId ?: return
                if (exportCallbacks.containsKey(id)) return
                val groupId = utteranceGroupMap[id] ?: id
                val clause = utteranceTexts[id].orEmpty()
                _state.update {
                    it.copy(
                        isSpeaking = true,
                        activeUtteranceId = groupId,
                        currentClauseText = clause,
                    )
                }
            }

            override fun onDone(utteranceId: String?) {
                val id = utteranceId ?: return
                val exportEntry = exportCallbacks.remove(id)
                val targetUri = exportOutputUris.remove(id)
                if (exportEntry != null && targetUri != null) {
                    val (tempFile, callback) = exportEntry
                    val copyResult = runCatching {
                        appContext.contentResolver.openOutputStream(targetUri)?.use { out ->
                            tempFile.inputStream().use { input -> input.copyTo(out) }
                        } ?: error("دسترسی به مسیر ذخیره‌سازی ممکن نیست.")
                        Unit
                    }
                    tempFile.delete()
                    callback(copyResult)
                    return
                }

                utteranceTexts.remove(id)
                utteranceGroupMap.remove(id)
                if (utteranceTexts.isEmpty() && onnxSpeakJob?.isActive != true) {
                    _state.update {
                        it.copy(
                            isSpeaking = false,
                            activeUtteranceId = null,
                            currentClauseText = "",
                        )
                    }
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                val id = utteranceId ?: return
                val exportEntry = exportCallbacks.remove(id)
                exportOutputUris.remove(id)
                if (exportEntry != null) {
                    exportEntry.first.delete()
                    exportEntry.second(Result.failure(IllegalStateException("تولید فایل صوتی با خطا مواجه شد.")))
                    return
                }

                utteranceTexts.remove(id)
                utteranceGroupMap.remove(id)
                if (utteranceTexts.isEmpty() && onnxSpeakJob?.isActive != true) {
                    _state.update {
                        it.copy(
                            isSpeaking = false,
                            activeUtteranceId = null,
                            currentClauseText = "",
                        )
                    }
                }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                onError(utteranceId)
            }
        })

        _state.update {
            it.copy(
                isReady = true,
                persianVoiceAvailable = hasFa,
                englishVoiceAvailable = hasEn,
                tinyAvaOnnxActive = hasTinyAvaOnnx,
                voiceStatusLabel = label,
            )
        }
    }

    fun toggleOrSpeak(
        utteranceId: String,
        rawText: String,
        lexicon: List<LexiconEntry>,
        speechRate: Float,
        speechPitch: Float,
        fluentPauseMode: Boolean,
        bilingualAutoDetect: Boolean = true,
        normalizeNumbersAndTime: Boolean = true,
        voicePersona: AvaVoicePersona = AvaVoicePersona.PARISA,
    ) {
        val current = _state.value
        if (current.isSpeaking && current.activeUtteranceId == utteranceId) {
            stop()
            return
        }
        speakBlocks(
            groupUtteranceId = utteranceId,
            blocks = listOf(rawText),
            lexicon = lexicon,
            speechRate = speechRate,
            speechPitch = speechPitch,
            fluentPauseMode = fluentPauseMode,
            bilingualAutoDetect = bilingualAutoDetect,
            normalizeNumbersAndTime = normalizeNumbersAndTime,
            voicePersona = voicePersona,
        )
    }

    fun speakBlocks(
        groupUtteranceId: String,
        blocks: List<String>,
        lexicon: List<LexiconEntry>,
        speechRate: Float,
        speechPitch: Float,
        fluentPauseMode: Boolean,
        bilingualAutoDetect: Boolean = true,
        normalizeNumbersAndTime: Boolean = true,
        voicePersona: AvaVoicePersona = AvaVoicePersona.PARISA,
    ) {
        val segments = blocks.flatMap { block ->
            PersianTextNormalizer.normalizeAndSegmentForSpeech(
                rawText = block,
                lexicon = lexicon,
                bilingualAutoDetect = bilingualAutoDetect,
                fluentPauseMode = fluentPauseMode,
                normalizeNumbersAndTime = normalizeNumbersAndTime,
            )
        }
        if (segments.isEmpty()) return

        stopInternal(updateState = false)

        val hasTinyAvaOnnx = TinyAvaOnnxEngine.isModelReady(appContext)
        val hasPersianSegment = segments.any { !it.isEnglish }
        if (hasTinyAvaOnnx && hasPersianSegment && voicePersona == AvaVoicePersona.PARISA) {
            speakMixedWithTinyAva(
                groupUtteranceId = groupUtteranceId,
                segments = segments,
                speechRate = speechRate,
                speechPitch = speechPitch,
                fluentPauseMode = fluentPauseMode,
                voicePersona = voicePersona,
            )
            return
        }

        val engine = tts ?: return
        if (!_state.value.isReady) return

        val effectiveRate = (speechRate * voicePersona.rateMultiplier).coerceIn(0.5f, 2.5f)
        val effectivePitch = (speechPitch * voicePersona.pitchMultiplier).coerceIn(0.6f, 1.5f)
        engine.setSpeechRate(effectiveRate)
        engine.setPitch(effectivePitch)

        segments.forEachIndexed { index, segment ->
            val chunkId = "${groupUtteranceId}_$index"
            utteranceTexts[chunkId] = segment.text
            utteranceGroupMap[chunkId] = groupUtteranceId

            applyVoiceForSegment(
                engine = engine,
                isEnglish = segment.isEnglish,
                voicePersona = voicePersona,
            )

            val mode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            engine.speak(segment.text, mode, null, chunkId)
            if (fluentPauseMode && index < segments.lastIndex) {
                engine.playSilentUtterance(140L, TextToSpeech.QUEUE_ADD, "${chunkId}_pause")
            }
        }

        _state.update {
            it.copy(
                isSpeaking = true,
                activeUtteranceId = groupUtteranceId,
                currentClauseText = segments.first().text,
            )
        }
    }

    private fun speakMixedWithTinyAva(
        groupUtteranceId: String,
        segments: List<SpeechSegment>,
        speechRate: Float,
        speechPitch: Float,
        fluentPauseMode: Boolean,
        voicePersona: AvaVoicePersona,
    ) {
        _state.update {
            it.copy(
                isSpeaking = true,
                activeUtteranceId = groupUtteranceId,
                currentClauseText = segments.first().text,
            )
        }

        onnxSpeakJob = speechScope.launch {
            try {
                for ((index, seg) in segments.withIndex()) {
                    if (!isActive) break
                    _state.update {
                        it.copy(
                            isSpeaking = true,
                            activeUtteranceId = groupUtteranceId,
                            currentClauseText = seg.text,
                        )
                    }

                    val playedOnnx = if (!seg.isEnglish) {
                        val pcm = TinyAvaOnnxEngine.synthesizePcm16(
                            context = appContext,
                            persianText = seg.text,
                            speechRate = speechRate,
                            persona = voicePersona,
                        )
                        if (pcm != null && isActive) {
                            TinyAvaOnnxEngine.playPcmBlocking(pcm)
                        } else {
                            false
                        }
                    } else {
                        false
                    }

                    if (!playedOnnx && isActive) {
                        speakSingleSegmentViaSystemTtsBlocking(
                            seg = seg,
                            speechRate = speechRate,
                            speechPitch = speechPitch,
                            voicePersona = voicePersona,
                        )
                    }

                    if (fluentPauseMode && index < segments.lastIndex && isActive) {
                        delay(130L)
                    }
                }
            } finally {
                _state.update {
                    it.copy(
                        isSpeaking = false,
                        activeUtteranceId = null,
                        currentClauseText = "",
                    )
                }
            }
        }
    }

    private fun speakSingleSegmentViaSystemTtsBlocking(
        seg: SpeechSegment,
        speechRate: Float,
        speechPitch: Float,
        voicePersona: AvaVoicePersona,
    ) {
        val engine = tts ?: return
        val latch = CountDownLatch(1)
        val uttId = "fallback_${System.nanoTime()}"
        utteranceTexts[uttId] = seg.text

        applyVoiceForSegment(engine, isEnglish = seg.isEnglish, voicePersona = voicePersona)
        engine.setSpeechRate((speechRate * voicePersona.rateMultiplier).coerceIn(0.5f, 2.5f))
        engine.setPitch((speechPitch * voicePersona.pitchMultiplier).coerceIn(0.6f, 1.5f))
        engine.speak(seg.text, TextToSpeech.QUEUE_FLUSH, null, uttId)

        // Wait cleanly until utterance is removed onDone/onError (up to 15s)
        val deadline = System.currentTimeMillis() + 15_000L
        while (utteranceTexts.containsKey(uttId) && System.currentTimeMillis() < deadline && onnxSpeakJob?.isActive == true) {
            latch.await(60, TimeUnit.MILLISECONDS)
        }
    }

    fun synthesizeToWavUri(
        outputUri: Uri,
        rawText: String,
        lexicon: List<LexiconEntry>,
        speechRate: Float,
        speechPitch: Float,
        bilingualAutoDetect: Boolean,
        normalizeNumbersAndTime: Boolean = true,
        voicePersona: AvaVoicePersona = AvaVoicePersona.PARISA,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val engine = tts
        if (engine == null || !_state.value.isReady) {
            onResult(Result.failure(IllegalStateException("موتور گفتار هنوز آماده نیست.")))
            return
        }

        val segments = PersianTextNormalizer.normalizeAndSegmentForSpeech(
            rawText = rawText,
            lexicon = lexicon,
            bilingualAutoDetect = bilingualAutoDetect,
            fluentPauseMode = true,
            normalizeNumbersAndTime = normalizeNumbersAndTime,
        )
        val combinedText = segments.joinToString("، ") { it.text }.trim()
        if (combinedText.isBlank()) {
            onResult(Result.failure(IllegalArgumentException("متنی برای تبدیل به فایل صوتی وجود ندارد.")))
            return
        }

        val primaryIsEnglish = segments.count { it.isEnglish } > segments.count { !it.isEnglish }
        applyVoiceForSegment(engine, isEnglish = primaryIsEnglish, voicePersona = voicePersona)
        engine.setSpeechRate((speechRate * voicePersona.rateMultiplier).coerceIn(0.5f, 2.5f))
        engine.setPitch((speechPitch * voicePersona.pitchMultiplier).coerceIn(0.6f, 1.5f))

        val tempFile = File(appContext.cacheDir, "ava_export_${System.currentTimeMillis()}.wav")
        val utteranceId = "ava_wav_${System.currentTimeMillis()}"
        exportCallbacks[utteranceId] = tempFile to onResult
        exportOutputUris[utteranceId] = outputUri

        val result = engine.synthesizeToFile(combinedText, Bundle(), tempFile, utteranceId)
        if (result != TextToSpeech.SUCCESS) {
            exportCallbacks.remove(utteranceId)
            exportOutputUris.remove(utteranceId)
            tempFile.delete()
            onResult(Result.failure(IllegalStateException("امکان ذخیره فایل صوتی در این دستگاه فراهم نشد.")))
        }
    }

    private fun applyVoiceForSegment(
        engine: TextToSpeech,
        isEnglish: Boolean,
        voicePersona: AvaVoicePersona,
    ) {
        val targetLocale = if (isEnglish) englishLocale else Locale.forLanguageTag("fa-IR")
        engine.language = targetLocale

        val matchedVoice = selectPreferredFemaleVoice(
            voices = runCatching { engine.voices }.getOrNull().orEmpty(),
            isEnglish = isEnglish,
            voicePersona = voicePersona,
        )
        if (matchedVoice != null) {
            runCatching { engine.voice = matchedVoice }
        }
    }

    private fun selectPreferredFemaleVoice(
        voices: Set<Voice>,
        isEnglish: Boolean,
        voicePersona: AvaVoicePersona,
    ): Voice? {
        if (voices.isEmpty()) return null
        val targetLang = if (isEnglish) "en" else "fa"
        val matching = voices
            .filter { voice ->
                voice.locale?.language?.equals(targetLang, ignoreCase = true) == true
            }
            .sortedWith(
                compareByDescending<Voice> { !it.isNetworkConnectionRequired }
                    .thenByDescending { it.quality }
                    .thenBy { it.name }
            )

        if (matching.isEmpty()) return null

        val femaleTagged = matching.filter { voice ->
            val lower = voice.name.lowercase(Locale.US)
            lower.contains("female") ||
                lower.contains("-f-") ||
                lower.contains("sfg") ||
                lower.contains("tpf") ||
                lower.contains("iol") ||
                lower.contains("iom") ||
                lower.contains("parisa") ||
                lower.contains("mana")
        }
        val pool = femaleTagged.ifEmpty { matching }
        return when (voicePersona) {
            AvaVoicePersona.PARISA -> pool.first()
            AvaVoicePersona.MANA -> pool.getOrElse(1) { pool.first() }
        }
    }

    fun stop() {
        stopInternal(updateState = true)
    }

    private fun stopInternal(updateState: Boolean) {
        onnxSpeakJob?.cancel()
        onnxSpeakJob = null
        TinyAvaOnnxEngine.stopPlayback()
        utteranceTexts.clear()
        utteranceGroupMap.clear()
        tts?.stop()
        if (updateState) {
            _state.update {
                it.copy(
                    isSpeaking = false,
                    activeUtteranceId = null,
                    currentClauseText = "",
                )
            }
        }
    }

    fun shutdown() {
        stopInternal(updateState = false)
        speechScope.cancel()
        exportCallbacks.values.forEach { (file, _) -> file.delete() }
        exportCallbacks.clear()
        exportOutputUris.clear()
        tts?.shutdown()
        tts = null
    }
}
