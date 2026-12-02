package com.example.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.data.AccessibilityPrefs
import com.example.data.AvaLanguage
import com.example.ui.components.AvaFloatingSpeakButton
import com.example.ui.components.AvaReadableTextRow
import com.example.ui.components.AvaSwitchItemRow
import com.example.ui.components.LocalAvaController
import com.example.ui.theme.LocalHighContrastMode
import com.example.viewmodel.DictationUiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DictationScreen(
    prefs: AccessibilityPrefs,
    dictationState: DictationUiState,
    transcriptText: String,
    onTranscriptChange: (String) -> Unit,
    onClearTranscript: () -> Unit,
    onStartHoldRecording: () -> Unit,
    onStopHoldAndTranscribe: () -> Unit,
    onUpdatePrefs: ((AccessibilityPrefs) -> AccessibilityPrefs) -> Unit,
    onNotifyMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val controller = LocalAvaController.current
    val highContrast = LocalHighContrastMode.current

    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted
        if (!granted) {
            onNotifyMessage("برای تایپ صوتی فارسی و انگلیسی، مجوز میکروفون لازم است.")
        } else {
            onNotifyMessage("میکروفون آماده شد. دکمه را نگه دارید و صحبت کنید.")
        }
    }

    val isVoiceImeEnabled = remember(context) {
        runCatching {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.enabledInputMethodList?.any { it.packageName == context.packageName } == true
        }.getOrDefault(false)
    }

    val isListening = dictationState is DictationUiState.Listening
    val isTranscribing = dictationState is DictationUiState.Transcribing
    val amplitude = (dictationState as? DictationUiState.Listening)?.amplitude ?: 0f
    val animatedAmp by animateFloatAsState(targetValue = amplitude, label = "mic_amp")

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 92.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "utterfinch_header_card") {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                    ),
                    border = if (highContrast) BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline) else null,
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        AvaReadableTextRow(
                            utteranceId = "dictation_hero_title",
                            text = "تایپ صوتی فارسی و انگلیسی (Utterfinch • Nemotron ASR)",
                            readOrder = 1,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            compactButton = true,
                        )
                        AvaReadableTextRow(
                            utteranceId = "dictation_hero_desc",
                            text = "دکمه میکروفون را نگه دارید و روان صحبت کنید؛ متن تمیز فارسی نوشته می‌شود و کلمات English شما با الفبای انگلیسی باقی می‌مانند.",
                            readOrder = 2,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            compactButton = true,
                        )
                    }
                }
            }

            item(key = "hold_to_talk_card") {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(
                        width = if (isListening || highContrast) 1.5.dp else 1.dp,
                        color = if (isListening) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // Hold-to-Talk large tactile button
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = when {
                                isListening -> MaterialTheme.colorScheme.secondary
                                isTranscribing -> MaterialTheme.colorScheme.tertiaryContainer
                                else -> MaterialTheme.colorScheme.primary
                            },
                            contentColor = when {
                                isListening -> MaterialTheme.colorScheme.onSecondary
                                isTranscribing -> MaterialTheme.colorScheme.onTertiaryContainer
                                else -> MaterialTheme.colorScheme.onPrimary
                            },
                            shadowElevation = if (isListening) 8.dp else 4.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(84.dp)
                                .pointerInput(hasMicPermission, prefs.dictationLanguageEnum, prefs.keepEnglishWordsInEnglish) {
                                    detectTapGestures(
                                        onPress = {
                                            if (!hasMicPermission) {
                                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                                return@detectTapGestures
                                            }
                                            onStartHoldRecording()
                                            tryAwaitRelease()
                                            onStopHoldAndTranscribe()
                                        }
                                    )
                                }
                                .testTag("hold_to_talk_btn"),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                if (isTranscribing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(24.dp),
                                        strokeWidth = 2.5.dp,
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = "در حال تبدیل گفتار به متن تمیز...",
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                } else {
                                    Icon(
                                        imageVector = if (isListening) Icons.Rounded.GraphicEq else Icons.Rounded.Mic,
                                        contentDescription = "نگه دارید و صحبت کنید",
                                        modifier = Modifier.size(28.dp),
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = if (isListening) {
                                            "در حال شنیدن... رها کنید"
                                        } else {
                                            "نگه دارید و صحبت کنید (Hold to Talk)"
                                        },
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                }
                            }
                        }

                        // Live animated waveform bars while listening
                        if (isListening) {
                            Row(
                                modifier = Modifier.height(26.dp),
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                listOf(0.45f, 0.85f, 1.0f, 0.7f, 0.95f, 0.6f, 0.8f).forEach { factor ->
                                    val barHeight = (6 + (animatedAmp * factor * 20)).dp
                                    Box(
                                        modifier = Modifier
                                            .width(6.dp)
                                            .height(barHeight)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.secondary)
                                    )
                                }
                            }
                        }

                        // Tap alternative for users who prefer single tap start/stop
                        OutlinedButton(
                            onClick = {
                                if (!hasMicPermission) {
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                } else if (isListening) {
                                    onStopHoldAndTranscribe()
                                } else {
                                    onStartHoldRecording()
                                }
                            },
                            enabled = !isTranscribing,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("tap_dictate_toggle_btn"),
                        ) {
                            Icon(
                                imageVector = if (isListening) Icons.Rounded.Stop else Icons.Rounded.Mic,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (isListening) "پایان ضبط و تبدیل به متن" else "ضبط با یک لمس (شروع / پایان)")
                        }

                        if (dictationState is DictationUiState.Error) {
                            AvaReadableTextRow(
                                utteranceId = "dictation_err_msg",
                                text = dictationState.message,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                                compactButton = true,
                            )
                        }
                    }
                }
            }

            item(key = "oncilla_language_card") {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        AvaReadableTextRow(
                            utteranceId = "oncilla_lang_title",
                            text = "زبان گفتار چندزبانه (Oncilla AI)",
                            readOrder = 3,
                            style = MaterialTheme.typography.titleMedium,
                            compactButton = true,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            AvaLanguage.entries.forEach { lang ->
                                FilterChip(
                                    selected = prefs.dictationLanguageEnum == lang,
                                    onClick = {
                                        onUpdatePrefs { it.copy(dictationLanguage = lang.code) }
                                    },
                                    label = { Text("${lang.displayNameFa} (${lang.nativeName})") },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("dictation_lang_${lang.code}"),
                                )
                            }
                        }

                        Text(
                            text = "موتور تشخیص گفتار:",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            com.example.data.DictationEngineMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = prefs.dictationEngineModeEnum == mode,
                                    onClick = {
                                        onUpdatePrefs { it.copy(dictationEngineMode = mode.id) }
                                    },
                                    label = { Text(mode.labelFa) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("dictation_engine_${mode.id}"),
                                )
                            }
                        }
                        Text(
                            text = prefs.dictationEngineModeEnum.subtitleFa,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        AvaSwitchItemRow(
                            utteranceId = "keep_english_switch_row",
                            title = "حفظ کلمات انگلیسی به انگلیسی",
                            subtitle = "کلمات تخصصی و نام‌های English هنگام صحبت به فارسی به خط لاتین نوشته می‌شوند",
                            checked = prefs.keepEnglishWordsInEnglish,
                            onCheckedChange = { enabled ->
                                onUpdatePrefs { it.copy(keepEnglishWordsInEnglish = enabled) }
                            },
                            testTag = "switch_keep_english_words",
                        )
                    }
                }
            }

            item(key = "dictation_output_card") {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        AvaReadableTextRow(
                            utteranceId = "dictation_result_title",
                            text = "متن نوشته‌شده",
                            readOrder = 4,
                            style = MaterialTheme.typography.titleMedium,
                            compactButton = true,
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = transcriptText,
                                onValueChange = onTranscriptChange,
                                placeholder = {
                                    Text("متن گفتار شما اینجا ظاهر می‌شود...")
                                },
                                minLines = 3,
                                maxLines = 7,
                                shape = RoundedCornerShape(16.dp),
                                trailingIcon = {
                                    if (transcriptText.isNotEmpty()) {
                                        IconButton(
                                            onClick = onClearTranscript,
                                            modifier = Modifier.minimumInteractiveComponentSize(),
                                        ) {
                                            Icon(Icons.Rounded.Clear, contentDescription = "پاک کردن")
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("dictation_output_field"),
                            )
                            AvaFloatingSpeakButton(
                                utteranceId = "dictation_output_speak",
                                textToRead = transcriptText.ifBlank { "هنوز متنی ضبط نشده است." },
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    if (transcriptText.isBlank()) {
                                        onNotifyMessage("متنی برای کپی وجود ندارد.")
                                    } else {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(ClipData.newPlainText("Ava Transcript", transcriptText))
                                        onNotifyMessage("متن در کلیپ‌بورد کپی شد.")
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("dictation_copy_btn"),
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("کپی")
                            }

                            OutlinedButton(
                                onClick = {
                                    if (transcriptText.isBlank()) {
                                        onNotifyMessage("متنی برای ارسال وجود ندارد.")
                                    } else {
                                        val share = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT, transcriptText)
                                        }
                                        context.startActivity(Intent.createChooser(share, "ارسال متن"))
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("dictation_share_btn"),
                            ) {
                                Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("ارسال به برنامه")
                            }

                            OutlinedButton(
                                onClick = {
                                    if (transcriptText.isNotBlank()) {
                                        controller?.speak("dictation_read_aloud", transcriptText)
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("dictation_read_btn"),
                            ) {
                                Icon(Icons.Rounded.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("خواندن")
                            }
                        }
                    }
                }
            }

            item(key = "utterfinch_system_ime_card") {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                    ),
                    border = if (highContrast) BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline) else null,
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        AvaReadableTextRow(
                            utteranceId = "ime_card_title",
                            text = "تایپ صوتی در تمام برنامه‌های اندروید (کیبورد آوا)",
                            readOrder = 5,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            compactButton = true,
                        )
                        AvaReadableTextRow(
                            utteranceId = "ime_card_desc",
                            text = if (isVoiceImeEnabled) {
                                "کیبورد صوتی آوا فعال است! در هر برنامه‌ای روی انتخاب کیبورد بزنید، دکمه را نگه دارید و صحبت کنید تا متن فارسی + English درج شود."
                            } else {
                                "برای نوشتن با صدا در واتساپ، تلگرام، مرورگر و هر برنامه دیگر، کیبورد «تایپ صوتی آوا (Utterfinch)» را در تنظیمات کیبورد روشن کنید."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            compactButton = true,
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).apply {
                                                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                            }
                                        )
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("enable_ava_keyboard_btn"),
                            ) {
                                Icon(Icons.Rounded.Keyboard, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("فعال‌سازی کیبورد آوا")
                            }

                            OutlinedButton(
                                onClick = {
                                    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                                    imm?.showInputMethodPicker()
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("pick_ava_keyboard_btn"),
                            ) {
                                Text("انتخاب کیبورد")
                            }
                        }
                    }
                }
            }
        }
    }
}
