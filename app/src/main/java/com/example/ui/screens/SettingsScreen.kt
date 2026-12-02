package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.AccessibilityPrefs
import com.example.data.PersianPackStatus
import com.example.speech.SpeechUiState
import com.example.ui.components.AppearanceContrastCard
import com.example.ui.components.AvaReadableTextRow
import com.example.ui.components.AvaSwitchItemRow
import com.example.ui.components.BilingualAndPersianReadingCard
import com.example.ui.components.LocalAvaController
import com.example.ui.components.PersianLanguagePackCard
import com.example.ui.components.SpeechRateAndPitchCard
import com.example.ui.components.TalkBackEngineCard
import com.example.ui.components.VoicePersonaSelectorCard
import com.example.ui.theme.LocalHighContrastMode

@Composable
fun SettingsScreen(
    prefs: AccessibilityPrefs,
    speechState: SpeechUiState,
    persianPackStatus: PersianPackStatus,
    isFloatingOverlayActive: Boolean,
    onToggleFloatingOverlay: (Boolean) -> Unit,
    onUpdatePrefs: ((AccessibilityPrefs) -> AccessibilityPrefs) -> Unit,
    onDownloadPersianPack: () -> Unit,
    onDeletePersianPack: () -> Unit,
    onRefreshMallahyariRepos: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val controller = LocalAvaController.current
    val highContrast = LocalHighContrastMode.current

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 92.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "voice_engine_card") {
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
                            utteranceId = "settings_title",
                            text = "تنظیمات گفتار و دسترس‌پذیری آوا",
                            readOrder = 1,
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        AvaReadableTextRow(
                            utteranceId = "settings_engine_status",
                            text = "${speechState.voiceStatusLabel} • صدای فعال: ${prefs.voicePersonaEnum.displayNameFa}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            compactButton = true,
                        )
                        OutlinedButton(
                            onClick = {
                                controller?.speak(
                                    "settings_voice_test",
                                    "سلام! من ${prefs.voicePersonaEnum.displayNameFa} هستم. ساعت ۱۴:۳۰ و ۱۲ متن English با صدای روان آماده خواندن است."
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("settings_test_voice_button"),
                        ) {
                            Icon(Icons.Rounded.RecordVoiceOver, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("آزمایش خوانش دوزبانه فارسی و انگلیسی")
                        }
                    }
                }
            }

            item(key = "settings_voice_persona_card") {
                VoicePersonaSelectorCard(
                    selectedPersona = prefs.voicePersonaEnum,
                    onSelectPersona = { persona ->
                        onUpdatePrefs { it.copy(voicePersona = persona.id) }
                    },
                    onPreviewPersona = { persona ->
                        controller?.speechEngine?.speakBlocks(
                            groupUtteranceId = "settings_preview_${persona.id}",
                            blocks = listOf(persona.samplePhraseFa),
                            lexicon = controller.lexicon,
                            speechRate = prefs.speechRate.toFloat(),
                            speechPitch = prefs.speechPitch.toFloat(),
                            fluentPauseMode = prefs.fluentPauseMode,
                            bilingualAutoDetect = prefs.bilingualAutoDetect,
                            normalizeNumbersAndTime = prefs.normalizePersianNumbersAndTime,
                            voicePersona = persona,
                        )
                    },
                )
            }

            item(key = "settings_speech_sliders") {
                SpeechRateAndPitchCard(
                    prefs = prefs,
                    onUpdatePrefs = onUpdatePrefs,
                )
            }

            item(key = "settings_appearance_card") {
                AppearanceContrastCard(
                    prefs = prefs,
                    onUpdatePrefs = onUpdatePrefs,
                )
            }

            item(key = "settings_reading_rules_card") {
                BilingualAndPersianReadingCard(
                    prefs = prefs,
                    onUpdatePrefs = onUpdatePrefs,
                )
            }

            item(key = "settings_extra_switches") {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        AvaSwitchItemRow(
                            utteranceId = "settings_floating_overlay_toggle",
                            title = "دکمه شناور روی صفحه اندروید",
                            subtitle = "نمایش دایره کوچک روی صفحه برای خواندن متن دیده‌شده در هر زمان و خاموش کردن آن",
                            checked = isFloatingOverlayActive,
                            onCheckedChange = onToggleFloatingOverlay,
                            testTag = "settings_floating_overlay_switch",
                        )

                        AvaSwitchItemRow(
                            utteranceId = "toggle_fluent_pause",
                            title = "خوانش روان با مکث طبیعی",
                            subtitle = "جدا کردن جملات طولانی با مکث کوتاه برای درک بهتر و بدون شتاب",
                            checked = prefs.fluentPauseMode,
                            onCheckedChange = { enabled ->
                                onUpdatePrefs { it.copy(fluentPauseMode = enabled) }
                            },
                            testTag = "switch_fluent_pause",
                        )

                        AvaSwitchItemRow(
                            utteranceId = "toggle_auto_read",
                            title = "اعلام صوتی خودکار پیام‌ها",
                            subtitle = "خواندن خودکار اعلان‌ها پس از تغییر وضعیت دکمه شناور یا ذخیره فایل صوتی",
                            checked = prefs.autoReadFeedback,
                            onCheckedChange = { enabled ->
                                onUpdatePrefs { it.copy(autoReadFeedback = enabled) }
                            },
                            testTag = "switch_auto_read",
                        )

                        AvaSwitchItemRow(
                            utteranceId = "toggle_large_text",
                            title = "بزرگ‌نمایی نوشتار",
                            subtitle = "افزایش اندازه فونت تمام متون و دکمه‌ها برای مطالعه راحت‌تر",
                            checked = prefs.largeTextScale,
                            onCheckedChange = { enabled ->
                                onUpdatePrefs { it.copy(largeTextScale = enabled) }
                            },
                            testTag = "switch_large_text",
                        )
                    }
                }
            }

            item(key = "settings_persian_pack_card") {
                PersianLanguagePackCard(
                    packStatus = persianPackStatus,
                    onDownloadPack = onDownloadPersianPack,
                    onDeletePack = onDeletePersianPack,
                    onRefreshRepos = onRefreshMallahyariRepos,
                )
            }

            item(key = "settings_talkback_card") {
                TalkBackEngineCard()
            }
        }
    }
}
