package com.example.ui.components

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Face3
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.AccessibilityPrefs
import com.example.data.AvaVoicePersona
import com.example.data.PersianPackRepository
import com.example.data.PersianPackStatus
import com.example.ui.theme.LocalHighContrastMode
import java.util.Locale

@Composable
fun VoicePersonaSelectorCard(
    selectedPersona: AvaVoicePersona,
    onSelectPersona: (AvaVoicePersona) -> Unit,
    onPreviewPersona: (AvaVoicePersona) -> Unit,
    modifier: Modifier = Modifier,
) {
    val highContrast = LocalHighContrastMode.current

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = if (highContrast) 1.5.dp else 1.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
        ),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AvaReadableTextRow(
                utteranceId = "voice_persona_card_title",
                text = "انتخاب صدای زن فارسی (پریسا و مانا)",
                speechText = "کادر انتخاب صدای زن فارسی: پریسا یا مانا. صدای فعلی: ${selectedPersona.displayNameFa}",
                readOrder = 2,
                style = MaterialTheme.typography.titleMedium,
                compactButton = true,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AvaVoicePersona.entries.forEach { persona ->
                    val isSelected = persona == selectedPersona
                    Surface(
                        onClick = { onSelectPersona(persona) },
                        shape = RoundedCornerShape(18.dp),
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                        },
                        border = BorderStroke(
                            width = if (isSelected) 2.dp else 1.dp,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                            },
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("voice_persona_${persona.id}"),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = if (isSelected) Icons.Rounded.CheckCircle else Icons.Rounded.Face3,
                                        contentDescription = null,
                                        tint = if (isSelected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = persona.displayNameFa,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        onSelectPersona(persona)
                                        onPreviewPersona(persona)
                                    },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("preview_voice_${persona.id}"),
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                        contentDescription = "شنیدن نمونه صدای ${persona.displayNameFa}",
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            Text(
                                text = persona.subtitleFa,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpeechRateAndPitchCard(
    prefs: AccessibilityPrefs,
    onUpdatePrefs: ((AccessibilityPrefs) -> AccessibilityPrefs) -> Unit,
    modifier: Modifier = Modifier,
) {
    val highContrast = LocalHighContrastMode.current
    val ratePresets = listOf(0.75, 1.0, 1.25, 1.5, 2.0)

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = if (highContrast) 1.5.dp else 1.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
        ),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                AvaReadableTextRow(
                    utteranceId = "speech_rate_label",
                    text = "سرعت گفتار: ${String.format(Locale.US, "%.2f×", prefs.speechRate)}",
                    speechText = "سرعت گفتار ${String.format(Locale.US, "%.2f", prefs.speechRate)} برابر است.",
                    style = MaterialTheme.typography.titleSmall,
                    compactButton = true,
                    modifier = Modifier.weight(1f),
                )
            }

            Slider(
                value = prefs.speechRate.toFloat().coerceIn(0.5f, 2.5f),
                onValueChange = { value ->
                    onUpdatePrefs { it.copy(speechRate = value.toDouble()) }
                },
                valueRange = 0.5f..2.5f,
                modifier = Modifier.testTag("speech_rate_slider"),
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ratePresets.forEach { preset ->
                    val selected = kotlin.math.abs(prefs.speechRate - preset) < 0.08
                    FilterChip(
                        selected = selected,
                        onClick = { onUpdatePrefs { it.copy(speechRate = preset) } },
                        label = { Text("${String.format(Locale.US, "%.2g×", preset)}") },
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    )
                }
            }

            AvaReadableTextRow(
                utteranceId = "speech_pitch_label",
                text = "زیر و بمی صدا: ${String.format(Locale.US, "%.2f", prefs.speechPitch)}",
                speechText = "زیر و بمی صدا ${String.format(Locale.US, "%.2f", prefs.speechPitch)} است.",
                style = MaterialTheme.typography.titleSmall,
                compactButton = true,
            )
            Slider(
                value = prefs.speechPitch.toFloat().coerceIn(0.6f, 1.5f),
                onValueChange = { value ->
                    onUpdatePrefs { it.copy(speechPitch = value.toDouble()) }
                },
                valueRange = 0.6f..1.5f,
                modifier = Modifier.testTag("speech_pitch_slider"),
            )
        }
    }
}

