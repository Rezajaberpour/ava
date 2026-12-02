package com.example.ime

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.ai.AvaMultilingualAiEngine
import com.example.ai.PcmAudioRecorder
import com.example.data.AccessibilityPrefs
import com.example.data.AvaLanguage
import com.example.data.DictationEngineMode
import com.example.data.LocalPrefsDataStore
import com.example.speech.AndroidSpeechRecognizerBridge
import com.example.ui.theme.AvaPersianRendering
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Utterfinch-style Voice InputMethodService:
 * Hold the talk key, speak Persian (with English words preserved naturally in Latin script),
 * and clean punctuated text appears in any Android app.
 */
class AvaVoiceImeService : InputMethodService() {

    private val imeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioRecorder = PcmAudioRecorder()
    private var speechRecognizerBridge: AndroidSpeechRecognizerBridge? = null
    private var transcriptionJob: Job? = null

    private var statusTextView: TextView? = null
    private var holdToTalkButton: Button? = null
    private var langChipButton: Button? = null

    private var currentLanguage: AvaLanguage = AvaLanguage.PERSIAN
    private var keepEnglishWords: Boolean = true
    private var engineMode: DictationEngineMode = DictationEngineMode.AUTO_HYBRID
    private var activeUsingDeviceSpeech: Boolean = false

