package com.example

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.SettingsAccessibility
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.ai.configureAppCheck
import com.example.data.AvaRepository
import com.example.data.LocalPrefsDataStore
import com.example.data.PersianPackRepository
import com.example.data.UiState
import com.example.overlay.FloatingAvaOverlayService
import com.example.overlay.FloatingAvaStateHolder
import com.example.speech.AndroidSpeechRecognizerBridge
import com.example.speech.AvaSpeechEngine
import com.example.ui.components.AvaController
import com.example.ui.components.AvaFloatingSpeakButton
import com.example.ui.components.FloatingAvaPlayerBar
import com.example.ui.components.LocalAvaController
import com.example.ui.screens.DictationScreen
import com.example.ui.screens.LexiconScreen
import com.example.ui.screens.LiveCaptionsScreen
import com.example.ui.screens.ReaderHomeScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.AvaTaskTheme
import com.example.viewmodel.AvaEvent
import com.example.viewmodel.AvaReaderViewModel

enum class AppDestination(val labelFa: String, val icon: ImageVector) {
    READER("روخوانی", Icons.Rounded.RecordVoiceOver),
    DICTATION("تایپ صوتی", Icons.Rounded.Mic),
    CAPTIONS("زیرنویس", Icons.Rounded.ClosedCaption),
    LEXICON("واژه‌نامه", Icons.Rounded.AutoStories),
    SETTINGS("تنظیمات", Icons.Rounded.SettingsAccessibility),
}

private enum class PendingOverlayRequest {
    READER_BUBBLE,
    LIVE_CAPTIONS,
    SUBTITLE_PLAYBACK,
}