@Composable
fun AppearanceContrastCard(
    prefs: AccessibilityPrefs,
    onUpdatePrefs: ((AccessibilityPrefs) -> AccessibilityPrefs) -> Unit,
    modifier: Modifier = Modifier,
) {
    val highContrast = LocalHighContrastMode.current
    val selectedMode = when {
        prefs.highContrast -> "high_contrast"
        prefs.darkMode -> "dark"
        else -> "light"
    }

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = if (highContrast) 1.5.dp else 1.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
        ),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AvaReadableTextRow(
                utteranceId = "appearance_contrast_title",
                text = "ظاهر و کنتراست برنامه (روشن، تیره، کنتراست بالا)",
                readOrder = 4,
                style = MaterialTheme.typography.titleMedium,
                compactButton = true,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val options = listOf(
                    Triple("light", "روشن", Icons.Rounded.LightMode),
                    Triple("dark", "تیره", Icons.Rounded.DarkMode),
                    Triple("high_contrast", "کنتراست بالا", Icons.Rounded.Contrast),
                )
                options.forEach { (key, label, icon) ->
                    val isSelected = selectedMode == key
                    Surface(
                        onClick = {
                            onUpdatePrefs { current ->
                                when (key) {
                                    "light" -> current.copy(darkMode = false, highContrast = false)
                                    "dark" -> current.copy(darkMode = true, highContrast = false)
                                    else -> current.copy(highContrast = true)
                                }
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                        },
                        border = BorderStroke(
                            width = if (isSelected) 2.dp else 1.dp,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                            },
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(68.dp)
                            .testTag("theme_mode_$key"),
                    ) {
                        Column(
                            modifier = Modifier.padding(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = label,
                                tint = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun BilingualAndPersianReadingCard(
    prefs: AccessibilityPrefs,
    onUpdatePrefs: ((AccessibilityPrefs) -> AccessibilityPrefs) -> Unit,
    modifier: Modifier = Modifier,
) {
    val highContrast = LocalHighContrastMode.current

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = if (highContrast) 1.5.dp else 1.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
        ),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AvaReadableTextRow(
                utteranceId = "reading_rules_title",
                text = "خواندن اعداد و ساعت فارسی و متن انگلیسی",
                readOrder = 5,
                style = MaterialTheme.typography.titleMedium,
                compactButton = true,
            )

            AvaSwitchItemRow(
                utteranceId = "switch_persian_num_time_row",
                title = "خواندن اعداد و ساعت فارسی",
                subtitle = "تبدیل روان عددها و ساعت (مثلاً ۱۴:۳۰ ← ساعت چهارده و سی دقیقه)",
                checked = prefs.normalizePersianNumbersAndTime,
                onCheckedChange = { enabled ->
                    onUpdatePrefs { it.copy(normalizePersianNumbersAndTime = enabled) }
                },
                testTag = "switch_persian_numbers_time",
            )

            AvaSwitchItemRow(
                utteranceId = "switch_native_english_row",
                title = "خواندن بومی متن انگلیسی",
                subtitle = "تشخیص خودکار کلمات انگلیسی و خواندن با لهجه بومی English",
                checked = prefs.bilingualAutoDetect,
                onCheckedChange = { enabled ->
                    onUpdatePrefs { it.copy(bilingualAutoDetect = enabled) }
                },
                testTag = "switch_native_english",
            )
        }
    }
}

@Composable
fun TalkBackEngineCard(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val highContrast = LocalHighContrastMode.current
    val currentDefaultTts = remember(context) {
        runCatching {
            Settings.Secure.getString(context.contentResolver, "tts_default_synth")
        }.getOrNull().orEmpty()
    }
    val isAvaSelectedAsSystemTts = currentDefaultTts == context.packageName

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
        ),
        border = if (highContrast) BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline) else null,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AvaReadableTextRow(
                utteranceId = "talkback_engine_title",
                text = "انتخاب آوا به عنوان موتور TalkBack",
                readOrder = 6,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                compactButton = true,
            )
            AvaReadableTextRow(
                utteranceId = "talkback_engine_status",
                text = if (isAvaSelectedAsSystemTts) {
                    "آوا هم‌اکنون به عنوان موتور پیش‌فرض گفتار سیستم و TalkBack انتخاب شده است."
                } else {
                    "برای استفاده از صدای پریسا و مانا در TalkBack و کل اندروید، وارد تنظیمات موتور گفتار شده و «آوا» را انتخاب کنید."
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
                                Intent("com.android.settings.TTS_SETTINGS").apply {
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                }
                            )
                        }.onFailure {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                    }
                                )
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("select_ava_tts_engine_btn"),
                ) {
                    Icon(Icons.Rounded.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("انتخاب آوا در TTS")
                }

                OutlinedButton(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                }
                            )
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("open_talkback_settings_btn"),
                ) {
                    Icon(Icons.Rounded.AccessibilityNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("تنظیمات TalkBack")
                }
            }
        }
    }
}