    override fun onCreate() {
        super.onCreate()
        speechRecognizerBridge = AndroidSpeechRecognizerBridge(applicationContext)
        imeScope.launch {
            val prefs = runCatching { LocalPrefsDataStore(applicationContext).prefsFlow.first() }
                .getOrDefault(AccessibilityPrefs())
            currentLanguage = prefs.dictationLanguageEnum
            keepEnglishWords = prefs.keepEnglishWordsInEnglish
            engineMode = prefs.dictationEngineModeEnum
            updateLanguageButtonText()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreateInputView(): View {
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#111A1E"))
            setPadding(dp(14), dp(12), dp(14), dp(16))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

        // Top header row: Title + Language toggle + Switch keyboard
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(8) }
        }

        val titleTv = TextView(this).apply {
            text = "تایپ صوتی آوا (Utterfinch)"
            setTextColor(Color.parseColor("#E2F1F3"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            AvaPersianRendering.applyPersianScriptFallback(this, this@AvaVoiceImeService, bold = true)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val langBtn = Button(this).apply {
            text = formatLanguageBadge(currentLanguage)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            isAllCaps = false
            AvaPersianRendering.applyPersianScriptFallback(this, this@AvaVoiceImeService, bold = true)
            background = pillDrawable(Color.parseColor("#1D3A42"), dp(12).toFloat())
            setPadding(dp(12), dp(6), dp(12), dp(6))
            minHeight = dp(44)
            setOnClickListener {
                val all = AvaLanguage.entries
                currentLanguage = all[(all.indexOf(currentLanguage) + 1) % all.size]
                updateLanguageButtonText()
            }
        }
        langChipButton = langBtn

        val switchKbBtn = Button(this).apply {
            text = "کیبورد ⌨"
            setTextColor(Color.parseColor("#CFE8EC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            isAllCaps = false
            AvaPersianRendering.applyPersianScriptFallback(this, this@AvaVoiceImeService, bold = false)
            background = pillDrawable(Color.parseColor("#233036"), dp(12).toFloat())
            setPadding(dp(10), dp(6), dp(10), dp(6))
            minHeight = dp(44)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = dp(8) }
            setOnClickListener {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    if (!switchToPreviousInputMethod()) {
                        (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)?.showInputMethodPicker()
                    }
                } else {
                    (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)?.showInputMethodPicker()
                }
            }
        }

        header.addView(titleTv)
        header.addView(langBtn)
        header.addView(switchKbBtn)
        root.addView(header)

        // Status indicator
        val statusTv = TextView(this).apply {
            text = "دکمه زیر را نگه دارید و به فارسی یا English صحبت کنید"
            setTextColor(Color.parseColor("#A5C2C8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            AvaPersianRendering.applyPersianScriptFallback(this, this@AvaVoiceImeService, bold = false)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(10) }
        }
        statusTextView = statusTv
        root.addView(statusTv)

        // Hold-to-talk main button
        val talkBtn = Button(this).apply {
            text = "🎙  نگه دارید و صحبت کنید"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            AvaPersianRendering.applyPersianScriptFallback(this, this@AvaVoiceImeService, bold = true)
            isAllCaps = false
            background = pillDrawable(Color.parseColor("#0F5257"), dp(24).toFloat())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(74),
            ).apply { bottomMargin = dp(10) }
        }
        holdToTalkButton = talkBtn

        talkBtn.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startHoldRecording()
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    finishHoldAndTranscribe()
                    true
                }

                else -> false
            }
        }
        root.addView(talkBtn)

        // Bottom utility keys: Space, Backspace, Enter
        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        fun makeUtilKey(label: String, weight: Float, onClick: () -> Unit): Button {
            return Button(this).apply {
                text = label
                setTextColor(Color.parseColor("#EAF5F7"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                isAllCaps = false
                AvaPersianRendering.applyPersianScriptFallback(this, this@AvaVoiceImeService, bold = false)
                background = pillDrawable(Color.parseColor("#243339"), dp(12).toFloat())
                layoutParams = LinearLayout.LayoutParams(0, dp(48), weight).apply {
                    marginStart = dp(4)
                    marginEnd = dp(4)
                }
                setOnClickListener { onClick() }
            }
        }

        actionsRow.addView(makeUtilKey("⌫ پاک کردن", 1f) {
            val ic = currentInputConnection ?: return@makeUtilKey
            val selected = ic.getSelectedText(0)
            if (!selected.isNullOrEmpty()) {
                ic.commitText("", 1)
            } else {
                ic.deleteSurroundingText(1, 0)
            }
        })
        actionsRow.addView(makeUtilKey("فاصله", 1.5f) {
            currentInputConnection?.commitText(" ", 1)
        })
        actionsRow.addView(makeUtilKey("↵ خط جدید", 1f) {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        })

        root.addView(actionsRow)
        return root
    }

    private fun startHoldRecording() {
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            statusTextView?.text = "برای تایپ صوتی، ابتدا مجوز میکروفون را در برنامه آوا تأیید کنید."
            startActivity(
                Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            return
        }

        transcriptionJob?.cancel()
        holdToTalkButton?.text = "🔴  در حال شنیدن... رها کنید"
        holdToTalkButton?.background = pillDrawable(
            Color.parseColor("#B45309"),
            (24 * resources.displayMetrics.density),
        )
        statusTextView?.text = "صحبت کنید (${currentLanguage.nativeName})..."

        val deviceAvailable = AndroidSpeechRecognizerBridge.isAvailable(this)
        val useDeviceSpeech = when (engineMode) {
            DictationEngineMode.DEVICE_SPEECH -> deviceAvailable
            DictationEngineMode.AUTO_HYBRID -> deviceAvailable
            DictationEngineMode.CLOUD_AI ->
                AvaMultilingualAiEngine.isCloudQuotaExhausted() && deviceAvailable
        }

        if (useDeviceSpeech) {
            activeUsingDeviceSpeech = true
            speechRecognizerBridge?.startSingleUtterance(
                language = currentLanguage,
                onPartial = { partial ->
                    statusTextView?.text = AvaPersianRendering.formatMixedRtlText(partial.takeLast(52))
                },
                onFinal = { finalText ->
                    activeUsingDeviceSpeech = false
                    resetTalkButtonVisual()
                    currentInputConnection?.commitText("$finalText ", 1)
                    statusTextView?.text = AvaPersianRendering.formatMixedRtlText("درج شد: ${finalText.take(48)}")
                },
                onError = { errMsg ->
                    activeUsingDeviceSpeech = false
                    resetTalkButtonVisual()
                    statusTextView?.text = errMsg
                },
            )
            return
        }

        activeUsingDeviceSpeech = false
        audioRecorder.startMicrophoneCapture(
            scope = imeScope,
            onAmplitude = { amp ->
                if (amp > 0.08f) {
                    statusTextView?.post {
                        if (audioRecorder.isRecording) {
                            statusTextView?.text = "در حال دریافت صدا..."
                        }
                    }
                }
            },
            onError = { err ->
                statusTextView?.post {
                    statusTextView?.text = err.message ?: "خطا در دسترسی به میکروفون"
                    resetTalkButtonVisual()
                }
            },
        )
    }

    private fun finishHoldAndTranscribe() {
        if (activeUsingDeviceSpeech) {
            resetTalkButtonVisual()
            statusTextView?.text = "در حال تکمیل جمله..."
            speechRecognizerBridge?.stopListening()
            return
        }

        if (!audioRecorder.isRecording) {
            resetTalkButtonVisual()
            return
        }
        val wavBytes = audioRecorder.stopAndBuildWav()
        resetTalkButtonVisual()
        if (wavBytes.size <= 44) {
            statusTextView?.text = "کوتاه بود! دکمه را کمی بیشتر نگه دارید و صحبت کنید."
            return
        }

        statusTextView?.text = "در حال تبدیل گفتار به متن تمیز..."
        transcriptionJob?.cancel()
        transcriptionJob = imeScope.launch {
            val prefs = runCatching { LocalPrefsDataStore(applicationContext).prefsFlow.first() }
                .getOrDefault(AccessibilityPrefs())
            keepEnglishWords = prefs.keepEnglishWordsInEnglish
            engineMode = prefs.dictationEngineModeEnum

            val result = withContext(Dispatchers.IO) {
                AvaMultilingualAiEngine.transcribeVoiceOnce(
                    wavBytes = wavBytes,
                    primaryLanguage = currentLanguage,
                    keepEnglishWordsInEnglish = keepEnglishWords,
                )
            }
            result.fold(
                onSuccess = { text ->
                    currentInputConnection?.commitText("$text ", 1)
                    statusTextView?.text = "درج شد: ${text.take(48)}"
                },
                onFailure = { e ->
                    statusTextView?.text = AvaMultilingualAiEngine.toFriendlyPersianError(e)
                }
            )
        }
    }

    private fun resetTalkButtonVisual() {
        holdToTalkButton?.text = "🎙  نگه دارید و صحبت کنید"
        holdToTalkButton?.background = pillDrawable(
            Color.parseColor("#0F5257"),
            (24 * resources.displayMetrics.density),
        )
    }

    private fun updateLanguageButtonText() {
        langChipButton?.text = formatLanguageBadge(currentLanguage)
    }

    private fun formatLanguageBadge(lang: AvaLanguage): String {
        return when (lang) {
            AvaLanguage.PERSIAN -> "زبان: فارسی + EN"
            AvaLanguage.ENGLISH -> "Language: English"
            AvaLanguage.ARABIC -> "اللغة: العربية"
            AvaLanguage.SPANISH -> "Idioma: Español"
        }
    }

    private fun pillDrawable(colorInt: Int, cornerRadiusPx: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerRadiusPx
            setColor(colorInt)
        }
    }

    override fun onDestroy() {
        transcriptionJob?.cancel()
        speechRecognizerBridge?.stop()
        if (audioRecorder.isRecording) {
            audioRecorder.stopAndBuildWav()
        }
        imeScope.cancel()
        super.onDestroy()
    }
}
