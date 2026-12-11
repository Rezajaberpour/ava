package com.example.overlay

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.ScreenCapturePermissionActivity
import com.example.ai.AvaMultilingualAiEngine
import com.example.ai.PcmAudioRecorder
import com.example.ai.QuotaExhaustedException
import com.example.ai.ScreenTextExtractor
import com.example.captions.SubtitleCue
import com.example.captions.SubtitleParser
import com.example.data.AccessibilityPrefs
import com.example.data.AvaDatabase
import com.example.data.AvaLanguage
import com.example.data.CaptionSourceLanguage
import com.example.data.LocalPrefsDataStore
import com.example.data.OverlineCaptionItem
import com.example.speech.AndroidSpeechRecognizerBridge
import com.example.speech.AvaSpeechEngine
import com.example.ui.theme.AvaPersianRendering
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

object FloatingAvaStateHolder {
    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _hasScreenCapture = MutableStateFlow(false)
    val hasScreenCapture: StateFlow<Boolean> = _hasScreenCapture.asStateFlow()

    private val _isLiveCaptionsRunning = MutableStateFlow(false)
    val isLiveCaptionsRunning: StateFlow<Boolean> = _isLiveCaptionsRunning.asStateFlow()

    private val _captureModeLabel = MutableStateFlow("آماده")
    val captureModeLabel: StateFlow<String> = _captureModeLabel.asStateFlow()

    private val _lastCaptionError = MutableStateFlow<String?>(null)
    val lastCaptionError: StateFlow<String?> = _lastCaptionError.asStateFlow()

    private val _latestCaption = MutableStateFlow<OverlineCaptionItem?>(null)
    val latestCaption: StateFlow<OverlineCaptionItem?> = _latestCaption.asStateFlow()

    private val _captionHistory = MutableStateFlow<List<OverlineCaptionItem>>(emptyList())
    val captionHistory: StateFlow<List<OverlineCaptionItem>> = _captionHistory.asStateFlow()

    private val _subtitleCues = MutableStateFlow<List<SubtitleCue>>(emptyList())
    val subtitleCues: StateFlow<List<SubtitleCue>> = _subtitleCues.asStateFlow()

    private val _isSubtitlePlaybackRunning = MutableStateFlow(false)
    val isSubtitlePlaybackRunning: StateFlow<Boolean> = _isSubtitlePlaybackRunning.asStateFlow()

    private val _subtitlePositionMs = MutableStateFlow(0L)
    val subtitlePositionMs: StateFlow<Long> = _subtitlePositionMs.asStateFlow()

    private val _subtitleOffsetMs = MutableStateFlow(0L)
    val subtitleOffsetMs: StateFlow<Long> = _subtitleOffsetMs.asStateFlow()

    internal fun setRunning(running: Boolean) {
        _isRunning.value = running
    }

    internal fun setScreenCaptureActive(active: Boolean) {
        _hasScreenCapture.value = active
    }

    internal fun setLiveCaptionsRunning(running: Boolean) {
        _isLiveCaptionsRunning.value = running
    }

    internal fun setCaptureModeLabel(label: String) {
        _captureModeLabel.value = label
    }

    internal fun setLastCaptionError(error: String?) {
        _lastCaptionError.value = error
    }

    internal fun publishCaption(item: OverlineCaptionItem) {
        val prev = _latestCaption.value
        if (prev != null && prev.originalText == item.originalText && prev.translatedText == item.translatedText) {
            return
        }
        _lastCaptionError.value = null
        _latestCaption.value = item
        _captionHistory.value = (listOf(item) + _captionHistory.value).take(40)
    }

    fun clearCaptions() {
        _latestCaption.value = null
        _captionHistory.value = emptyList()
        _lastCaptionError.value = null
    }

    fun setSubtitleCues(cues: List<SubtitleCue>) {
        _subtitleCues.value = cues
        _subtitlePositionMs.value = 0L
        _subtitleOffsetMs.value = 0L
    }

    fun shiftSubtitleOffset(deltaMs: Long) {
        _subtitleOffsetMs.value = (_subtitleOffsetMs.value + deltaMs).coerceIn(-120_000L, 120_000L)
    }

    fun resetSubtitlePlaybackPosition() {
        _subtitlePositionMs.value = 0L
    }

    internal fun setSubtitlePlaybackState(running: Boolean, positionMs: Long = _subtitlePositionMs.value) {
        _isSubtitlePlaybackRunning.value = running
        _subtitlePositionMs.value = positionMs.coerceAtLeast(0L)
    }
}

/**
 * User-controlled floating overlay service providing:
 * 1) The compact 56dp floating circular button for reading visible screen text aloud
 * 2) Overline-style floating real-time AI captions & live translation directly over browser videos
 *    without tab switching or AccessibilityService
 * 3) WhisperHome synced .srt/.vtt movie subtitle overlay + Cilla Apps Persian subtitle dubbing.
 */