@Composable
fun AvaSwitchItemRow(
    utteranceId: String,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
    readOrder: Int? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            AvaReadableTextRow(
                utteranceId = utteranceId,
                text = title,
                speechText = "$title. $subtitle. وضعیت فعلی: ${if (checked) "فعال" else "غیرفعال"}",
                readOrder = readOrder,
                style = MaterialTheme.typography.titleSmall,
                compactButton = true,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag(testTag),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PersianLanguagePackCard(
    packStatus: PersianPackStatus,
    onDownloadPack: () -> Unit,
    onDeletePack: () -> Unit,
    onRefreshRepos: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val highContrast = LocalHighContrastMode.current

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = if (packStatus.isInstalled) {
                MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        border = BorderStroke(
            width = if (packStatus.isInstalled || highContrast) 1.5.dp else 1.dp,
            color = if (packStatus.isInstalled) {
                MaterialTheme.colorScheme.tertiary
            } else {
                MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
            },
        ),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                AvaReadableTextRow(
                    utteranceId = "persian_pack_title",
                    text = "بسته زبان فارسی (mallahyari / tiny-ava)",
                    readOrder = 7,
                    style = MaterialTheme.typography.titleMedium,
                    compactButton = true,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = onRefreshRepos,
                    enabled = !packStatus.isDownloading,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("refresh_mallahyari_repos_btn"),
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "به‌روزرسانی لیست مخزن")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "منبع: ${packStatus.sourceUrl}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(packStatus.sourceUrl)).apply {
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                }
                            )
                        }
                    },
                    modifier = Modifier.minimumInteractiveComponentSize(),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("مشاهده لینک")
                }
            }

            AvaReadableTextRow(
                utteranceId = "persian_pack_status",
                text = packStatus.statusMessage,
                style = MaterialTheme.typography.bodyMedium,
                compactButton = true,
            )

            if (packStatus.isInstalled) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = "نصب‌شده: ${packStatus.voiceName} • ${packStatus.sampleRateHz} Hz • ${packStatus.ipaSymbolCount} نشانه آوایی IPA",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }

            if (packStatus.isDownloading) {
                LinearProgressIndicator(
                    progress = { packStatus.progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp),
                )
                Text(
                    text = "${(packStatus.progressFraction * 100).toInt()}% • ${PersianPackRepository.formatMegabytes(packStatus.downloadedBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            if (packStatus.repos.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    packStatus.repos.take(6).forEach { repo ->
                        AssistChip(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(repo.htmlUrl)).apply {
                                            flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                        }
                                    )
                                }
                            },
                            label = { Text("${repo.name} ★${repo.stars}") },
                            modifier = Modifier.minimumInteractiveComponentSize(),
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onDownloadPack,
                    enabled = !packStatus.isDownloading,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("download_persian_pack_btn"),
                ) {
                    Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        if (packStatus.isDownloading) {
                            "در حال دریافت..."
                        } else if (packStatus.isInstalled) {
                            "دریافت مجدد / آپدیت"
                        } else {
                            "دریافت بسته زبان فارسی"
                        }
                    )
                }

                if (packStatus.isInstalled && !packStatus.isDownloading) {
                    OutlinedButton(
                        onClick = onDeletePack,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("delete_persian_pack_btn"),
                    ) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = "حذف بسته",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }

            OutlinedButton(
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                            }
                        )
                    }.onFailure {
                        runCatching {
                            context.startActivity(
                                Intent("com.android.settings.TTS_SETTINGS").apply {
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                }
                            )
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("install_system_tts_data_btn"),
            ) {
                Icon(Icons.Rounded.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("نصب بسته صدای فارسی سیستم اندروید (TTS)")
            }
        }
    }
}

