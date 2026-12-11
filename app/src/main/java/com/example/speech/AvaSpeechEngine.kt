package com.example.speech

import android.content.Context
import android.media.AudioAttributes
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.example.data.AvaVoicePersona
import com.example.data.LexiconEntry
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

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

    private data class PendingSpeakRequest(
        val groupUtteranceId: String,
        val blocks: List<String>,
        val lexicon: List<LexiconEntry>,
        val speechRate: Float,
        val speechPitch: Float,
        val fluentPauseMode: Boolean,
        val bilingualAutoDetect: Boolean,
        val normalizeNumbersAndTime: Boolean,
        val voicePersona: AvaVoicePersona,
    )

    private val appContext = context.applicationContext
    private val speechScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeSpeakJob: Job? = null

    @Volatile
    private var tts: TextToSpeech? = null
    @Volatile
    private var probeTts: TextToSpeech? = null
    @Volatile
    private var pendingSpeakRequest: PendingSpeakRequest? = null

    private val utteranceWaiters = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val exportCallbacks = ConcurrentHashMap<String, Pair<File, (Result<Unit>) -> Unit>>()
    private val exportOutputUris = ConcurrentHashMap<String, Uri>()

    @Volatile
    private var persianLocale: Locale = Locale.forLanguageTag("fa-IR")
    @Volatile
    private var englishLocale: Locale = Locale.US
    @Volatile
    private var hasFaSystemSupport: Boolean = false
    @Volatile
    private var hasEnSystemSupport: Boolean = false

    private val _state = MutableStateFlow(SpeechUiState())
    val state: StateFlow<SpeechUiState> = _state.asStateFlow()

    @Volatile
    private var triedGoogleFallback = false

    init {
        initPrimaryTts()
    }

    private fun initPrimaryTts() {
        var createdEngine: TextToSpeech? = null
        val listener = TextToSpeech.OnInitListener { status ->
            val engine = createdEngine ?: return@OnInitListener
            if (status == TextToSpeech.SUCCESS) {
                tts = engine
                configureEngine(engine, allowGoogleProbe = true)
            } else {
                Log.w(TAG, "Primary TextToSpeech init failed status=$status")
                runCatching { engine.shutdown() }
                if (!triedGoogleFallback) {
                    triedGoogleFallback = true
                    probeGoogleTtsEngine(replaceUnconditionally = true)
                } else {
                    publishReadyWithOnnxFallbackOnly()
                }
            }
        }
        createdEngine = TextToSpeech(appContext, listener)
        if (tts == null) {
            tts = createdEngine
        }
    }

    private fun probeGoogleTtsEngine(replaceUnconditionally: Boolean) {
        var candidate: TextToSpeech? = null
        val listener = TextToSpeech.OnInitListener { status ->
            val engine = candidate ?: return@OnInitListener
            probeTts = null
            if (status == TextToSpeech.SUCCESS) {
                val faSupport = engineSupportsPersian(engine)
                if (faSupport || replaceUnconditionally) {
                    val previous = tts
                    tts = engine
                    if (previous != null && previous !== engine) {
                        runCatching { previous.stop(); previous.shutdown() }
                    }
                    configureEngine(engine, allowGoogleProbe = false)
                } else {
                    runCatching { engine.shutdown() }
                    tts?.let { configureEngine(it, allowGoogleProbe = false) }
                }
            } else {
                Log.w(TAG, "Google TTS fallback init failed status=$status")
                runCatching { engine.shutdown() }
                if (tts == null) {
                    publishReadyWithOnnxFallbackOnly()
                }
            }
        }
        candidate = TextToSpeech(appContext, listener, GOOGLE_TTS_PKG)
        probeTts = candidate
    }

    private fun publishReadyWithOnnxFallbackOnly() {
        val hasOnnx = TinyAvaOnnxEngine.isModelReady(appContext)
        _state.update {
            it.copy(
                isReady = hasOnnx,
                persianVoiceAvailable = hasOnnx,
                englishVoiceAvailable = TinyAvaOnnxEngine.isV2ModelReady(appContext),
                tinyAvaOnnxActive = hasOnnx,
                voiceStatusLabel = if (hasOnnx) {
                    "موتور محلی فارسی tiny-ava (fa-IR) آماده است"
                } else {
                    "در حال دریافت بسته صوتی فارسی tiny-ava..."
                },
            )
        }
        if (hasOnnx) {
            flushPendingSpeakIfAny()
        }
    }

    fun refreshEngine() {
        val engine = tts
        if (engine != null && _state.value.isReady) {
            configureEngine(engine, allowGoogleProbe = false)
        } else {
            triedGoogleFallback = false
            initPrimaryTts()
        }
    }

    private fun engineSupportsPersian(engine: TextToSpeech): Boolean {
        val faIR = Locale.forLanguageTag("fa-IR")
        val faGeneric = Locale.forLanguageTag("fa")
        val hasFaLang = runCatching {
            engine.isLanguageAvailable(faIR) >= TextToSpeech.LANG_AVAILABLE ||
                engine.isLanguageAvailable(faGeneric) >= TextToSpeech.LANG_AVAILABLE
        }.getOrDefault(false)
        if (hasFaLang) return true

        val online = isNetworkAvailable()
        val availableVoices = runCatching { engine.voices }.getOrNull().orEmpty()
        return availableVoices.any { voice ->
            voice.locale?.language?.equals("fa", ignoreCase = true) == true &&
                !isVoiceNotInstalled(voice) &&
                (!voice.isNetworkConnectionRequired || online)
        }
    }

    private fun configureEngine(engine: TextToSpeech, allowGoogleProbe: Boolean) {
        val faIR = Locale.forLanguageTag("fa-IR")
        val faGeneric = Locale.forLanguageTag("fa")
        val online = isNetworkAvailable()
        val availableVoices = runCatching { engine.voices }.getOrNull().orEmpty()

        val hasFaIr = runCatching { engine.isLanguageAvailable(faIR) >= TextToSpeech.LANG_AVAILABLE }.getOrDefault(false)
        val hasFaGeneric = runCatching { engine.isLanguageAvailable(faGeneric) >= TextToSpeech.LANG_AVAILABLE }.getOrDefault(false)
        val hasInstalledFaVoice = availableVoices.any {
            it.locale?.language?.equals("fa", ignoreCase = true) == true &&
                !isVoiceNotInstalled(it) &&
                (!it.isNetworkConnectionRequired || online)
        }
        val hasFaSystem = hasFaIr || hasFaGeneric || hasInstalledFaVoice

        if (!hasFaSystem && allowGoogleProbe && !triedGoogleFallback &&
            engine.defaultEngine != GOOGLE_TTS_PKG
        ) {
            val hasGoogleTts = runCatching {
                engine.engines.any { it.name == GOOGLE_TTS_PKG }
            }.getOrDefault(false)
            if (hasGoogleTts) {
                triedGoogleFallback = true
                probeGoogleTtsEngine(replaceUnconditionally = false)
            }
        }

        hasFaSystemSupport = hasFaSystem
        persianLocale = when {
            hasFaIr -> faIR
            hasFaGeneric -> faGeneric
            else -> faIR
        }
        if (hasFaSystem) {
            runCatching { engine.language = persianLocale }
        }

        runCatching {
            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
        }

        val hasEnUs = runCatching { engine.isLanguageAvailable(Locale.US) >= TextToSpeech.LANG_AVAILABLE }.getOrDefault(false)
        val hasEn = hasEnUs ||
            runCatching { engine.isLanguageAvailable(Locale.ENGLISH) >= TextToSpeech.LANG_AVAILABLE }.getOrDefault(false) ||
            availableVoices.any { it.locale?.language?.equals("en", ignoreCase = true) == true && !isVoiceNotInstalled(it) }
        hasEnSystemSupport = hasEn
        englishLocale = if (hasEnUs) Locale.US else if (hasEn) Locale.ENGLISH else Locale.US

        val hasTinyAvaV2 = TinyAvaOnnxEngine.isV2ModelReady(appContext)
        val hasTinyAvaAny = TinyAvaOnnxEngine.isModelReady(appContext)
        val hasFa = hasFaSystem || hasTinyAvaAny

        val label = when {
            hasTinyAvaV2 -> "موتور آفلاین دوزبانه tiny-ava v2 (پریسا/مانا + مایا) آماده"
            hasTinyAvaAny && hasEn -> "موتور فارسی tiny-ava (fa-IR) و انگلیسی آماده"
            hasTinyAvaAny -> "صدای محلی فارسی tiny-ava (fa-IR) آماده"
            hasFaSystem && hasEn -> "موتور دوزبانه سیستم فارسی (fa-IR) و انگلیسی آماده"
            hasFaSystem -> "صدای فارسی سیستم (fa-IR) آماده"
            hasEn -> "حالت تطبیقی آوا (در حال آماده‌سازی صدای اصلی فارسی tiny-ava v2)"
            else -> "در حال آماده‌سازی صدای فارسی tiny-ava..."
        }

        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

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

                utteranceWaiters.remove(id)?.complete(true)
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

                utteranceWaiters.remove(id)?.complete(false)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                Log.w(TAG, "TTS utterance error id=$utteranceId code=$errorCode")
                onError(utteranceId)
            }
        })

        _state.update {
            it.copy(
                isReady = true,
                persianVoiceAvailable = hasFa,
                englishVoiceAvailable = hasEn || hasTinyAvaV2,
                tinyAvaOnnxActive = hasTinyAvaAny,
                voiceStatusLabel = label,
            )
        }

        flushPendingSpeakIfAny()
    }

    private fun flushPendingSpeakIfAny() {
        val pending = pendingSpeakRequest ?: return
        pendingSpeakRequest = null
        speakBlocks(
            groupUtteranceId = pending.groupUtteranceId,
            blocks = pending.blocks,
            lexicon = pending.lexicon,
            speechRate = pending.speechRate,
            speechPitch = pending.speechPitch,
            fluentPauseMode = pending.fluentPauseMode,
            bilingualAutoDetect = pending.bilingualAutoDetect,
            normalizeNumbersAndTime = pending.normalizeNumbersAndTime,
            voicePersona = pending.voicePersona,
        )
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
        if (!_state.value.isReady && !TinyAvaOnnxEngine.isModelReady(appContext)) {
            pendingSpeakRequest = PendingSpeakRequest(
                groupUtteranceId, blocks, lexicon, speechRate, speechPitch,
                fluentPauseMode, bilingualAutoDetect, normalizeNumbersAndTime, voicePersona,
            )
            return
        }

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

        _state.update {
            it.copy(
                isSpeaking = true,
                activeUtteranceId = groupUtteranceId,
                currentClauseText = segments.first().text,
            )
        }

        lateinit var launchedJob: Job
        launchedJob = speechScope.launch {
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

                    var spoken = false
                    val onnxReadyForSegment = if (seg.isEnglish) {
                        TinyAvaOnnxEngine.isV2ModelReady(appContext) && !hasEnSystemSupport
                    } else {
                        TinyAvaOnnxEngine.isModelReady(appContext)
                    }

                    // Priority 1: tiny-ava ONNX (Parisa voice=0, Mana voice=2, Maya EN voice=3)
                    if (onnxReadyForSegment) {
                        val pcm = TinyAvaOnnxEngine.synthesizePcm16(
                            context = appContext,
                            persianText = seg.text,
                            speechRate = speechRate,
                            speechPitch = speechPitch,
                            persona = voicePersona,
                            isEnglish = seg.isEnglish,
                        )
                        if (pcm != null && isActive) {
                            spoken = TinyAvaOnnxEngine.playPcmBlocking(pcm)
                        }
                    }

                    // Priority 2: System TTS (explicit fa-IR for Persian if installed, en-US for English)
                    // OR emergency phonetic fallback if system lacks fa-IR while tiny-ava is still downloading!
                    if (!spoken && isActive) {
                        speakSingleSegmentViaSystemTts(
                            seg = seg,
                            speechRate = speechRate,
                            speechPitch = speechPitch,
                            voicePersona = voicePersona,
                        )
                    }

                    if (fluentPauseMode && index < segments.lastIndex && isActive) {
                        delay(90L)
                    }
                }
            } finally {
                if (activeSpeakJob === launchedJob) {
                    activeSpeakJob = null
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
        activeSpeakJob = launchedJob
    }

    private suspend fun speakSingleSegmentViaSystemTts(
        seg: SpeechSegment,
        speechRate: Float,
        speechPitch: Float,
        voicePersona: AvaVoicePersona,
    ) {
        val engine = tts ?: return
        val effectiveRate = (speechRate * voicePersona.rateMultiplier).coerceIn(0.5f, 2.5f)
        val effectivePitch = (speechPitch * voicePersona.pitchMultiplier).coerceIn(0.6f, 1.5f)
        runCatching {
            engine.setSpeechRate(effectiveRate)
            engine.setPitch(effectivePitch)
        }

        if (seg.isEnglish) {
            val ok = executeTtsUtterance(
                engine = engine,
                text = seg.text,
                isEnglish = true,
                voicePersona = voicePersona,
                allowCustomVoice = true,
            )
            if (!ok && TinyAvaOnnxEngine.isV2ModelReady(appContext)) {
                val pcm = TinyAvaOnnxEngine.synthesizePcm16(
                    context = appContext,
                    persianText = seg.text,
                    speechRate = speechRate,
                    speechPitch = speechPitch,
                    persona = voicePersona,
                    isEnglish = true,
                )
                if (pcm != null) TinyAvaOnnxEngine.playPcmBlocking(pcm)
            }
            return
        }

        // Persian path on system TTS: check dynamically if fa-IR is actually available right now
        val hasFaNow = engineSupportsPersian(engine)
        hasFaSystemSupport = hasFaNow
        if (hasFaNow) {
            val firstOk = executeTtsUtterance(
                engine = engine,
                text = seg.text,
                isEnglish = false,
                voicePersona = voicePersona,
                allowCustomVoice = true,
            )
            if (firstOk) return

            val retryOk = executeTtsUtterance(
                engine = engine,
                text = seg.text,
                isEnglish = false,
                voicePersona = voicePersona,
                allowCustomVoice = false,
            )
            if (retryOk) return
        }

        // Device lacks fa-IR TTS AND ONNX wasn't ready yet: NEVER drop Persian into silence!
        // Speak pronounceable Persian phonetic syllables via available system voice so user hears Persian words immediately.
        val phonetic = PersianG2pTokenizer.toPronounceableLatin(seg.text)
        if (phonetic.isNotBlank()) {
            Log.w(TAG, "Device lacks fa-IR TTS; speaking phonetic Persian fallback while ONNX readies")
            executeTtsUtterance(
                engine = engine,
                text = phonetic,
                isEnglish = true,
                voicePersona = voicePersona,
                allowCustomVoice = true,
            )
        }
    }

    private suspend fun executeTtsUtterance(
        engine: TextToSpeech,
        text: String,
        isEnglish: Boolean,
        voicePersona: AvaVoicePersona,
        allowCustomVoice: Boolean,
    ): Boolean {
        applyVoiceForSegment(
            engine = engine,
            isEnglish = isEnglish,
            voicePersona = voicePersona,
            allowCustomVoice = allowCustomVoice,
        )

        val uttId = "ava_seg_${System.nanoTime()}"
        val waiter = CompletableDeferred<Boolean>()
        utteranceWaiters[uttId] = waiter

        val speakResult = runCatching {
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, uttId)
        }.getOrDefault(TextToSpeech.ERROR)

        if (speakResult != TextToSpeech.SUCCESS) {
            utteranceWaiters.remove(uttId)
            return false
        }

        val timeoutMs = maxOf(10_000L, text.length * 180L)
        val completed = withTimeoutOrNull(timeoutMs) {
            waiter.await()
        }
        utteranceWaiters.remove(uttId)
        return completed == true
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
        applyVoiceForSegment(
            engine = engine,
            isEnglish = primaryIsEnglish,
            voicePersona = voicePersona,
            allowCustomVoice = true,
        )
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
        allowCustomVoice: Boolean,
    ) {
        val targetLocale = if (isEnglish) {
            englishLocale
        } else {
            val faIR = Locale.forLanguageTag("fa-IR")
            val faGeneric = Locale.forLanguageTag("fa")
            when {
                runCatching { engine.isLanguageAvailable(faIR) >= TextToSpeech.LANG_AVAILABLE }.getOrDefault(false) -> faIR
                runCatching { engine.isLanguageAvailable(faGeneric) >= TextToSpeech.LANG_AVAILABLE }.getOrDefault(false) -> faGeneric
                else -> faIR
            }
        }

        runCatching { engine.language = targetLocale }

        if (allowCustomVoice) {
            val matchedVoice = selectPreferredFemaleVoice(
                voices = runCatching { engine.voices }.getOrNull().orEmpty(),
                isEnglish = isEnglish,
                voicePersona = voicePersona,
            )
            if (matchedVoice != null) {
                runCatching { engine.voice = matchedVoice }
            }
        }
    }

    private fun selectPreferredFemaleVoice(
        voices: Set<Voice>,
        isEnglish: Boolean,
        voicePersona: AvaVoicePersona,
    ): Voice? {
        if (voices.isEmpty()) return null
        val targetLang = if (isEnglish) "en" else "fa"
        val online = isNetworkAvailable()

        val matching = voices
            .filter { voice ->
                val langMatches = voice.locale?.language?.equals(targetLang, ignoreCase = true) == true
                val installed = !isVoiceNotInstalled(voice)
                val usableNetwork = !voice.isNetworkConnectionRequired || online
                langMatches && installed && usableNetwork
            }
            .sortedWith(
                compareByDescending<Voice> { !it.isNetworkConnectionRequired }
                    .thenByDescending { it.quality }
                    .thenBy { it.latency }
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

    private fun isVoiceNotInstalled(voice: Voice): Boolean {
        return runCatching {
            voice.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true
        }.getOrDefault(false)
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun stop() {
        pendingSpeakRequest = null
        stopInternal(updateState = true)
    }

    private fun stopInternal(updateState: Boolean) {
        activeSpeakJob?.cancel()
        activeSpeakJob = null
        TinyAvaOnnxEngine.stopPlayback()
        utteranceWaiters.values.forEach { it.complete(false) }
        utteranceWaiters.clear()
        runCatching { tts?.stop() }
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
        pendingSpeakRequest = null
        stopInternal(updateState = false)
        speechScope.cancel()
        exportCallbacks.values.forEach { (file, _) -> file.delete() }
        exportCallbacks.clear()
        exportOutputUris.clear()
        runCatching { probeTts?.stop(); probeTts?.shutdown() }
        probeTts = null
        runCatching { tts?.stop(); tts?.shutdown() }
        tts = null
    }

    private companion object {
        const val TAG = "AvaSpeech"
        const val GOOGLE_TTS_PKG = "com.google.android.tts"
    }
}
