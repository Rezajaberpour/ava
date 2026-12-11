package com.example.viewmodel

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.AvaMultilingualAiEngine
import com.example.ai.PcmAudioRecorder
import com.example.ai.QuotaExhaustedException
import com.example.captions.SubtitleCue
import com.example.captions.SubtitleParser
import com.example.captions.WhisperHomeMediaExtractor
import com.example.data.AccessibilityPrefs
import com.example.data.AvaLanguage
import com.example.data.AvaRepository
import com.example.data.DictationEngineMode
import com.example.data.LexiconEntry
import com.example.data.LocalPrefsDataStore
import com.example.data.PersianPackRepository
import com.example.data.PersianPackStatus
import com.example.data.UiState
import com.example.overlay.FloatingAvaStateHolder
import com.example.speech.AndroidSpeechRecognizerBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface AvaEvent {
    data class Message(val text: String, val speakIfAutoRead: Boolean = false) : AvaEvent
    data class Error(val text: String) : AvaEvent
}

sealed interface DictationUiState {
    data object Idle : DictationUiState
    data class Listening(val amplitude: Float = 0f) : DictationUiState
    data object Transcribing : DictationUiState
    data class Streaming(val partialText: String) : DictationUiState
    data class Success(val text: String) : DictationUiState
    data class Error(val message: String) : DictationUiState
}