class FloatingAvaOverlayService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var windowManager: WindowManager? = null
    private var floatingButton: ImageView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var captionContainerView: LinearLayout? = null
    private var captionHeaderBadge: TextView? = null
    private var captionTranslatedText: TextView? = null
    private var captionOriginalText: TextView? = null
    private var captionPauseBtn: TextView? = null
    private var subtitleControlsRow: LinearLayout? = null
    private var subtitleSyncClockText: TextView? = null

    private var speechEngine: AvaSpeechEngine? = null
    private var captionSpeechBridge: AndroidSpeechRecognizerBridge? = null
    private var localPrefsDataStore: LocalPrefsDataStore? = null

    private var mediaProjection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null

    private var activeReadJob: Job? = null
    private var liveCaptionsJob: Job? = null
    private var subtitlePlaybackJob: Job? = null
    private var isBusyExtracting = false
    private var isCaptionPaused = false
    private var lastDubbedText = ""
    @Volatile
    private var isContinuousSpeechFallbackActive = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        speechEngine = AvaSpeechEngine(applicationContext)
        captionSpeechBridge = AndroidSpeechRecognizerBridge(applicationContext)
        localPrefsDataStore = LocalPrefsDataStore(applicationContext)
        createNotificationChannel()

        serviceScope.launch {
            speechEngine?.state?.collect { speech ->
                updateBubbleVisual(isSpeaking = speech.isSpeaking, isExtracting = isBusyExtracting)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopAllAndStopSelf()
                return START_NOT_STICKY
            }

            ACTION_STOP_READER_BUBBLE -> {
                detachFloatingBubble()
                FloatingAvaStateHolder.setRunning(false)
                if (!FloatingAvaStateHolder.isLiveCaptionsRunning.value &&
                    !FloatingAvaStateHolder.isSubtitlePlaybackRunning.value
                ) {
                    stopAllAndStopSelf()
                    return START_NOT_STICKY
                }
                return START_STICKY
            }

            ACTION_STOP_LIVE_CAPTIONS -> {
                stopLiveCaptionsInternal()
                if (!FloatingAvaStateHolder.isRunning.value &&
                    !FloatingAvaStateHolder.isSubtitlePlaybackRunning.value
                ) {
                    stopAllAndStopSelf()
                    return START_NOT_STICKY
                }
                return START_STICKY
            }

            ACTION_STOP_SUBTITLE_PLAYBACK -> {
                stopSubtitlePlaybackInternal()
                if (!FloatingAvaStateHolder.isRunning.value &&
                    !FloatingAvaStateHolder.isLiveCaptionsRunning.value
                ) {
                    stopAllAndStopSelf()
                    return START_NOT_STICKY
                }
                return START_STICKY
            }

            ACTION_SHIFT_SUBTITLE_OFFSET -> {
                val delta = intent.getLongExtra(EXTRA_SUBTITLE_DELTA_MS, 0L)
                FloatingAvaStateHolder.shiftSubtitleOffset(delta)
                updateSubtitleClockLabel()
                return START_STICKY
            }

            ACTION_START_SUBTITLE_PLAYBACK -> {
                ensureForeground(withMediaProjectionType = mediaProjection != null)
                startSubtitlePlaybackLoop()
                return START_STICKY
            }

            ACTION_READ_NOW -> {
                ensureForeground(withMediaProjectionType = mediaProjection != null)
                FloatingAvaStateHolder.setRunning(true)
                ensureFloatingBubbleAttached()
                onBubbleTapped()
                return START_STICKY
            }

            ACTION_START_WITH_PROJECTION -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val projectionData = extractProjectionIntent(intent)
                val readImmediately = intent.getBooleanExtra(EXTRA_READ_IMMEDIATELY, false)

                if (resultCode == Activity.RESULT_OK && projectionData != null) {
                    ensureForeground(withMediaProjectionType = true)
                    initMediaProjection(resultCode, projectionData)
                    if (Settings.canDrawOverlays(this)) {
                        FloatingAvaStateHolder.setRunning(true)
                        ensureFloatingBubbleAttached(showToastIfMissing = false)
                    } else {
                        FloatingAvaStateHolder.setRunning(false)
                    }
                    if (readImmediately) {
                        serviceScope.launch {
                            delay(420L)
                            readVisibleScreenNow()
                        }
                    }
                } else {
                    ensureForeground(withMediaProjectionType = false)
                    if (Settings.canDrawOverlays(this)) {
                        FloatingAvaStateHolder.setRunning(true)
                        ensureFloatingBubbleAttached(showToastIfMissing = true)
                    } else {
                        FloatingAvaStateHolder.setRunning(false)
                    }
                }
                return START_STICKY
            }

            ACTION_START_LIVE_CAPTIONS -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val projectionData = extractProjectionIntent(intent)
                if (resultCode == Activity.RESULT_OK && projectionData != null) {
                    ensureForeground(withMediaProjectionType = true)
                    initMediaProjection(resultCode, projectionData)
                    startLiveCaptionsLoop()
                } else if (mediaProjection != null) {
                    ensureForeground(withMediaProjectionType = true)
                    startLiveCaptionsLoop()
                } else {
                    ensureForeground(withMediaProjectionType = false)
                    startLiveCaptionsLoop()
                }
                return START_STICKY
            }

            else -> {
                ensureForeground(withMediaProjectionType = mediaProjection != null)
                FloatingAvaStateHolder.setRunning(true)
                ensureFloatingBubbleAttached()
                return START_STICKY
            }
        }
    }

    private fun extractProjectionIntent(intent: Intent): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_PROJECTION_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_PROJECTION_DATA)
        }
    }

    private fun ensureForeground(withMediaProjectionType: Boolean) {
        val notification = buildNotification()
        val hasMicPerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            if (withMediaProjectionType) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            if (hasMicPerm) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            type
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (withMediaProjectionType) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
        } else {
            0
        }

        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start foreground with type=$fgsType", e)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            }
        }
    }

    private fun initMediaProjection(resultCode: Int, data: Intent) {
        releaseMediaProjection()
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager ?: return
        val projection = manager.getMediaProjection(resultCode, data) ?: return
        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                mainHandler.post {
                    mediaProjection = null
                    projectionCallback = null
                    FloatingAvaStateHolder.setScreenCaptureActive(false)
                }
            }
        }
        projection.registerCallback(callback, mainHandler)
        mediaProjection = projection
        projectionCallback = callback
        FloatingAvaStateHolder.setScreenCaptureActive(true)
    }

    private fun releaseMediaProjection() {
        projectionCallback?.let { cb ->
            runCatching { mediaProjection?.unregisterCallback(cb) }
        }
        runCatching { mediaProjection?.stop() }
        projectionCallback = null
        mediaProjection = null
        FloatingAvaStateHolder.setScreenCaptureActive(false)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun ensureFloatingBubbleAttached(showToastIfMissing: Boolean = true) {
        if (floatingButton != null) return
        if (!Settings.canDrawOverlays(this)) {
            if (showToastIfMissing) {
                Toast.makeText(this, "لطفاً مجوز نمایش روی سایر برنامه‌ها را فعال کنید.", Toast.LENGTH_SHORT).show()
            }
            FloatingAvaStateHolder.setRunning(false)
            return
        }

        val density = resources.displayMetrics.density
        val sizePx = (52f * density).roundToInt()
        val padPx = (13f * density).roundToInt()

        val statusBarResId = resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusBarHeightPx = if (statusBarResId > 0) {
            resources.getDimensionPixelSize(statusBarResId)
        } else {
            (28f * density).roundToInt()
        }

        val button = ImageView(this).apply {
            setImageResource(R.drawable.ic_ava_speak_overlay)
            setPadding(padPx, padPx, padPx, padPx)
            contentDescription = "دکمه شناور خواندن صفحه آوا"
            elevation = 12f * density
            background = createCircleBackground(colorHex = 0xFF0F5257.toInt(), strokeColorHex = 0xFFFFFFFF.toInt(), density = density)
        }

        val windowType = overlayWindowType()
        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = (14f * density).roundToInt()
            y = statusBarHeightPx + (8f * density).roundToInt()
        }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var initialX = 0
        var initialY = 0
        var downRawX = 0f
        var downRawY = 0f
        var moved = false
        var longPressed = false
        val longPressRunnable = Runnable {
            longPressed = true
            Toast.makeText(this, "دکمه شناور آوا غیرفعال شد.", Toast.LENGTH_SHORT).show()
            detachFloatingBubble()
            FloatingAvaStateHolder.setRunning(false)
            if (!FloatingAvaStateHolder.isLiveCaptionsRunning.value &&
                !FloatingAvaStateHolder.isSubtitlePlaybackRunning.value
            ) {
                stopAllAndStopSelf()
            }
        }

        button.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    downRawX = event.rawX
                    downRawY = event.rawY
                    moved = false
                    longPressed = false
                    mainHandler.postDelayed(longPressRunnable, 750L)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).roundToInt()
                    val dy = (event.rawY - downRawY).roundToInt()
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        moved = true
                        mainHandler.removeCallbacks(longPressRunnable)
                    }
                    if (moved) {
                        params.x = initialX + dx
                        params.y = initialY + dy
                        runCatching { windowManager?.updateViewLayout(button, params) }
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    if (!moved && !longPressed) {
                        onBubbleTapped()
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    true
                }

                else -> false
            }
        }

        floatingButton = button
        layoutParams = params
        runCatching {
            windowManager?.addView(button, params)
        }.onFailure { e ->
            Log.e(TAG, "Failed adding floating bubble view", e)
            floatingButton = null
        }
    }

    private fun detachFloatingBubble() {
        floatingButton?.let { btn ->
            runCatching { windowManager?.removeView(btn) }
        }
        floatingButton = null
    }

    // ==================== Overline + WhisperHome Floating Captions ====================

    @SuppressLint("ClickableViewAccessibility")
    private fun ensureCaptionOverlayAttached(
        badgeText: String,
        showSyncControls: Boolean = false,
    ) {
        if (captionContainerView != null) {
            captionHeaderBadge?.text = AvaPersianRendering.formatMixedRtlText(badgeText)
            subtitleControlsRow?.visibility = if (showSyncControls) View.VISIBLE else View.GONE
            updateSubtitleClockLabel()
            return
        }
        if (!Settings.canDrawOverlays(this)) return

        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).roundToInt()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(14), dp(10), dp(14), dp(12))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(Color.argb(232, 14, 22, 27))
                setStroke(dp(1), Color.argb(135, 128, 222, 234))
            }
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(4) }
        }

        val badge = TextView(this).apply {
            text = AvaPersianRendering.formatMixedRtlText(badgeText)
            setTextColor(Color.parseColor("#80DEEA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            AvaPersianRendering.applyPersianScriptFallback(this, this@FloatingAvaOverlayService, bold = true)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        captionHeaderBadge = badge

        val pauseBtn = TextView(this).apply {
            text = "توقف موقت"
            setTextColor(Color.parseColor("#FFE082"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            AvaPersianRendering.applyPersianScriptFallback(this, this@FloatingAvaOverlayService, bold = true)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setOnClickListener {
                isCaptionPaused = !isCaptionPaused
                if (isCaptionPaused) {
                    stopContinuousSpeechFallback()
                }
                text = if (isCaptionPaused) "ادامه" else "توقف موقت"
            }
        }
        captionPauseBtn = pauseBtn

        val closeBtn = TextView(this).apply {
            text = "✕ بستن"
            setTextColor(Color.parseColor("#FFAB91"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            AvaPersianRendering.applyPersianScriptFallback(this, this@FloatingAvaOverlayService, bold = true)
            setPadding(dp(8), dp(4), dp(4), dp(4))
            setOnClickListener {
                stopLiveCaptionsInternal()
                stopSubtitlePlaybackInternal()
                if (!FloatingAvaStateHolder.isRunning.value) {
                    stopAllAndStopSelf()
                }
            }
        }

        headerRow.addView(badge)
        headerRow.addView(pauseBtn)
        headerRow.addView(closeBtn)

        val translatedTv = TextView(this).apply {
            text = "در حال آماده‌سازی زیرنویس..."
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            AvaPersianRendering.applyPersianScriptFallback(this, this@FloatingAvaOverlayService, bold = true)
        }
        captionTranslatedText = translatedTv

        val originalTv = TextView(this).apply {
            text = ""
            setTextColor(Color.parseColor("#B0BEC5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            AvaPersianRendering.applyPersianScriptFallback(this, this@FloatingAvaOverlayService, bold = false)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4) }
        }
        captionOriginalText = originalTv

        val syncRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = if (showSyncControls) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) }
        }

        fun makeSyncChip(label: String, colorHex: Int, onTap: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                setTextColor(colorHex)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                AvaPersianRendering.applyPersianScriptFallback(this, this@FloatingAvaOverlayService, bold = true)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(10).toFloat()
                    setColor(Color.argb(60, 255, 255, 255))
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = dp(6) }
                setOnClickListener { onTap() }
            }
        }

        val clockTv = TextView(this).apply {
            text = "00:00"
            setTextColor(Color.parseColor("#CFD8DC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            AvaPersianRendering.applyPersianScriptFallback(this, this@FloatingAvaOverlayService, bold = false)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        subtitleSyncClockText = clockTv

        syncRow.addView(makeSyncChip("-۱ ثانیه", Color.parseColor("#80CBC4")) {
            FloatingAvaStateHolder.shiftSubtitleOffset(-1000L)
            updateSubtitleClockLabel()
        })
        syncRow.addView(makeSyncChip("+۱ ثانیه", Color.parseColor("#80CBC4")) {
            FloatingAvaStateHolder.shiftSubtitleOffset(1000L)
            updateSubtitleClockLabel()
        })
        syncRow.addView(makeSyncChip("از ابتدا", Color.parseColor("#FFE082")) {
            FloatingAvaStateHolder.resetSubtitlePlaybackPosition()
            lastDubbedText = ""
            updateSubtitleClockLabel()
        })
        syncRow.addView(clockTv)
        subtitleControlsRow = syncRow

        container.addView(headerRow)
        container.addView(translatedTv)
        container.addView(originalTv)
        container.addView(syncRow)

        val displayWidth = resources.displayMetrics.widthPixels
        val boxWidth = (displayWidth - dp(24)).coerceAtMost(dp(560))

        val params = WindowManager.LayoutParams(
            boxWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = 0
            y = dp(92)
        }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var initY = 0
        var downRawY = 0f
        container.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initY = params.y
                    downRawY = event.rawY
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dy = (downRawY - event.rawY).roundToInt()
                    if (abs(dy) > touchSlop) {
                        params.y = (initY + dy).coerceAtLeast(dp(24))
                        runCatching { windowManager?.updateViewLayout(container, params) }
                    }
                    true
                }

                else -> false
            }
        }

        captionContainerView = container
        runCatching {
            windowManager?.addView(container, params)
        }.onFailure { e ->
            Log.e(TAG, "Failed adding caption overlay", e)
            captionContainerView = null
        }
    }

    private fun startLiveCaptionsLoop() {
        if (!Settings.canDrawOverlays(this)) {
            val msg = "برای نمایش زیرنویس روی ویدیو، مجوز «نمایش روی برنامه‌ها» لازم است."
            FloatingAvaStateHolder.setLastCaptionError(msg)
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            return
        }

        stopSubtitlePlaybackInternal()
        isCaptionPaused = false
        captionPauseBtn?.text = "توقف موقت"
        lastDubbedText = ""
        stopContinuousSpeechFallback()
        FloatingAvaStateHolder.setLiveCaptionsRunning(true)
        FloatingAvaStateHolder.setLastCaptionError(null)

        liveCaptionsJob?.cancel()
        liveCaptionsJob = serviceScope.launch {
            val initialPrefs = runCatching { localPrefsDataStore?.prefsFlow?.first() }.getOrNull() ?: AccessibilityPrefs()
            ensureCaptionOverlayAttached(
                badgeText = "Overline • ${initialPrefs.captionSourceLanguageEnum.labelFa} ← ${initialPrefs.captionTargetLanguageEnum.nativeName}",
                showSyncControls = false,
            )

            var lastFramePollMs = 0L
            var lastFrameHash = 0L

            while (isActive && FloatingAvaStateHolder.isLiveCaptionsRunning.value) {
                if (isCaptionPaused) {
                    FloatingAvaStateHolder.setCaptureModeLabel("مکث موقت")
                    delay(450L)
                    continue
                }

                val prefs = runCatching { localPrefsDataStore?.prefsFlow?.first() }.getOrNull() ?: AccessibilityPrefs()
                val sourceLang = prefs.captionSourceLanguageEnum
                val targetLang = prefs.captionTargetLanguageEnum
                val showDual = prefs.showDualCaptions
                val dubAloud = prefs.dubSubtitlesAloud
                captionHeaderBadge?.text = AvaPersianRendering.formatMixedRtlText(
                    "Overline • ${sourceLang.labelFa} ← ${targetLang.nativeName}"
                )

                val hasMicPerm = ContextCompat.checkSelfPermission(
                    this@FloatingAvaOverlayService,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                val proj = mediaProjection
                val sourceAva = sourceLang.toAvaLanguageOrNull()
                val directSpeechMatchesTarget = sourceAva == targetLang
                val cloudAvailable = isNetworkAvailable() && !AvaMultilingualAiEngine.isCloudQuotaExhausted()
                val speechRecognizerReady = AndroidSpeechRecognizerBridge.isAvailable(this@FloatingAvaOverlayService)

                // Priority 1: If Screen/MediaProjection + RECORD_AUDIO + Android Q+, ALWAYS attempt
                // internal playback audio capture + smart frame-delta OCR so movies work reliably
                // even after silent pauses (never lock out MediaProjection!).
                if (proj != null && hasMicPerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && cloudAvailable) {
                    stopContinuousSpeechFallback()
                    FloatingAvaStateHolder.setCaptureModeLabel("ضبط صدای داخلی فیلم و تشخیص زیرنویس صفحه")
                    val (wav, detectedSpeech) = withContext(Dispatchers.IO) {
                        runCatching {
                            PcmAudioRecorder.capturePlaybackWindowWav(proj, durationMillis = 3200L)
                        }.getOrDefault(ByteArray(0) to false)
                    }

                    var frameBitmap: Bitmap? = null
                    val now = System.currentTimeMillis()
                    if (!detectedSpeech && (now - lastFramePollMs >= 4200L)) {
                        lastFramePollMs = now
                        captionContainerView?.visibility = View.INVISIBLE
                        floatingButton?.visibility = View.INVISIBLE
                        delay(50L)
                        val candidate = withContext(Dispatchers.Default) {
                            captureSingleScreenBitmap(proj)
                        }
                        captionContainerView?.visibility = View.VISIBLE
                        floatingButton?.visibility = View.VISIBLE

                        if (candidate != null) {
                            val newHash = computeBottomSubtitleHash(candidate)
                            if (newHash != lastFrameHash) {
                                lastFrameHash = newHash
                                frameBitmap = candidate
                            } else {
                                candidate.recycle()
                            }
                        }
                    }

                    if (!detectedSpeech && frameBitmap == null) {
                        if (FloatingAvaStateHolder.latestCaption.value == null) {
                            captionTranslatedText?.text = "در حال گوش دادن به صدای فیلم و بررسی زیرنویس تصویر..."
                        }
                        delay(350L)
                        continue
                    }

                    val captionResult = withContext(Dispatchers.IO) {
                        AvaMultilingualAiEngine.generateLiveCaptionAndTranslation(
                            audioWavBytes = if (detectedSpeech) wav else null,
                            videoFrameBitmap = frameBitmap,
                            sourceLanguage = sourceLang,
                            targetLanguage = targetLang,
                        )
                    }
                    frameBitmap?.recycle()

                    var hitQuotaError = false
                    captionResult.onSuccess { item ->
                        if (item != null && item.translatedText.isNotBlank()) {
                            publishToOverlayAndHistory(item, showDual = showDual, dubAloud = dubAloud, prefs = prefs)
                        }
                    }.onFailure { err ->
                        Log.w(TAG, "Playback/screen caption cycle failed", err)
                        val friendly = AvaMultilingualAiEngine.toFriendlyPersianError(err)
                        FloatingAvaStateHolder.setLastCaptionError(friendly)
                        captionTranslatedText?.text = friendly
                        if (err is QuotaExhaustedException) {
                            hitQuotaError = true
                        }
                    }

                    if (!hitQuotaError) {
                        delay(350L)
                        continue
                    }
                }

                // Priority 2: On-device continuous SpeechRecognizer (works without MediaProjection,
                // or when same-language / offline / cloud quota reached).
                if (hasMicPerm && speechRecognizerReady &&
                    (proj == null || directSpeechMatchesTarget || !cloudAvailable)
                ) {
                    FloatingAvaStateHolder.setCaptureModeLabel(
                        if (proj == null) "میکروفون زنده دستگاه (بدون صدای داخلی)" else "تشخیص زنده روی دستگاه"
                    )
                    val effectiveLocale = when (sourceLang) {
                        CaptionSourceLanguage.AUTO -> targetLang.bcp47
                        else -> sourceLang.speechLocaleTag
                    }
                    val effectiveHint = sourceAva ?: targetLang
                    if (!isContinuousSpeechFallbackActive) {
                        startContinuousSpeechFallback(
                            localeTag = effectiveLocale,
                            sourceHint = effectiveHint,
                            targetLanguage = targetLang,
                            showDual = showDual,
                        )
                    } else {
                        captionSpeechBridge?.updateContinuousLanguage(effectiveLocale, effectiveHint)
                    }
                    delay(1000L)
                    continue
                }

                // Priority 3: Screen frame OCR fallback when mic is denied but MediaProjection + Internet exist
                if (proj != null && cloudAvailable) {
                    stopContinuousSpeechFallback()
                    FloatingAvaStateHolder.setCaptureModeLabel("تشخیص متن/زیرنویس روی تصویر ویدیو")
                    val now = System.currentTimeMillis()
                    if (now - lastFramePollMs >= 4200L) {
                        lastFramePollMs = now
                        captionContainerView?.visibility = View.INVISIBLE
                        floatingButton?.visibility = View.INVISIBLE
                        delay(50L)
                        val candidate = withContext(Dispatchers.Default) {
                            captureSingleScreenBitmap(proj)
                        }
                        captionContainerView?.visibility = View.VISIBLE
                        floatingButton?.visibility = View.VISIBLE

                        if (candidate != null) {
                            val newHash = computeBottomSubtitleHash(candidate)
                            if (newHash != lastFrameHash) {
                                lastFrameHash = newHash
                                val res = withContext(Dispatchers.IO) {
                                    AvaMultilingualAiEngine.generateLiveCaptionAndTranslation(
                                        audioWavBytes = null,
                                        videoFrameBitmap = candidate,
                                        sourceLanguage = sourceLang,
                                        targetLanguage = targetLang,
                                    )
                                }
                                candidate.recycle()
                                res.onSuccess { item ->
                                    if (item != null && item.translatedText.isNotBlank()) {
                                        publishToOverlayAndHistory(item, showDual = showDual, dubAloud = dubAloud, prefs = prefs)
                                    }
                                }.onFailure { err ->
                                    val friendly = AvaMultilingualAiEngine.toFriendlyPersianError(err)
                                    FloatingAvaStateHolder.setLastCaptionError(friendly)
                                    captionTranslatedText?.text = friendly
                                }
                            } else {
                                candidate.recycle()
                            }
                        }
                    }
                    delay(900L)
                    continue
                }

                // Nothing runnable yet: explain clearly what permission/connection is missing
                stopContinuousSpeechFallback()
                val blocker = when {
                    !hasMicPerm && proj == null ->
                        "برای فعال‌سازی زیرنویس زنده، مجوز میکروفون یا ضبط صفحه را تأیید کنید یا فایل زیرنویس SRT باز کنید."
                    !cloudAvailable ->
                        "اتصال اینترنت برقرار نیست؛ می‌توانید از فایل زیرنویس SRT استفاده کنید یا موتور گفتار دستگاه را نصب کنید."
                    else ->
                        "سرویس تشخیص گفتار در دستگاه پیدا نشد. می‌توانید فایل SRT باز کنید."
                }
                FloatingAvaStateHolder.setCaptureModeLabel("منتظر مجوز یا اتصال")
                FloatingAvaStateHolder.setLastCaptionError(blocker)
                captionTranslatedText?.text = blocker
                delay(2000L)
            }
            stopContinuousSpeechFallback()
            FloatingAvaStateHolder.setCaptureModeLabel("آماده")
        }
    }

    private fun startSubtitlePlaybackLoop() {
        if (!Settings.canDrawOverlays(this)) {
            val msg = "برای نمایش زیرنویس روی فیلم، مجوز «نمایش روی برنامه‌ها» لازم است."
            FloatingAvaStateHolder.setLastCaptionError(msg)
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            return
        }
        val initialCues = FloatingAvaStateHolder.subtitleCues.value
        if (initialCues.isEmpty()) {
            Toast.makeText(this, "ابتدا فایل زیرنویس SRT را باز کنید یا از ویدیو بسازید.", Toast.LENGTH_SHORT).show()
            return
        }

        stopLiveCaptionsInternal()
        isCaptionPaused = false
        captionPauseBtn?.text = "توقف موقت"
        lastDubbedText = ""
        FloatingAvaStateHolder.setSubtitlePlaybackState(running = true)
        FloatingAvaStateHolder.setCaptureModeLabel("پخش زیرنویس هماهنگ فیلم (SRT)")

        subtitlePlaybackJob?.cancel()
        subtitlePlaybackJob = serviceScope.launch {
            ensureCaptionOverlayAttached(
                badgeText = "WhisperHome • زیرنویس هماهنگ فیلم",
                showSyncControls = true,
            )

            var lastCueShown: SubtitleCue? = null
            var lastTickMs = System.currentTimeMillis()

            while (isActive && FloatingAvaStateHolder.isSubtitlePlaybackRunning.value) {
                val now = System.currentTimeMillis()
                val delta = (now - lastTickMs).coerceIn(0L, 1000L)
                lastTickMs = now

                val cues = FloatingAvaStateHolder.subtitleCues.value
                if (cues.isEmpty()) break

                var posMs = FloatingAvaStateHolder.subtitlePositionMs.value
                if (!isCaptionPaused) {
                    posMs += delta
                    FloatingAvaStateHolder.setSubtitlePlaybackState(running = true, positionMs = posMs)
                }

                val offsetMs = FloatingAvaStateHolder.subtitleOffsetMs.value
                val effectiveMs = (posMs + offsetMs).coerceAtLeast(0L)
                val totalEndMs = cues.lastOrNull()?.endMs ?: 0L

                captionHeaderBadge?.text = AvaPersianRendering.formatMixedRtlText(
                    "WhisperHome • ${SubtitleParser.formatShortClock(effectiveMs)} / ${SubtitleParser.formatShortClock(totalEndMs)}"
                )
                updateSubtitleClockLabel()

                val prefs = runCatching { localPrefsDataStore?.prefsFlow?.first() }.getOrNull() ?: AccessibilityPrefs()
                val cue = SubtitleParser.findCueAt(cues, effectiveMs)

                if (cue != null) {
                    val primaryText = cue.translatedText.ifBlank { cue.text }
                    val secondaryText = if (prefs.showDualCaptions && cue.translatedText.isNotBlank() && cue.text != cue.translatedText) {
                        cue.text
                    } else {
                        ""
                    }
                    captionTranslatedText?.text = AvaPersianRendering.formatMixedRtlText(primaryText)
                    if (secondaryText.isNotBlank()) {
                        captionOriginalText?.text = AvaPersianRendering.formatMixedRtlText(secondaryText)
                        captionOriginalText?.visibility = View.VISIBLE
                    } else {
                        captionOriginalText?.visibility = View.GONE
                    }

                    if (cue != lastCueShown) {
                        lastCueShown = cue
                        val item = OverlineCaptionItem(
                            originalText = cue.text,
                            translatedText = primaryText,
                            detectedLanguage = "SRT",
                            targetLanguage = prefs.captionTargetLanguageEnum,
                        )
                        FloatingAvaStateHolder.publishCaption(item)
                        if (prefs.dubSubtitlesAloud && !isCaptionPaused) {
                            dubCaptionAloud(primaryText, prefs)
                        }
                    }
                } else if (effectiveMs > totalEndMs + 2000L) {
                    captionTranslatedText?.text = "پایان زیرنویس فایل فیلم (برای تکرار «از ابتدا» را بزنید)"
                    captionOriginalText?.visibility = View.GONE
                } else {
                    captionTranslatedText?.text = "..."
                    captionOriginalText?.visibility = View.GONE
                }

                delay(250L)
            }
            FloatingAvaStateHolder.setSubtitlePlaybackState(running = false)
            FloatingAvaStateHolder.setCaptureModeLabel("آماده")
        }
    }

    private fun updateSubtitleClockLabel() {
        val pos = FloatingAvaStateHolder.subtitlePositionMs.value
        val offset = FloatingAvaStateHolder.subtitleOffsetMs.value
        val offsetSec = offset / 1000L
        val offsetStr = when {
            offsetSec > 0 -> " (+${offsetSec}s)"
            offsetSec < 0 -> " (${offsetSec}s)"
            else -> ""
        }
        subtitleSyncClockText?.text = "${SubtitleParser.formatShortClock((pos + offset).coerceAtLeast(0L))}$offsetStr"
    }

    private fun startContinuousSpeechFallback(
        localeTag: String,
        sourceHint: AvaLanguage,
        targetLanguage: AvaLanguage,
        showDual: Boolean,
    ) {
        isContinuousSpeechFallbackActive = true
        captionSpeechBridge?.startContinuousCaptions(
            localeTag = localeTag,
            languageHint = sourceHint,
            onPartial = { partial ->
                if (!isCaptionPaused) {
                    captionTranslatedText?.text = AvaPersianRendering.formatMixedRtlText(partial)
                }
            },
            onFinal = { finalText ->
                if (isCaptionPaused || finalText.isBlank()) return@startContinuousCaptions
                serviceScope.launch {
                    val prefs = runCatching { localPrefsDataStore?.prefsFlow?.first() }.getOrNull() ?: AccessibilityPrefs()
                    if (sourceHint == targetLanguage) {
                        val item = OverlineCaptionItem(
                            originalText = finalText,
                            translatedText = finalText,
                            detectedLanguage = sourceHint.nativeName,
                            targetLanguage = targetLanguage,
                        )
                        publishToOverlayAndHistory(
                            item = item,
                            showDual = showDual,
                            dubAloud = prefs.dubSubtitlesAloud,
                            prefs = prefs,
                        )
                    } else {
                        val translated = withContext(Dispatchers.IO) {
                            AvaMultilingualAiEngine.translateTextOnce(
                                text = finalText,
                                sourceLanguage = sourceHint,
                                targetLanguage = targetLanguage,
                            ).getOrNull()
                        }
                        val displayTranslated = translated?.takeIf { it.isNotBlank() } ?: finalText
                        val item = OverlineCaptionItem(
                            originalText = finalText,
                            translatedText = displayTranslated,
                            detectedLanguage = sourceHint.nativeName,
                            targetLanguage = targetLanguage,
                        )
                        publishToOverlayAndHistory(
                            item = item,
                            showDual = showDual,
                            dubAloud = prefs.dubSubtitlesAloud,
                            prefs = prefs,
                        )
                    }
                }
            },
            onError = { errMsg ->
                isContinuousSpeechFallbackActive = false
                FloatingAvaStateHolder.setLastCaptionError(errMsg)
                captionTranslatedText?.text = errMsg
            },
        )
    }

    private fun stopContinuousSpeechFallback() {
        isContinuousSpeechFallbackActive = false
        captionSpeechBridge?.stop()
    }

    private fun publishToOverlayAndHistory(
        item: OverlineCaptionItem,
        showDual: Boolean,
        dubAloud: Boolean,
        prefs: AccessibilityPrefs,
    ) {
        FloatingAvaStateHolder.publishCaption(item)
        captionTranslatedText?.text = AvaPersianRendering.formatMixedRtlText(item.translatedText)
        if (showDual && item.originalText.isNotBlank() && item.originalText != item.translatedText) {
            captionOriginalText?.text = AvaPersianRendering.formatMixedRtlText(item.originalText)
            captionOriginalText?.visibility = View.VISIBLE
        } else {
            captionOriginalText?.visibility = View.GONE
        }
        if (dubAloud) {
            dubCaptionAloud(item.translatedText, prefs)
        }
    }

    private fun dubCaptionAloud(text: String, prefs: AccessibilityPrefs) {
        val clean = text.trim()
        if (clean.isBlank() || clean == lastDubbedText) return
        lastDubbedText = clean
        speechEngine?.speakBlocks(
            groupUtteranceId = "cilla_dub_${System.currentTimeMillis()}",
            blocks = listOf(clean),
            lexicon = emptyList(),
            speechRate = (prefs.speechRate * 1.08).coerceIn(0.6, 2.4).toFloat(),
            speechPitch = prefs.speechPitch.toFloat(),
            fluentPauseMode = false,
            bilingualAutoDetect = prefs.bilingualAutoDetect,
            normalizeNumbersAndTime = prefs.normalizePersianNumbersAndTime,
            voicePersona = prefs.voicePersonaEnum,
        )
    }

    private fun stopLiveCaptionsInternal() {
        liveCaptionsJob?.cancel()
        liveCaptionsJob = null
        stopContinuousSpeechFallback()
        FloatingAvaStateHolder.setLiveCaptionsRunning(false)
        if (!FloatingAvaStateHolder.isSubtitlePlaybackRunning.value) {
            detachCaptionOverlay()
            FloatingAvaStateHolder.setCaptureModeLabel("آماده")
        }
    }

    private fun stopSubtitlePlaybackInternal() {
        subtitlePlaybackJob?.cancel()
        subtitlePlaybackJob = null
        FloatingAvaStateHolder.setSubtitlePlaybackState(running = false)
        if (!FloatingAvaStateHolder.isLiveCaptionsRunning.value) {
            detachCaptionOverlay()
            FloatingAvaStateHolder.setCaptureModeLabel("آماده")
        }
    }

    private fun detachCaptionOverlay() {
        captionContainerView?.let { v ->
            runCatching { windowManager?.removeView(v) }
        }
        captionContainerView = null
        captionHeaderBadge = null
        captionTranslatedText = null
        captionOriginalText = null
        captionPauseBtn = null
        subtitleControlsRow = null
        subtitleSyncClockText = null
    }

    private fun computeBottomSubtitleHash(bitmap: Bitmap): Long {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return 0L
        val yStart = (h * 60) / 100
        var hash = -3750763034362895579L // FNV-1a offset basis
        val stepX = (w / 48).coerceAtLeast(4)
        val stepY = (h / 48).coerceAtLeast(4)
        var y = yStart
        while (y < h) {
            var x = 0
            while (x < w) {
                val px = bitmap.getPixel(x, y)
                val r = (px ushr 16) and 0xFF
                val g = (px ushr 8) and 0xFF
                val b = px and 0xFF
                val lumaBucket = ((r * 3 + g * 6 + b) / 10) ushr 4
                hash = (hash xor lumaBucket.toLong()) * 1099511628211L
                x += stepX
            }
            y += stepY
        }
        return hash
    }

    private fun overlayWindowType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private fun updateBubbleVisual(isSpeaking: Boolean, isExtracting: Boolean) {
        val btn = floatingButton ?: return
        val density = resources.displayMetrics.density
        val color = when {
            isSpeaking -> 0xFFD97706.toInt()
            isExtracting -> 0xFF0B7285.toInt()
            else -> 0xFF0F5257.toInt()
        }
        btn.background = createCircleBackground(colorHex = color, strokeColorHex = 0xFFFFFFFF.toInt(), density = density)
        btn.alpha = if (isExtracting) 0.82f else 0.96f
    }

    private fun createCircleBackground(colorHex: Int, strokeColorHex: Int, density: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(colorHex)
            setStroke((2f * density).roundToInt(), strokeColorHex)
        }
    }

    private fun onBubbleTapped() {
        val engine = speechEngine ?: return
        if (engine.state.value.isSpeaking || isBusyExtracting) {
            activeReadJob?.cancel()
            isBusyExtracting = false
            engine.stop()
            updateBubbleVisual(isSpeaking = false, isExtracting = false)
            return
        }

        if (mediaProjection != null) {
            readVisibleScreenNow()
        } else {
            startActivity(ScreenCapturePermissionActivity.createIntent(this, readAfterGrant = true))
        }
    }

    private fun readVisibleScreenNow() {
        val projection = mediaProjection
        if (projection == null) {
            startActivity(ScreenCapturePermissionActivity.createIntent(this, readAfterGrant = true))
            return
        }

        activeReadJob?.cancel()
        activeReadJob = serviceScope.launch {
            isBusyExtracting = true
            updateBubbleVisual(isSpeaking = false, isExtracting = true)
            try {
                floatingButton?.visibility = View.INVISIBLE
                delay(70L)
                val bitmap = withContext(Dispatchers.Default) {
                    captureSingleScreenBitmap(projection)
                }
                floatingButton?.visibility = View.VISIBLE

                if (bitmap == null) {
                    speakQuickNotice("امکان تصویربرداری از صفحه فراهم نشد. دوباره تلاش کنید.")
                    return@launch
                }

                val extractedText = if (isNetworkAvailable()) {
                    val result = ScreenTextExtractor.extractVisibleText(bitmap)
                    bitmap.recycle()
                    result.getOrElse {
                        Log.w(TAG, "Cloud OCR failed, trying clipboard fallback", it)
                        readClipboardText().also { clip ->
                            if (clip.isBlank()) {
                                speakQuickNotice("دریافت متن صفحه با خطا مواجه شد. اتصال اینترنت را بررسی کنید.")
                                return@launch
                            }
                        }
                    }
                } else {
                    bitmap.recycle()
                    val clip = readClipboardText()
                    if (clip.isBlank()) {
                        speakQuickNotice("اتصال اینترنت برقرار نیست و متنی در کلیپ‌بورد کپی نشده است.")
                        return@launch
                    }
                    clip
                }

                if (extractedText.isBlank()) {
                    speakQuickNotice("متن خوانایی در صفحه فعلی دیده نشد.")
                    return@launch
                }

                speakWithUserPrefs(extractedText)
            } finally {
                floatingButton?.visibility = View.VISIBLE
                isBusyExtracting = false
                updateBubbleVisual(
                    isSpeaking = speechEngine?.state?.value?.isSpeaking == true,
                    isExtracting = false,
                )
            }
        }
    }

    private fun captureSingleScreenBitmap(projection: MediaProjection): Bitmap? {
        val wm = windowManager ?: return null
        val (fullWidth, fullHeight, densityDpi) = getScreenDimensions(wm)
        if (fullWidth <= 0 || fullHeight <= 0) return null

        val scale = if (fullWidth > 900) 900f / fullWidth.toFloat() else 1f
        val width = (fullWidth * scale).roundToInt().coerceAtLeast(1)
        val height = (fullHeight * scale).roundToInt().coerceAtLeast(1)

        var imageReader: ImageReader? = null
        var virtualDisplay: VirtualDisplay? = null

        return try {
            imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            virtualDisplay = projection.createVirtualDisplay(
                "AvaScreenReader",
                width,
                height,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader.surface,
                null,
                mainHandler,
            )

            var image: android.media.Image? = null
            for (attempt in 0 until 15) {
                image = imageReader.acquireLatestImage()
                if (image != null) break
                Thread.sleep(45L)
            }
            if (image == null) return null

            image.use { img ->
                val plane = img.planes.firstOrNull() ?: return null
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * width
                val paddedBitmap = Bitmap.createBitmap(
                    width + rowPadding / pixelStride,
                    height,
                    Bitmap.Config.ARGB_8888,
                )
                paddedBitmap.copyPixelsFromBuffer(buffer)
                val cropped = Bitmap.createBitmap(paddedBitmap, 0, 0, width, height)
                if (cropped !== paddedBitmap) {
                    paddedBitmap.recycle()
                }
                cropped
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error capturing virtual display frame", e)
            null
        } finally {
            runCatching { virtualDisplay?.release() }
            runCatching { imageReader?.close() }
        }
    }

    private fun getScreenDimensions(wm: WindowManager): Triple<Int, Int, Int> {
        val densityDpi = resources.displayMetrics.densityDpi
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            Triple(bounds.width(), bounds.height(), densityDpi)
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            Triple(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
        }
    }

    private suspend fun speakWithUserPrefs(text: String) {
        val prefs = runCatching { localPrefsDataStore?.prefsFlow?.first() }.getOrNull() ?: AccessibilityPrefs()
        val lexicon = runCatching {
            AvaDatabase.getInstance(applicationContext).lexiconDao().observeAllLexicon().first()
        }.getOrDefault(emptyList())

        speechEngine?.speakBlocks(
            groupUtteranceId = "floating_screen_read_${System.currentTimeMillis()}",
            blocks = listOf(text),
            lexicon = lexicon,
            speechRate = prefs.speechRate.toFloat(),
            speechPitch = prefs.speechPitch.toFloat(),
            fluentPauseMode = prefs.fluentPauseMode,
            bilingualAutoDetect = prefs.bilingualAutoDetect,
            normalizeNumbersAndTime = prefs.normalizePersianNumbersAndTime,
            voicePersona = prefs.voicePersonaEnum,
        )
    }

    private suspend fun speakQuickNotice(message: String) {
        val prefs = runCatching { localPrefsDataStore?.prefsFlow?.first() }.getOrNull() ?: AccessibilityPrefs()
        speechEngine?.speakBlocks(
            groupUtteranceId = "floating_notice_${System.currentTimeMillis()}",
            blocks = listOf(message),
            lexicon = emptyList(),
            speechRate = prefs.speechRate.toFloat(),
            speechPitch = prefs.speechPitch.toFloat(),
            fluentPauseMode = true,
            bilingualAutoDetect = false,
            voicePersona = prefs.voicePersonaEnum,
        )
    }

    private fun readClipboardText(): String {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return ""
        return cm.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "دکمه شناور و زیرنویس آوا",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "کنترل روشن و خاموش بودن دکمه شناور و زیرنویس زنده آوا"
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val readNowIntent = PendingIntent.getService(
            this,
            11,
            Intent(this, FloatingAvaOverlayService::class.java).setAction(ACTION_READ_NOW),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val stopIntent = PendingIntent.getService(
            this,
            12,
            Intent(this, FloatingAvaOverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_ava_speak_overlay)
            .setContentTitle("سرویس شناور آوا فعال است")
            .setContentText("روخوانی صفحه، زیرنویس زنده و پخش SRT در دسترس است")
            .setOngoing(true)
            .setContentIntent(openAppIntent)
            .addAction(R.drawable.ic_ava_speak_overlay, "خواندن صفحه", readNowIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "غیرفعال کردن", stopIntent)
            .build()
    }

    private fun stopAllAndStopSelf() {
        activeReadJob?.cancel()
        speechEngine?.stop()
        stopLiveCaptionsInternal()
        stopSubtitlePlaybackInternal()
        detachCaptionOverlay()
        detachFloatingBubble()
        releaseMediaProjection()
        FloatingAvaStateHolder.setRunning(false)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        activeReadJob?.cancel()
        stopLiveCaptionsInternal()
        stopSubtitlePlaybackInternal()
        detachCaptionOverlay()
        captionSpeechBridge?.stop()
        captionSpeechBridge = null
        serviceScope.cancel()
        releaseMediaProjection()
        detachFloatingBubble()
        speechEngine?.shutdown()
        speechEngine = null
        FloatingAvaStateHolder.setRunning(false)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "FloatingAvaOverlay"
        private const val CHANNEL_ID = "ava_floating_reader_channel"
        private const val NOTIFICATION_ID = 4012

        const val ACTION_START_OVERLAY_ONLY = "com.example.overlay.ACTION_START_OVERLAY_ONLY"
        const val ACTION_START_WITH_PROJECTION = "com.example.overlay.ACTION_START_WITH_PROJECTION"
        const val ACTION_START_LIVE_CAPTIONS = "com.example.overlay.ACTION_START_LIVE_CAPTIONS"
        const val ACTION_STOP_LIVE_CAPTIONS = "com.example.overlay.ACTION_STOP_LIVE_CAPTIONS"
        const val ACTION_START_SUBTITLE_PLAYBACK = "com.example.overlay.ACTION_START_SUBTITLE_PLAYBACK"
        const val ACTION_STOP_SUBTITLE_PLAYBACK = "com.example.overlay.ACTION_STOP_SUBTITLE_PLAYBACK"
        const val ACTION_SHIFT_SUBTITLE_OFFSET = "com.example.overlay.ACTION_SHIFT_SUBTITLE_OFFSET"
        const val ACTION_STOP_READER_BUBBLE = "com.example.overlay.ACTION_STOP_READER_BUBBLE"
        const val ACTION_READ_NOW = "com.example.overlay.ACTION_READ_NOW"
        const val ACTION_STOP = "com.example.overlay.ACTION_STOP"

        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_PROJECTION_DATA = "extra_projection_data"
        private const val EXTRA_READ_IMMEDIATELY = "extra_read_immediately"
        private const val EXTRA_SUBTITLE_DELTA_MS = "extra_subtitle_delta_ms"

        fun startOverlayOnly(context: Context) {
            val intent = Intent(context, FloatingAvaOverlayService::class.java).apply {
                action = ACTION_START_OVERLAY_ONLY
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startWithProjection(
            context: Context,
            resultCode: Int,
            projectionData: Intent,
            readImmediately: Boolean = false,
        ) {
            val intent = Intent(context, FloatingAvaOverlayService::class.java).apply {
                action = ACTION_START_WITH_PROJECTION
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_PROJECTION_DATA, projectionData)
                putExtra(EXTRA_READ_IMMEDIATELY, readImmediately)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startLiveCaptionsWithProjection(
            context: Context,
            resultCode: Int,
            projectionData: Intent,
        ) {
            val intent = Intent(context, FloatingAvaOverlayService::class.java).apply {
                action = ACTION_START_LIVE_CAPTIONS
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_PROJECTION_DATA, projectionData)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startLiveCaptionsOverlayOnly(context: Context) {
            val intent = Intent(context, FloatingAvaOverlayService::class.java).apply {
                action = ACTION_START_LIVE_CAPTIONS
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startSubtitlePlayback(context: Context) {
            val intent = Intent(context, FloatingAvaOverlayService::class.java).apply {
                action = ACTION_START_SUBTITLE_PLAYBACK
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopSubtitlePlayback(context: Context) {
            val intent = Intent(context, FloatingAvaOverlayService::class.java).apply {
                action = ACTION_STOP_SUBTITLE_PLAYBACK
            }
            context.startService(intent)
        }

        fun shiftSubtitleOffset(context: Context, deltaMs: Long) {
            val intent = Intent(context, FloatingAvaOverlayService::class.java).apply {
                action = ACTION_SHIFT_SUBTITLE_OFFSET
                putExtra(EXTRA_SUBTITLE_DELTA_MS, deltaMs)
            }
            context.startService(intent)
        }

        fun stopReaderBubble(context: Context) {
            val intent = Intent(context, FloatingAvaOverlayService::class.java).apply {
                action = ACTION_STOP_READER_BUBBLE
            }
            context.startService(intent)
        }

        fun stopLiveCaptions(context: Context) {
            val intent = Intent(context, FloatingAvaOverlayService::class.java).apply {
                action = ACTION_STOP_LIVE_CAPTIONS
            }
            context.startService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, FloatingAvaOverlayService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
