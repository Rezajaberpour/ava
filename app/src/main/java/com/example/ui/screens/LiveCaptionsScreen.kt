package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.captions.SubtitleCue
import com.example.captions.SubtitleParser
import com.example.data.AccessibilityPrefs
import com.example.data.AvaLanguage
import com.example.data.CaptionSourceLanguage
import com.example.data.OverlineCaptionItem
import com.example.overlay.FloatingAvaStateHolder
import com.example.ui.components.AvaReadableTextRow
import com.example.ui.components.AvaSwitchItemRow
import com.example.ui.theme.LocalHighContrastMode

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveCaptionsScreen(
    prefs: AccessibilityPrefs,
    isLiveCaptionsRunning: Boolean,
    hasScreenCapturePermission: Boolean,
    captureModeLabel: String,
    lastCaptionError: String?,
    latestCaption: OverlineCaptionItem?,
    captionHistory: List<OverlineCaptionItem>,
    subtitleCues: List<SubtitleCue>,
    isSubtitlePlaybackRunning: Boolean,
    subtitlePositionMs: Long,
    subtitleOffsetMs: Long,
    isGeneratingSubtitles: Boolean,
    subtitleProgressText: String?,
    onToggleLiveCaptions: (Boolean) -> Unit,
    onRequestInternalAudioCapture: () -> Unit,
    onToggleSubtitlePlayback: (Boolean) -> Unit,
    onShiftSubtitleOffset: (Long) -> Unit,
    onPickSubtitleFile: () -> Unit,
    onPickMediaFileForWhisperHome: () -> Unit,
    onTranslateSubtitles: () -> Unit,
    onExportSrt: () -> Unit,
    onClearSubtitles: () -> Unit,
    onUpdatePrefs: ((AccessibilityPrefs) -> AccessibilityPrefs) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val highContrast = LocalHighContrastMode.current
    val hasOverlayPerm = Settings.canDrawOverlays(context)
    val hasMicPerm = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED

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
            item(key = "overline_toggle_card") {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = if (isLiveCaptionsRunning) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                        } else {
                            MaterialTheme.colorScheme.surface
                        }
                    ),
                    border = BorderStroke(
                        width = if (isLiveCaptionsRunning || highContrast) 1.5.dp else 1.dp,
                        color = if (isLiveCaptionsRunning) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                        },
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ClosedCaption,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(30.dp),
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                AvaReadableTextRow(
                                    utteranceId = "overline_title",
                                    text = "زیرنویس زنده فیلم و مرورگر (Overline)",
                                    speechText = "زیرنویس زنده و ترجمه روی ویدیوی مرورگر. وضعیت: ${if (isLiveCaptionsRunning) "فعال" else "خاموش"}",
                                    readOrder = 1,
                                    style = MaterialTheme.typography.titleMedium,
                                    compactButton = true,
                                )
                                Text(
                                    text = if (isLiveCaptionsRunning) {
                                        "فعال — وضعیت: $captureModeLabel"
                                    } else {
                                        "تولید زیرنویس انگلیسی، فارسی و ترجمه زنده هم‌زمان روی فیلم‌ها و مرورگر"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = isLiveCaptionsRunning,
                                onCheckedChange = onToggleLiveCaptions,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("floating_captions_switch"),
                            )
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            AssistChip(
                                onClick = { if (!hasOverlayPerm) onToggleLiveCaptions(true) },
                                label = { Text(if (hasOverlayPerm) "نمایش روی صفحه: فعال" else "نیاز به مجوز نمایش") },
                            )
                            AssistChip(
                                onClick = { if (!hasMicPerm) onToggleLiveCaptions(true) },
                                label = { Text(if (hasMicPerm) "میکروفون: فعال" else "میکروفون: غیرفعال") },
                            )
                            AssistChip(
                                onClick = { if (!hasScreenCapturePermission) onRequestInternalAudioCapture() },
                                label = { Text(if (hasScreenCapturePermission) "صدای داخلی فیلم: متصل" else "اتصال صدای داخلی فیلم") },
                            )
                        }

                        if (!lastCaptionError.isNullOrBlank()) {
                            Text(
                                text = lastCaptionError,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = {
                                    onUpdatePrefs {
                                        it.copy(
                                            captionSourceLanguage = CaptionSourceLanguage.ENGLISH.code,
                                            captionTargetLanguage = AvaLanguage.ENGLISH.code,
                                        )
                                    }
                                    if (!isLiveCaptionsRunning) onToggleLiveCaptions(true)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("quick_english_captions_btn"),
                            ) {
                                Icon(Icons.Rounded.ClosedCaption, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("زیرنویس انگلیسی (EN)")
                            }

                            OutlinedButton(
                                onClick = {
                                    onUpdatePrefs {
                                        it.copy(
                                            captionSourceLanguage = CaptionSourceLanguage.ENGLISH.code,
                                            captionTargetLanguage = AvaLanguage.PERSIAN.code,
                                            showDualCaptions = true,
                                        )
                                    }
                                    if (!isLiveCaptionsRunning) onToggleLiveCaptions(true)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("quick_en_to_fa_captions_btn"),
                            ) {
                                Icon(Icons.Rounded.Translate, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("EN ← فارسی + اصلی")
                            }
                        }
                    }
                }
            }

            item(key = "whisperhome_srt_card") {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = if (isSubtitlePlaybackRunning) {
                            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f)
                        } else {
                            MaterialTheme.colorScheme.surface
                        }
                    ),
                    border = BorderStroke(
                        width = if (isSubtitlePlaybackRunning || highContrast) 1.5.dp else 1.dp,
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Movie,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(26.dp),
                            )
                            AvaReadableTextRow(
                                utteranceId = "whisperhome_srt_title",
                                text = "زیرنویس فایل فیلم و SRT (WhisperHome + Cilla)",
                                readOrder = 2,
                                style = MaterialTheme.typography.titleMedium,
                                compactButton = true,
                                modifier = Modifier.weight(1f),
                            )
                        }

                        Text(
                            text = "فایل فیلم یا صوت را انتخاب کنید تا آوا زیرنویس زمان‌بندی‌شده SRT بسازد، یا فایل .srt/.vtt را مستقیم روی ویدیو پخش و دوبله صوتی کند.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = onPickMediaFileForWhisperHome,
                                enabled = !isGeneratingSubtitles,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("whisperhome_pick_media_btn"),
                            ) {
                                Icon(Icons.Rounded.Movie, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("ساخت زیرنویس از فیلم")
                            }

                            OutlinedButton(
                                onClick = onPickSubtitleFile,
                                enabled = !isGeneratingSubtitles,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("whisperhome_pick_srt_btn"),
                            ) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("باز کردن .SRT / .VTT")
                            }
                        }

                        if (isGeneratingSubtitles) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        if (!subtitleProgressText.isNullOrBlank()) {
                            Text(
                                text = subtitleProgressText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }

                        if (subtitleCues.isNotEmpty()) {
                            val totalDuration = subtitleCues.lastOrNull()?.endMs ?: 0L
                            val offsetSec = subtitleOffsetMs / 1000L
                            val offsetText = when {
                                offsetSec > 0 -> "+$offsetSec ثانیه"
                                offsetSec < 0 -> "$offsetSec ثانیه"
                                else -> "۰ ثانیه"
                            }
                            Text(
                                text = "${subtitleCues.size} خط زیرنویس • زمان فعلی: ${SubtitleParser.formatShortClock(subtitlePositionMs)} / ${SubtitleParser.formatShortClock(totalDuration)} (تنظیم همگام‌سازی: $offsetText)",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = { onToggleSubtitlePlayback(!isSubtitlePlaybackRunning) },
                                    colors = if (isSubtitlePlaybackRunning) {
                                        ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.error,
                                            contentColor = MaterialTheme.colorScheme.onError,
                                        )
                                    } else {
                                        ButtonDefaults.buttonColors()
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("toggle_srt_overlay_btn"),
                                ) {
                                    Icon(
                                        imageVector = if (isSubtitlePlaybackRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (isSubtitlePlaybackRunning) "توقف زیرنویس فیلم" else "پخش روی فیلم")
                                }

                                OutlinedButton(
                                    onClick = { onShiftSubtitleOffset(-1000L) },
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("srt_shift_minus_btn"),
                                ) {
                                    Icon(Icons.Rounded.Remove, contentDescription = "عقب کشیدن زیرنویس", modifier = Modifier.size(16.dp))
                                    Text("۱ث")
                                }

                                OutlinedButton(
                                    onClick = { onShiftSubtitleOffset(1000L) },
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("srt_shift_plus_btn"),
                                ) {
                                    Icon(Icons.Rounded.Add, contentDescription = "جلو بردن زیرنویس", modifier = Modifier.size(16.dp))
                                    Text("۱ث")
                                }
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedButton(
                                    onClick = onTranslateSubtitles,
                                    enabled = !isGeneratingSubtitles,
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("translate_srt_btn"),
                                ) {
                                    Icon(Icons.Rounded.Translate, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("ترجمه به ${prefs.captionTargetLanguageEnum.displayNameFa}")
                                }
                                OutlinedButton(
                                    onClick = onExportSrt,
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("export_srt_btn"),
                                ) {
                                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("ذخیره فایل SRT")
                                }
                                OutlinedButton(
                                    onClick = onClearSubtitles,
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("clear_srt_btn"),
                                ) {
                                    Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("پاک کردن")
                                }
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.RecordVoiceOver,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(20.dp),
                            )
                            Box(modifier = Modifier.weight(1f)) {
                                AvaSwitchItemRow(
                                    utteranceId = "switch_dub_subtitles_row",
                                    title = "دوبله صوتی زیرنویس با صدای پریسا/مانا (Cilla Apps)",
                                    subtitle = "خواندن هم‌زمان هر خط زیرنویس فیلم یا مرورگر با موتور فارسی tiny-ava",
                                    checked = prefs.dubSubtitlesAloud,
                                    onCheckedChange = { enabled ->
                                        onUpdatePrefs { it.copy(dubSubtitlesAloud = enabled) }
                                    },
                                    testTag = "switch_dub_subtitles",
                                )
                            }
                        }
                    }
                }
            }

            if (isLiveCaptionsRunning || isSubtitlePlaybackRunning || latestCaption != null) {
                item(key = "live_caption_preview_card") {
                    Card(
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.GraphicEq,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = "زیرنویس زنده در حال پخش",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                            }
                            AvaReadableTextRow(
                                utteranceId = "live_caption_latest_preview",
                                text = latestCaption?.translatedText
                                    ?: "در حال گوش دادن به صدای انگلیسی یا فارسی ویدیو...",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                compactButton = true,
                            )
                            if (prefs.showDualCaptions &&
                                latestCaption != null &&
                                latestCaption.originalText.isNotBlank() &&
                                latestCaption.originalText != latestCaption.translatedText
                            ) {
                                Text(
                                    text = latestCaption.originalText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                                )
                            }
                        }
                    }
                }
            }

            item(key = "overline_language_config_card") {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        AvaReadableTextRow(
                            utteranceId = "overline_source_lang_title",
                            text = "زبان صدای ویدیو (ورودی)",
                            readOrder = 3,
                            style = MaterialTheme.typography.titleMedium,
                            compactButton = true,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            CaptionSourceLanguage.entries.forEach { src ->
                                FilterChip(
                                    selected = prefs.captionSourceLanguageEnum == src,
                                    onClick = {
                                        onUpdatePrefs { it.copy(captionSourceLanguage = src.code) }
                                    },
                                    label = { Text(src.labelFa) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("caption_src_${src.code}"),
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Translate,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                            AvaReadableTextRow(
                                utteranceId = "overline_target_lang_title",
                                text = "زبان نمایش زیرنویس (خروجی)",
                                readOrder = 4,
                                style = MaterialTheme.typography.titleMedium,
                                compactButton = true,
                                modifier = Modifier.weight(1f),
                            )
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            AvaLanguage.entries.forEach { lang ->
                                FilterChip(
                                    selected = prefs.captionTargetLanguageEnum == lang,
                                    onClick = {
                                        onUpdatePrefs { it.copy(captionTargetLanguage = lang.code) }
                                    },
                                    label = { Text("${lang.displayNameFa} (${lang.nativeName})") },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("caption_lang_${lang.code}"),
                                )
                            }
                        }

                        AvaSwitchItemRow(
                            utteranceId = "switch_dual_captions_row",
                            title = "نمایش زیرنویس دوخطی (متن اصلی + ترجمه)",
                            subtitle = "هنگام ترجمه زیرنویس، متن انگلیسی یا زبان اصلی نیز زیر ترجمه نمایش داده شود",
                            checked = prefs.showDualCaptions,
                            onCheckedChange = { enabled ->
                                onUpdatePrefs { it.copy(showDualCaptions = enabled) }
                            },
                            testTag = "switch_dual_captions",
                        )
                    }
                }
            }

            item(key = "caption_history_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    AvaReadableTextRow(
                        utteranceId = "caption_history_title",
                        text = "تاریخچه زیرنویس‌های زنده",
                        readOrder = 5,
                        style = MaterialTheme.typography.titleMedium,
                        compactButton = true,
                        modifier = Modifier.weight(1f),
                    )
                    if (captionHistory.isNotEmpty()) {
                        OutlinedButton(
                            onClick = { FloatingAvaStateHolder.clearCaptions() },
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("clear_captions_btn"),
                        ) {
                            Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("پاک کردن")
                        }
                    }
                }
            }

            if (captionHistory.isEmpty()) {
                item(key = "caption_empty") {
                    Card(
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                        ),
                    ) {
                        AvaReadableTextRow(
                            utteranceId = "caption_empty_msg",
                            text = "برای زیرنویس زنده ویدیو، کلید بالا یا «زیرنویس انگلیسی (EN)» را بزنید. همچنین می‌توانید با بخش WhisperHome از هر فایل فیلم، زیرنویس SRT بسازید یا فایل زیرنویس آماده را روی فیلم پخش و دوبله کنید.",
                            readOrder = 6,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            } else {
                items(captionHistory, key = { it.id }) { item ->
                    Card(
                        shape = MaterialTheme.shapes.medium,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            AvaReadableTextRow(
                                utteranceId = "caption_trans_${item.id}",
                                text = item.translatedText,
                                style = MaterialTheme.typography.bodyLarge,
                                compactButton = true,
                            )
                            if (item.originalText.isNotBlank() && item.originalText != item.translatedText) {
                                Text(
                                    text = "${item.detectedLanguage}: ${item.originalText}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