class MainActivity : ComponentActivity() {
    private lateinit var speechEngine: AvaSpeechEngine
    private lateinit var localPrefsDataStore: LocalPrefsDataStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        enableEdgeToEdge()
        speechEngine = AvaSpeechEngine(applicationContext)
        localPrefsDataStore = LocalPrefsDataStore(applicationContext)

        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                AvaReaderWorkspace(
                    speechEngine = speechEngine,
                    localPrefsDataStore = localPrefsDataStore,
                )
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::speechEngine.isInitialized) {
            speechEngine.shutdown()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AvaReaderWorkspace(
    speechEngine: AvaSpeechEngine,
    localPrefsDataStore: LocalPrefsDataStore,
) {
    val context = LocalContext.current
    val viewModel: AvaReaderViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                AvaReaderViewModel(
                    repository = AvaRepository(app.applicationContext),
                    localPrefsDataStore = localPrefsDataStore,
                    persianPackRepository = PersianPackRepository(app.applicationContext),
                    speechRecognizerBridge = AndroidSpeechRecognizerBridge(app.applicationContext),
                    isDeviceSpeechAvailable = AndroidSpeechRecognizerBridge.isAvailable(app.applicationContext),
                )
            }
        }
    )

    val lexiconState by viewModel.lexiconState.collectAsStateWithLifecycle()
    val prefs by viewModel.prefsState.collectAsStateWithLifecycle()
    val isSaving by viewModel.isSaving.collectAsStateWithLifecycle()
    val dictationState by viewModel.dictationState.collectAsStateWithLifecycle()
    val dictatedTranscript by viewModel.dictatedTranscript.collectAsStateWithLifecycle()
    val persianPackStatus by viewModel.persianPackStatus.collectAsStateWithLifecycle()
    val speechState by speechEngine.state.collectAsStateWithLifecycle()
    val isFloatingOverlayActive by FloatingAvaStateHolder.isRunning.collectAsStateWithLifecycle()
    val isLiveCaptionsRunning by FloatingAvaStateHolder.isLiveCaptionsRunning.collectAsStateWithLifecycle()
    val hasScreenCapturePermission by FloatingAvaStateHolder.hasScreenCapture.collectAsStateWithLifecycle()
    val captureModeLabel by FloatingAvaStateHolder.captureModeLabel.collectAsStateWithLifecycle()
    val lastCaptionError by FloatingAvaStateHolder.lastCaptionError.collectAsStateWithLifecycle()
    val latestCaption by FloatingAvaStateHolder.latestCaption.collectAsStateWithLifecycle()
    val captionHistory by FloatingAvaStateHolder.captionHistory.collectAsStateWithLifecycle()
    val subtitleCues by FloatingAvaStateHolder.subtitleCues.collectAsStateWithLifecycle()
    val isSubtitlePlaybackRunning by FloatingAvaStateHolder.isSubtitlePlaybackRunning.collectAsStateWithLifecycle()
    val subtitlePositionMs by FloatingAvaStateHolder.subtitlePositionMs.collectAsStateWithLifecycle()
    val subtitleOffsetMs by FloatingAvaStateHolder.subtitleOffsetMs.collectAsStateWithLifecycle()
    val isGeneratingSubtitles by viewModel.isGeneratingSubtitles.collectAsStateWithLifecycle()
    val subtitleProgressText by viewModel.subtitleProgressText.collectAsStateWithLifecycle()

    val lexiconEntries = (lexiconState as? UiState.Success)?.data.orEmpty()

    var pendingWavText by remember { mutableStateOf<String?>(null) }
    val wavExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("audio/wav")
    ) { uri ->
        val textToExport = pendingWavText
        pendingWavText = null
        if (uri != null && !textToExport.isNullOrBlank()) {
            speechEngine.synthesizeToWavUri(
                outputUri = uri,
                rawText = textToExport,
                lexicon = lexiconEntries,
                speechRate = prefs.speechRate.toFloat(),
                speechPitch = prefs.speechPitch.toFloat(),
                bilingualAutoDetect = prefs.bilingualAutoDetect,
                normalizeNumbersAndTime = prefs.normalizePersianNumbersAndTime,
                voicePersona = prefs.voicePersonaEnum,
            ) { result ->
                result.fold(
                    onSuccess = {
                        viewModel.emitMessage("فایل صوتی با موفقیت ذخیره شد.", speakIfAutoRead = true)
                    },
                    onFailure = { e ->
                        viewModel.emitError(e.message ?: "خطا در ذخیره فایل صوتی")
                    }
                )
            }
        }
    }

    val subtitleFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.loadSubtitleFileFromUri(context, uri)
        }
    }

    val mediaFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.generateSubtitlesFromMediaUri(context, uri)
        }
    }

    val srtExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-subrip")
    ) { uri ->
        if (uri != null) {
            viewModel.exportSubtitlesToUri(context, uri)
        }
    }

    var pendingOverlayMode by remember { mutableStateOf(PendingOverlayRequest.READER_BUBBLE) }

    val screenCaptureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        when (pendingOverlayMode) {
            PendingOverlayRequest.LIVE_CAPTIONS -> {
                if (result.resultCode == Activity.RESULT_OK && data != null) {
                    FloatingAvaOverlayService.startLiveCaptionsWithProjection(
                        context = context,
                        resultCode = result.resultCode,
                        projectionData = data,
                    )
                    viewModel.emitMessage(
                        "زیرنویس زنده Overline روی صفحه و ویدیوها فعال شد.",
                        speakIfAutoRead = true,
                    )
                } else {
                    FloatingAvaOverlayService.startLiveCaptionsOverlayOnly(context)
                    viewModel.emitMessage(
                        "زیرنویس زنده با میکروفون دستگاه روی ویدیوها فعال شد.",
                        speakIfAutoRead = true,
                    )
                }
            }

            PendingOverlayRequest.SUBTITLE_PLAYBACK -> {
                FloatingAvaOverlayService.startSubtitlePlayback(context)
            }

            PendingOverlayRequest.READER_BUBBLE -> {
                if (result.resultCode == Activity.RESULT_OK && data != null) {
                    FloatingAvaOverlayService.startWithProjection(
                        context = context,
                        resultCode = result.resultCode,
                        projectionData = data,
                        readImmediately = false,
                    )
                    if (Settings.canDrawOverlays(context)) {
                        viewModel.emitMessage(
                            "دکمه شناور آوا در بالای صفحه فعال شد.",
                            speakIfAutoRead = true,
                        )
                    }
                } else if (Settings.canDrawOverlays(context)) {
                    FloatingAvaOverlayService.startOverlayOnly(context)
                    viewModel.emitMessage(
                        "دکمه شناور در بالای صفحه فعال شد.",
                        speakIfAutoRead = true,
                    )
                }
            }
        }
    }

    fun startRequestedServiceDirectly(mode: PendingOverlayRequest) {
        when (mode) {
            PendingOverlayRequest.READER_BUBBLE -> FloatingAvaOverlayService.startOverlayOnly(context)
            PendingOverlayRequest.LIVE_CAPTIONS -> FloatingAvaOverlayService.startLiveCaptionsOverlayOnly(context)
            PendingOverlayRequest.SUBTITLE_PLAYBACK -> FloatingAvaOverlayService.startSubtitlePlayback(context)
        }
    }

    fun launchScreenCapture() {
        if (FloatingAvaStateHolder.hasScreenCapture.value) {
            startRequestedServiceDirectly(pendingOverlayMode)
            return
        }
        val projectionManager =
            context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (projectionManager != null) {
            screenCaptureLauncher.launch(
                ScreenCapturePermissionActivity.createEntireScreenCaptureIntent(projectionManager)
            )
        } else {
            startRequestedServiceDirectly(pendingOverlayMode)
        }
    }

    val captionMicLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        startRequestedServiceDirectly(pendingOverlayMode)
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        if (pendingOverlayMode == PendingOverlayRequest.LIVE_CAPTIONS &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            captionMicLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            startRequestedServiceDirectly(pendingOverlayMode)
        }
    }

    fun proceedAfterOverlayPermission(mode: PendingOverlayRequest) {
        pendingOverlayMode = mode
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else if (mode == PendingOverlayRequest.LIVE_CAPTIONS &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            captionMicLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            startRequestedServiceDirectly(mode)
        }
    }

    val overlayPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        if (Settings.canDrawOverlays(context)) {
            proceedAfterOverlayPermission(pendingOverlayMode)
        } else {
            viewModel.emitError("برای نمایش روی سایر برنامه‌ها، مجوز نمایش روی صفحه لازم است.")
        }
    }

    fun toggleFloatingScreenOverlay(enable: Boolean) {
        if (!enable) {
            FloatingAvaOverlayService.stopReaderBubble(context)
            viewModel.emitMessage("دکمه شناور روی صفحه غیرفعال شد.", speakIfAutoRead = true)
            return
        }
        pendingOverlayMode = PendingOverlayRequest.READER_BUBBLE
        if (!Settings.canDrawOverlays(context)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            )
            overlayPermissionLauncher.launch(intent)
        } else {
            proceedAfterOverlayPermission(PendingOverlayRequest.READER_BUBBLE)
        }
    }

    fun toggleLiveCaptionsOverlay(enable: Boolean) {
        if (!enable) {
            FloatingAvaOverlayService.stopLiveCaptions(context)
            viewModel.emitMessage("زیرنویس زنده Overline متوقف شد.", speakIfAutoRead = true)
            return
        }
        pendingOverlayMode = PendingOverlayRequest.LIVE_CAPTIONS
        if (!Settings.canDrawOverlays(context)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            )
            overlayPermissionLauncher.launch(intent)
        } else {
            proceedAfterOverlayPermission(PendingOverlayRequest.LIVE_CAPTIONS)
        }
    }

    fun toggleSubtitlePlaybackOverlay(enable: Boolean) {
        if (!enable) {
            FloatingAvaOverlayService.stopSubtitlePlayback(context)
            viewModel.emitMessage("پخش زیرنویس هماهنگ فیلم متوقف شد.", speakIfAutoRead = true)
            return
        }
        pendingOverlayMode = PendingOverlayRequest.SUBTITLE_PLAYBACK
        if (!Settings.canDrawOverlays(context)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            )
            overlayPermissionLauncher.launch(intent)
        } else {
            proceedAfterOverlayPermission(PendingOverlayRequest.SUBTITLE_PLAYBACK)
        }
    }

    val avaController = remember(speechState, prefs, lexiconEntries) {
        AvaController(
            speechEngine = speechEngine,
            speechState = speechState,
            prefs = prefs,
            lexicon = lexiconEntries,
            onCycleSpeed = {
                val nextRate = when {
                    prefs.speechRate < 0.95 -> 1.0
                    prefs.speechRate < 1.2 -> 1.25
                    prefs.speechRate < 1.45 -> 1.5
                    prefs.speechRate < 1.95 -> 2.0
                    prefs.speechRate < 2.4 -> 2.5
                    else -> 0.85
                }
                viewModel.updatePreferences { it.copy(speechRate = nextRate) }
            },
        )
    }

    var activeDestination by remember { mutableStateOf(AppDestination.READER) }
    val snackbarHostState = remember { SnackbarHostState() }

    if (activeDestination != AppDestination.READER) {
        BackHandler {
            speechEngine.stop()
            activeDestination = AppDestination.READER
        }
    }

    LaunchedEffect(persianPackStatus.isInstalled, persianPackStatus.isDownloading) {
        if (persianPackStatus.isInstalled && !persianPackStatus.isDownloading) {
            speechEngine.refreshEngine()
        }
    }

    LaunchedEffect(Unit) {
        if (Settings.canDrawOverlays(context) && !FloatingAvaStateHolder.isRunning.value) {
            FloatingAvaOverlayService.startOverlayOnly(context)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is AvaEvent.Message -> {
                    if (event.speakIfAutoRead && prefs.autoReadFeedback) {
                        avaController.speak("ava_auto_event", event.text)
                    }
                    snackbarHostState.showSnackbar(event.text)
                }

                is AvaEvent.Error -> {
                    snackbarHostState.showSnackbar(event.text)
                }
            }
        }
    }

    AvaTaskTheme(
        darkTheme = prefs.darkMode,
        highContrast = prefs.highContrast,
        largeTextScale = prefs.largeTextScale,
    ) {
        CompositionLocalProvider(LocalAvaController provides avaController) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val useNavigationRail = maxWidth >= 600.dp

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    contentWindowInsets = WindowInsets.safeDrawing,
                    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                    topBar = {
                        CenterAlignedTopAppBar(
                            title = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = when (activeDestination) {
                                            AppDestination.READER -> "آوا"
                                            AppDestination.DICTATION -> "تایپ صوتی آوا"
                                            AppDestination.CAPTIONS -> "زیرنویس زنده آوا"
                                            AppDestination.LEXICON -> "واژه‌نامه آوا"
                                            AppDestination.SETTINGS -> "تنظیمات آوا"
                                        },
                                        style = MaterialTheme.typography.titleLarge,
                                    )
                                    AvaFloatingSpeakButton(
                                        utteranceId = "topbar_title_${activeDestination.name}",
                                        textToRead = "صفحه فعلی: ${activeDestination.labelFa}",
                                        compact = true,
                                    )
                                }
                            },
                            actions = {
                                FloatingAvaPlayerBar(
                                    compact = true,
                                    modifier = Modifier.padding(horizontal = 8.dp),
                                )
                            },
                            colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                                containerColor = MaterialTheme.colorScheme.background,
                            ),
                        )
                    },
                    bottomBar = {
                        if (!useNavigationRail) {
                            NavigationBar {
                                AppDestination.entries.forEach { dest ->
                                    NavigationBarItem(
                                        selected = activeDestination == dest,
                                        onClick = {
                                            speechEngine.stop()
                                            activeDestination = dest
                                        },
                                        icon = { Icon(dest.icon, contentDescription = dest.labelFa) },
                                        label = { Text(dest.labelFa) },
                                        modifier = Modifier.testTag("nav_${dest.name}"),
                                    )
                                }
                            }
                        }
                    },
                ) { innerPadding ->
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    ) {
                        if (useNavigationRail) {
                            NavigationRail(modifier = Modifier.fillMaxHeight()) {
                                AppDestination.entries.forEach { dest ->
                                    NavigationRailItem(
                                        selected = activeDestination == dest,
                                        onClick = {
                                            speechEngine.stop()
                                            activeDestination = dest
                                        },
                                        icon = { Icon(dest.icon, contentDescription = dest.labelFa) },
                                        label = { Text(dest.labelFa) },
                                        modifier = Modifier.testTag("rail_${dest.name}"),
                                    )
                                }
                            }
                        }

                        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                            when (activeDestination) {
                                AppDestination.READER -> {
                                    ReaderHomeScreen(
                                        prefs = prefs,
                                        speechState = speechState,
                                        persianPackStatus = persianPackStatus,
                                        isFloatingOverlayActive = isFloatingOverlayActive,
                                        onToggleFloatingOverlay = ::toggleFloatingScreenOverlay,
                                        onUpdatePrefs = viewModel::updatePreferences,
                                        onDownloadPersianPack = { viewModel.downloadPersianLanguagePack(silentOnError = false) },
                                        onDeletePersianPack = viewModel::deletePersianLanguagePack,
                                        onRefreshMallahyariRepos = viewModel::refreshMallahyariPackRepos,
                                        onExportWav = { text ->
                                            pendingWavText = text
                                            wavExportLauncher.launch("ava_speech_${System.currentTimeMillis() % 10000}.wav")
                                        },
                                        onClipboardEmptyNotify = {
                                            viewModel.emitMessage("متنی در کلیپ‌بورد پیدا نشد.", speakIfAutoRead = true)
                                        },
                                        onEmptyTextNotify = {
                                            viewModel.emitMessage("ابتدا متنی وارد کنید یا از کلیپ‌بورد بچسبانید.", speakIfAutoRead = true)
                                        },
                                    )
                                }

                                AppDestination.DICTATION -> {
                                    DictationScreen(
                                        prefs = prefs,
                                        dictationState = dictationState,
                                        transcriptText = dictatedTranscript,
                                        onTranscriptChange = viewModel::setDictatedTranscript,
                                        onClearTranscript = viewModel::clearDictatedTranscript,
                                        onStartHoldRecording = viewModel::startDictationCapture,
                                        onStopHoldAndTranscribe = {
                                            viewModel.stopAndTranscribeDictation(
                                                language = prefs.dictationLanguageEnum,
                                                keepEnglishWordsInEnglish = prefs.keepEnglishWordsInEnglish,
                                            )
                                        },
                                        onUpdatePrefs = viewModel::updatePreferences,
                                        onNotifyMessage = { msg ->
                                            viewModel.emitMessage(msg, speakIfAutoRead = true)
                                        },
                                    )
                                }

                                AppDestination.CAPTIONS -> {
                                    LiveCaptionsScreen(
                                        prefs = prefs,
                                        isLiveCaptionsRunning = isLiveCaptionsRunning,
                                        hasScreenCapturePermission = hasScreenCapturePermission,
                                        captureModeLabel = captureModeLabel,
                                        lastCaptionError = lastCaptionError,
                                        latestCaption = latestCaption,
                                        captionHistory = captionHistory,
                                        subtitleCues = subtitleCues,
                                        isSubtitlePlaybackRunning = isSubtitlePlaybackRunning,
                                        subtitlePositionMs = subtitlePositionMs,
                                        subtitleOffsetMs = subtitleOffsetMs,
                                        isGeneratingSubtitles = isGeneratingSubtitles,
                                        subtitleProgressText = subtitleProgressText,
                                        onToggleLiveCaptions = ::toggleLiveCaptionsOverlay,
                                        onRequestInternalAudioCapture = {
                                            pendingOverlayMode = PendingOverlayRequest.LIVE_CAPTIONS
                                            launchScreenCapture()
                                        },
                                        onToggleSubtitlePlayback = ::toggleSubtitlePlaybackOverlay,
                                        onShiftSubtitleOffset = { deltaMs ->
                                            if (isSubtitlePlaybackRunning) {
                                                FloatingAvaOverlayService.shiftSubtitleOffset(context, deltaMs)
                                            } else {
                                                FloatingAvaStateHolder.shiftSubtitleOffset(deltaMs)
                                            }
                                        },
                                        onPickSubtitleFile = {
                                            subtitleFilePicker.launch(
                                                arrayOf("text/plain", "application/x-subrip", "text/vtt", "*/*")
                                            )
                                        },
                                        onPickMediaFileForWhisperHome = {
                                            mediaFilePicker.launch(arrayOf("video/*", "audio/*"))
                                        },
                                        onTranslateSubtitles = viewModel::translateLoadedSubtitles,
                                        onExportSrt = {
                                            srtExportLauncher.launch("ava_subtitles_${System.currentTimeMillis() % 10000}.srt")
                                        },
                                        onClearSubtitles = viewModel::clearLoadedSubtitles,
                                        onUpdatePrefs = viewModel::updatePreferences,
                                    )
                                }

                                AppDestination.LEXICON -> {
                                    LexiconScreen(
                                        lexiconState = lexiconState,
                                        isSaving = isSaving,
                                        onAddEntry = viewModel::addLexiconEntry,
                                        onDeleteEntry = viewModel::deleteLexiconEntry,
                                        onSeedStarters = viewModel::seedStarterLexicon,
                                    )
                                }

                                AppDestination.SETTINGS -> {
                                    SettingsScreen(
                                        prefs = prefs,
                                        speechState = speechState,
                                        persianPackStatus = persianPackStatus,
                                        isFloatingOverlayActive = isFloatingOverlayActive,
                                        onToggleFloatingOverlay = ::toggleFloatingScreenOverlay,
                                        onUpdatePrefs = viewModel::updatePreferences,
                                        onDownloadPersianPack = { viewModel.downloadPersianLanguagePack(silentOnError = false) },
                                        onDeletePersianPack = viewModel::deletePersianLanguagePack,
                                        onRefreshMallahyariRepos = viewModel::refreshMallahyariPackRepos,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