class AvaReaderViewModel(
    private val repository: AvaRepository,
    private val localPrefsDataStore: LocalPrefsDataStore,
    private val persianPackRepository: PersianPackRepository,
    private val speechRecognizerBridge: AndroidSpeechRecognizerBridge,
    val isDeviceSpeechAvailable: Boolean = true,
) : ViewModel() {

    private val audioRecorder = PcmAudioRecorder()
    private var dictationJob: Job? = null
    private var packDownloadJob: Job? = null
    private var subtitleJob: Job? = null
    private var activeUsingDeviceSpeech = false

    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    private val _events = MutableSharedFlow<AvaEvent>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()

    private val _dictationState = MutableStateFlow<DictationUiState>(DictationUiState.Idle)
    val dictationState: StateFlow<DictationUiState> = _dictationState.asStateFlow()

    private val _dictatedTranscript = MutableStateFlow("")
    val dictatedTranscript: StateFlow<String> = _dictatedTranscript.asStateFlow()

    private val _persianPackStatus = MutableStateFlow(persianPackRepository.inspectLocalPackStatus())
    val persianPackStatus: StateFlow<PersianPackStatus> = _persianPackStatus.asStateFlow()

    private val _isGeneratingSubtitles = MutableStateFlow(false)
    val isGeneratingSubtitles: StateFlow<Boolean> = _isGeneratingSubtitles.asStateFlow()

    private val _subtitleProgressText = MutableStateFlow<String?>(null)
    val subtitleProgressText: StateFlow<String?> = _subtitleProgressText.asStateFlow()

    init {
        viewModelScope.launch {
            runCatching { repository.ensureStarterLexiconIfEmpty() }
            if (!persianPackRepository.isV2Ready()) {
                downloadPersianLanguagePack(silentOnError = true)
            } else {
                refreshMallahyariPackRepos()
            }
        }
    }

    val lexiconState: StateFlow<UiState<List<LexiconEntry>>> = repository.observeLexicon()
        .map<List<LexiconEntry>, UiState<List<LexiconEntry>>> { UiState.Success(it) }
        .catch { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Error observing lexicon", error)
            emit(UiState.Error(error.message ?: "خطا در دریافت واژه‌نامه تلفظ"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading,
        )

    val prefsState: StateFlow<AccessibilityPrefs> = localPrefsDataStore.prefsFlow
        .catch { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Error observing preferences, using fallback", error)
            emit(AccessibilityPrefs())
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = AccessibilityPrefs(),
        )

    fun refreshMallahyariPackRepos() {
        viewModelScope.launch {
            val result = persianPackRepository.fetchMallahyariRepos()
            result.onSuccess { repos ->
                _persianPackStatus.update { current ->
                    val local = persianPackRepository.inspectLocalPackStatus(cachedRepos = repos)
                    if (current.isDownloading) {
                        current.copy(repos = repos)
                    } else {
                        local
                    }
                }
            }
        }
    }

    fun downloadPersianLanguagePack(silentOnError: Boolean = false) {
        if (_persianPackStatus.value.isDownloading) return
        packDownloadJob?.cancel()
        packDownloadJob = viewModelScope.launch {
            _persianPackStatus.update {
                it.copy(
                    isDownloading = true,
                    progressFraction = 0.02f,
                    errorMessage = null,
                    statusMessage = "در حال دریافت خودکار صدای فارسی و انگلیسی (tiny-ava v2 + persian-g2p)...",
                )
            }
            val result = persianPackRepository.downloadPersianPack { read, total, stepLabel ->
                val frac = if (total > 0L) (read.toFloat() / total.toFloat()).coerceIn(0.02f, 0.99f) else 0.25f
                _persianPackStatus.update {
                    it.copy(
                        isDownloading = true,
                        progressFraction = frac,
                        downloadedBytes = read,
                        totalBytes = total,
                        statusMessage = stepLabel,
                    )
                }
            }
            result.fold(
                onSuccess = { updated ->
                    _persianPackStatus.value = updated
                    _events.tryEmit(
                        AvaEvent.Message(
                            "بسته کامل فارسی و انگلیسی (tiny-ava v2) آماده شد.",
                            speakIfAutoRead = !silentOnError,
                        )
                    )
                },
                onFailure = { err ->
                    val msg = err.message ?: "خطا در دریافت بسته زبان فارسی از اینترنت."
                    _persianPackStatus.update {
                        it.copy(
                            isDownloading = false,
                            errorMessage = if (silentOnError) null else msg,
                            statusMessage = if (silentOnError) {
                                "برای صدای طبیعی آفلاین فارسی دکمه دریافت بسته را بزنید."
                            } else {
                                msg
                            },
                        )
                    }
                    if (!silentOnError) {
                        _events.tryEmit(AvaEvent.Error(msg))
                    }
                }
            )
        }
    }

    fun deletePersianLanguagePack() {
        packDownloadJob?.cancel()
        viewModelScope.launch {
            val repos = _persianPackStatus.value.repos
            val cleared = persianPackRepository.clearLocalPack().getOrElse {
                persianPackRepository.inspectLocalPackStatus(repos)
            }
            _persianPackStatus.value = cleared.copy(repos = repos)
            _events.tryEmit(AvaEvent.Message("بسته دانلودشده زبان فارسی حذف شد.", speakIfAutoRead = true))
        }
    }

    fun startDictationCapture(
        language: AvaLanguage = prefsState.value.dictationLanguageEnum,
        mode: DictationEngineMode = prefsState.value.dictationEngineModeEnum,
    ) {
        if (audioRecorder.isRecording || activeUsingDeviceSpeech) return
        dictationJob?.cancel()

        val shouldUseDeviceSpeech = when (mode) {
            DictationEngineMode.DEVICE_SPEECH -> isDeviceSpeechAvailable
            DictationEngineMode.AUTO_HYBRID -> isDeviceSpeechAvailable
            DictationEngineMode.CLOUD_AI ->
                AvaMultilingualAiEngine.isCloudQuotaExhausted() && isDeviceSpeechAvailable
        }

        if (shouldUseDeviceSpeech) {
            activeUsingDeviceSpeech = true
            val baseTranscript = _dictatedTranscript.value.trim()
            _dictationState.value = DictationUiState.Listening(0.25f)
            speechRecognizerBridge.startSingleUtterance(
                language = language,
                onPartial = { partial ->
                    val combined = if (baseTranscript.isBlank()) partial else "$baseTranscript $partial"
                    _dictatedTranscript.value = combined
                    _dictationState.value = DictationUiState.Streaming(combined)
                },
                onFinal = { finalChunk ->
                    activeUsingDeviceSpeech = false
                    val combined = if (baseTranscript.isBlank()) finalChunk else "$baseTranscript $finalChunk"
                    _dictatedTranscript.value = combined
                    _dictationState.value = DictationUiState.Success(combined)
                },
                onRmsChanged = { amp ->
                    if (_dictationState.value is DictationUiState.Listening) {
                        _dictationState.value = DictationUiState.Listening(amp)
                    }
                },
                onError = { errMsg ->
                    activeUsingDeviceSpeech = false
                    _dictationState.value = DictationUiState.Error(errMsg)
                },
            )
            return
        }

        activeUsingDeviceSpeech = false
        _dictationState.value = DictationUiState.Listening(0f)
        audioRecorder.startMicrophoneCapture(
            scope = viewModelScope,
            onAmplitude = { amp ->
                if (_dictationState.value is DictationUiState.Listening) {
                    _dictationState.value = DictationUiState.Listening(amp)
                }
            },
            onError = { err ->
                _dictationState.value = DictationUiState.Error(
                    err.message ?: "دسترسی به میکروفون برقرار نشد."
                )
            },
        )
    }

    fun stopAndTranscribeDictation(
        language: AvaLanguage = prefsState.value.dictationLanguageEnum,
        keepEnglishWordsInEnglish: Boolean = prefsState.value.keepEnglishWordsInEnglish,
    ) {
        if (activeUsingDeviceSpeech) {
            speechRecognizerBridge.stopListening()
            return
        }
        if (!audioRecorder.isRecording) return
        val wavBytes = audioRecorder.stopAndBuildWav()
        if (wavBytes.size <= 44) {
            _dictationState.value = DictationUiState.Error(
                "صدایی ضبط نشد. دکمه را نگه دارید و صحبت کنید."
            )
            return
        }

        _dictationState.value = DictationUiState.Transcribing
        val baseTranscript = _dictatedTranscript.value.trim()
        dictationJob?.cancel()
        dictationJob = viewModelScope.launch {
            var lastChunk = ""
            withContext(Dispatchers.IO) {
                AvaMultilingualAiEngine.transcribeVoiceStream(
                    wavBytes = wavBytes,
                    primaryLanguage = language,
                    keepEnglishWordsInEnglish = keepEnglishWordsInEnglish,
                ).collect { result ->
                    result.fold(
                        onSuccess = { chunkText ->
                            lastChunk = chunkText
                            val combined = if (baseTranscript.isBlank()) {
                                chunkText
                            } else {
                                "$baseTranscript $chunkText"
                            }
                            _dictatedTranscript.value = combined
                            _dictationState.value = DictationUiState.Streaming(combined)
                        },
                        onFailure = { e ->
                            if (e is QuotaExhaustedException && isDeviceSpeechAvailable) {
                                updatePreferences {
                                    it.copy(dictationEngineMode = DictationEngineMode.AUTO_HYBRID.id)
                                }
                                _dictationState.value = DictationUiState.Error(
                                    "سهمیه ابری موقتاً تکمیل شد و موتور به «تشخیص زنده دستگاه» تغییر یافت. دوباره دکمه را بزنید و فارسی صحبت کنید."
                                )
                            } else {
                                _dictationState.value = DictationUiState.Error(
                                    AvaMultilingualAiEngine.toFriendlyPersianError(e)
                                )
                            }
                        }
                    )
                }
            }
            if (lastChunk.isNotBlank()) {
                _dictationState.value = DictationUiState.Success(_dictatedTranscript.value)
            }
        }
    }

    fun setDictatedTranscript(text: String) {
        _dictatedTranscript.value = text
    }

    fun clearDictatedTranscript() {
        activeUsingDeviceSpeech = false
        speechRecognizerBridge.stop()
        _dictatedTranscript.value = ""
        _dictationState.value = DictationUiState.Idle
    }

    fun addLexiconEntry(term: String, pronunciation: String, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            _isSaving.value = true
            val result = repository.addLexiconEntry(term, pronunciation)
            _isSaving.value = false
            result.fold(
                onSuccess = {
                    _events.tryEmit(AvaEvent.Message("قانون تلفظ جدید اضافه شد.", speakIfAutoRead = true))
                    onSuccess()
                },
                onFailure = { e ->
                    _events.tryEmit(AvaEvent.Error(e.message ?: "خطا در افزودن واژه"))
                }
            )
        }
    }

    fun deleteLexiconEntry(entryId: String) {
        viewModelScope.launch {
            val result = repository.deleteLexiconEntry(entryId)
            result.onFailure { e ->
                _events.tryEmit(AvaEvent.Error(e.message ?: "خطا در حذف واژه"))
            }
        }
    }

    fun seedStarterLexicon() {
        viewModelScope.launch {
            _isSaving.value = true
            val result = repository.seedStarterLexicon()
            _isSaving.value = false
            result.fold(
                onSuccess = {
                    _events.tryEmit(AvaEvent.Message("واژه‌نامه پیشنهادی آوا بارگذاری شد.", speakIfAutoRead = true))
                },
                onFailure = { e ->
                    _events.tryEmit(AvaEvent.Error(e.message ?: "خطا در بارگذاری واژه‌نامه"))
                }
            )
        }
    }

    fun loadSubtitleFileFromUri(context: Context, uri: Uri) {
        subtitleJob?.cancel()
        viewModelScope.launch {
            val parsed = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
                        stream.bufferedReader(Charsets.UTF_8).readText()
                    }.orEmpty()
                    SubtitleParser.parse(raw)
                }
            }
            parsed.fold(
                onSuccess = { cues ->
                    if (cues.isEmpty()) {
                        _events.tryEmit(AvaEvent.Error("فایل زیرنویس معتبر SRT یا VTT در این مسیر پیدا نشد."))
                    } else {
                        FloatingAvaStateHolder.setSubtitleCues(cues)
                        _subtitleProgressText.value = "${cues.size} خط زیرنویس از فایل بارگذاری شد"
                        _events.tryEmit(
                            AvaEvent.Message(
                                "فایل زیرنویس با ${cues.size} خط آماده پخش و دوبله است.",
                                speakIfAutoRead = true,
                            )
                        )
                    }
                },
                onFailure = { e ->
                    _events.tryEmit(AvaEvent.Error("خطا در خواندن فایل زیرنویس: ${e.localizedMessage ?: "نامشخص"}"))
                }
            )
        }
    }

    fun generateSubtitlesFromMediaUri(context: Context, uri: Uri) {
        subtitleJob?.cancel()
        subtitleJob = viewModelScope.launch {
            val prefs = prefsState.value
            _isGeneratingSubtitles.value = true
            _subtitleProgressText.value = "در حال استخراج صدای فیلم برای تولید زیرنویس (WhisperHome)..."
            val result = WhisperHomeMediaExtractor.transcribeMediaFileToSubtitles(
                context = context,
                mediaUri = uri,
                sourceLanguage = prefs.captionSourceLanguageEnum,
                targetLanguage = prefs.captionTargetLanguageEnum,
                onProgress = { step, cuesSoFar ->
                    _subtitleProgressText.value = step
                    if (cuesSoFar.isNotEmpty()) {
                        FloatingAvaStateHolder.setSubtitleCues(cuesSoFar)
                    }
                },
            )
            _isGeneratingSubtitles.value = false
            result.fold(
                onSuccess = { cues ->
                    FloatingAvaStateHolder.setSubtitleCues(cues)
                    _subtitleProgressText.value = "زیرنویس ${cues.size} بخشی فیلم آماده شد"
                    _events.tryEmit(
                        AvaEvent.Message(
                            "تولید زیرنویس فیلم کامل شد (${cues.size} خط).",
                            speakIfAutoRead = true,
                        )
                    )
                },
                onFailure = { err ->
                    val msg = err.message ?: "خطا در تولید زیرنویس از فایل فیلم/صدا"
                    _subtitleProgressText.value = msg
                    _events.tryEmit(AvaEvent.Error(msg))
                }
            )
        }
    }

    fun translateLoadedSubtitles() {
        val current = FloatingAvaStateHolder.subtitleCues.value
        if (current.isEmpty()) return
        val prefs = prefsState.value
        val sourceLang = prefs.captionSourceLanguageEnum.toAvaLanguageOrNull() ?: AvaLanguage.ENGLISH
        val targetLang = prefs.captionTargetLanguageEnum

        subtitleJob?.cancel()
        subtitleJob = viewModelScope.launch {
            _isGeneratingSubtitles.value = true
            val updated = mutableListOf<SubtitleCue>()
            val total = current.size.coerceAtMost(60)
            for (idx in 0 until current.size) {
                val cue = current[idx]
                if (idx >= total) {
                    updated.add(cue)
                    continue
                }
                _subtitleProgressText.value = "در حال ترجمه زیرنویس خط ${idx + 1} از $total..."
                val translated = withContext(Dispatchers.IO) {
                    AvaMultilingualAiEngine.translateTextOnce(
                        text = cue.text,
                        sourceLanguage = sourceLang,
                        targetLanguage = targetLang,
                    ).getOrNull()
                }
                updated.add(
                    if (!translated.isNullOrBlank()) {
                        cue.copy(translatedText = translated)
                    } else {
                        cue
                    }
                )
            }
            FloatingAvaStateHolder.setSubtitleCues(updated)
            _isGeneratingSubtitles.value = false
            _subtitleProgressText.value = "ترجمه $total خط زیرنویس تکمیل شد"
            _events.tryEmit(AvaEvent.Message("زیرنویس‌ها به ${targetLang.displayNameFa} ترجمه شدند.", speakIfAutoRead = true))
        }
    }

    fun exportSubtitlesToUri(context: Context, uri: Uri) {
        val cues = FloatingAvaStateHolder.subtitleCues.value
        if (cues.isEmpty()) return
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val content = SubtitleParser.formatAsSrt(cues)
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(content.toByteArray(Charsets.UTF_8))
                    } ?: error("مسیر ذخیره فایل باز نشد.")
                }
            }
            res.fold(
                onSuccess = {
                    _events.tryEmit(AvaEvent.Message("فایل زیرنویس SRT ذخیره شد.", speakIfAutoRead = true))
                },
                onFailure = { e ->
                    _events.tryEmit(AvaEvent.Error("خطا در ذخیره فایل SRT: ${e.localizedMessage ?: "نامشخص"}"))
                }
            )
        }
    }

    fun clearLoadedSubtitles() {
        subtitleJob?.cancel()
        _isGeneratingSubtitles.value = false
        _subtitleProgressText.value = null
        FloatingAvaStateHolder.setSubtitleCues(emptyList())
    }

    fun updatePreferences(transform: (AccessibilityPrefs) -> AccessibilityPrefs) {
        val updated = transform(prefsState.value)
        viewModelScope.launch {
            localPrefsDataStore.save(updated)
        }
    }

    fun emitMessage(text: String, speakIfAutoRead: Boolean = false) {
        _events.tryEmit(AvaEvent.Message(text, speakIfAutoRead = speakIfAutoRead))
    }

    fun emitError(text: String) {
        _events.tryEmit(AvaEvent.Error(text))
    }

    override fun onCleared() {
        dictationJob?.cancel()
        packDownloadJob?.cancel()
        subtitleJob?.cancel()
        speechRecognizerBridge.stop()
        if (audioRecorder.isRecording) {
            audioRecorder.stopAndBuildWav()
        }
        super.onCleared()
    }

    private companion object {
        const val TAG = "AvaReaderVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
