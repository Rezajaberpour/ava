package com.example.ui.screens

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.ContentPasteGo
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AccessibilityPrefs
import com.example.data.PersianPackStatus
import com.example.speech.SpeechUiState
import com.example.ui.components.AppearanceContrastCard
import com.example.ui.components.AvaFloatingSpeakButton
import com.example.ui.components.AvaReadableTextRow
import com.example.ui.components.BilingualAndPersianReadingCard
import com.example.ui.components.LocalAvaController
import com.example.ui.components.PersianLanguagePackCard
import com.example.ui.components.SpeechRateAndPitchCard
import com.example.ui.components.TalkBackEngineCard
import com.example.ui.components.VoicePersonaSelectorCard
import com.example.ui.theme.LocalHighContrastMode

private const val CUSTOM_READER_UTTERANCE_ID = "reader_custom_text"
private const val BILINGUAL_SAMPLE_TEXT =
    "سلام! من آوا هستم و می‌توانم متون فارسی و English را با صدای طبیعی بخوانم. ساعت ۱۴:۳۰ جلسه با ۱۲ نفر برگزار می‌شود."

@Composable
fun ReaderHomeScreen(
    prefs: AccessibilityPrefs,
    speechState: SpeechUiState,
    persianPackStatus: PersianPackStatus,
    isFloatingOverlayActive: Boolean,
    onToggleFloatingOverlay: (Boolean) -> Unit,
    onUpdatePrefs: ((AccessibilityPrefs) -> AccessibilityPrefs) -> Unit,
    onDownloadPersianPack: () -> Unit,
    onDeletePersianPack: () -> Unit,
    onRefreshMallahyariRepos: () -> Unit,
    onExportWav: (String) -> Unit,
    onClipboardEmptyNotify: () -> Unit,
    onEmptyTextNotify: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val controller = LocalAvaController.current
    val highContrast = LocalHighContrastMode.current
    val context = LocalContext.current

    var readerText by rememberSaveable { mutableStateOf("") }
    val isSpeakingCustom =
        speechState.isSpeaking && speechState.activeUtteranceId == CUSTOM_READER_UTTERANCE_ID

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
            item(key = "floating_screen_button_card") {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = if (isFloatingOverlayActive) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                        } else {
                            MaterialTheme.colorScheme.surface
                        }
                    ),
                    border = BorderStroke(
                        width = if (highContrast || isFloatingOverlayActive) 1.5.dp else 1.dp,
                        color = if (isFloatingOverlayActive) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                        },
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.img_ava_welcome),
                                contentDescription = "آوا، خوانشگر روان فارسی و انگلیسی",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(CircleShape),
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                AvaReadableTextRow(
                                    utteranceId = "floating_card_title",
                                    text = "دکمه شناور روی صفحه اندروید",
                                    speechText = "دکمه شناور روی صفحه اندروید. وضعیت فعلی: ${if (isFloatingOverlayActive) "روشن" else "خاموش"}",
                                    readOrder = 1,
                                    style = MaterialTheme.typography.titleMedium,
                                    compactButton = true,
                                )
                                Text(
                                    text = if (isFloatingOverlayActive) {
                                        "فعال است — دایره کوچک روی تمام برنامه‌ها نمایش داده می‌شود"
                                    } else {
                                        "خاموش است — برای خواندن متن هر صفحه کلید را روشن کنید"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = isFloatingOverlayActive,
                                onCheckedChange = onToggleFloatingOverlay,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("floating_overlay_switch"),
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.GraphicEq,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = "${speechState.voiceStatusLabel} • صدا: ${prefs.voicePersonaEnum.displayNameFa}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            item(key = "voice_persona_card") {
                VoicePersonaSelectorCard(
                    selectedPersona = prefs.voicePersonaEnum,
                    onSelectPersona = { persona ->
                        onUpdatePrefs { it.copy(voicePersona = persona.id) }
                    },
                    onPreviewPersona = { persona ->
                        controller?.speechEngine?.speakBlocks(
                            groupUtteranceId = "preview_voice_${persona.id}",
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

            item(key = "quick_text_reader_card") {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(
                        width = if (highContrast) 1.5.dp else 1.dp,
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            AvaReadableTextRow(
                                utteranceId = "quick_reader_title",
                                text = "روخوانی متن فارسی و انگلیسی",
                                readOrder = 3,
                                style = MaterialTheme.typography.titleMedium,
                                compactButton = true,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    readerText = BILINGUAL_SAMPLE_TEXT
                                    controller?.speak(CUSTOM_READER_UTTERANCE_ID, BILINGUAL_SAMPLE_TEXT)
                                },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("load_sample_text_btn"),
                            ) {
                                Icon(Icons.Rounded.Hearing, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("متن نمونه")
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = readerText,
                                onValueChange = { readerText = it },
                                placeholder = {
                                    Text("متن فارسی، ساعت و اعداد یا متن English را اینجا بنویسید...")
                                },
                                minLines = 3,
                                maxLines = 7,
                                shape = RoundedCornerShape(16.dp),
                                trailingIcon = {
                                    if (readerText.isNotEmpty()) {
                                        IconButton(
                                            onClick = { readerText = "" },
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .testTag("reader_clear_btn"),
                                        ) {
                                            Icon(Icons.Rounded.Clear, contentDescription = "پاک کردن متن")
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("reader_text_input"),
                            )
                            AvaFloatingSpeakButton(
                                utteranceId = "reader_field_speak",
                                textToRead = readerText.ifBlank {
                                    "کادر متن روخوانی خالی است. متن خود را وارد کنید یا از کلیپ‌بورد بخوانید."
                                },
                            )
                        }

                        Button(
                            onClick = {
                                if (isSpeakingCustom) {
                                    controller?.speechEngine?.stop()
                                } else if (readerText.isBlank()) {
                                    onEmptyTextNotify()
                                } else {
                                    controller?.speak(CUSTOM_READER_UTTERANCE_ID, readerText)
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("reader_play_stop_btn"),
                        ) {
                            Icon(
                                imageVector = if (isSpeakingCustom) Icons.Rounded.Stop else Icons.Rounded.RecordVoiceOver,
                                contentDescription = null,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(if (isSpeakingCustom) "توقف خواندن" else "خواندن روان متن")
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val clipText = readClipboard(context)
                                    if (clipText.isBlank()) {
                                        onClipboardEmptyNotify()
                                    } else {
                                        readerText = clipText
                                        controller?.speak(CUSTOM_READER_UTTERANCE_ID, clipText)
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("clipboard_read_btn"),
                            ) {
                                Icon(Icons.Rounded.ContentPasteGo, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("خواندن از کلیپ‌بورد")
                            }

                            OutlinedButton(
                                onClick = {
                                    if (readerText.isBlank()) {
                                        onEmptyTextNotify()
                                    } else {
                                        onExportWav(readerText)
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("reader_export_wav_btn"),
                            ) {
                                Icon(Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("ذخیره صوت WAV")
                            }
                        }
                    }
                }
            }

            item(key = "speech_rate_pitch_card") {
                SpeechRateAndPitchCard(
                    prefs = prefs,
                    onUpdatePrefs = onUpdatePrefs,
                )
            }

            item(key = "appearance_contrast_card") {
                AppearanceContrastCard(
                    prefs = prefs,
                    onUpdatePrefs = onUpdatePrefs,
                )
            }

            item(key = "persian_english_reading_card") {
                BilingualAndPersianReadingCard(
                    prefs = prefs,
                    onUpdatePrefs = onUpdatePrefs,
                )
            }

            item(key = "persian_language_pack_card") {
                PersianLanguagePackCard(
                    packStatus = persianPackStatus,
                    onDownloadPack = onDownloadPersianPack,
                    onDeletePack = onDeletePersianPack,
                    onRefreshRepos = onRefreshMallahyariRepos,
                )
            }

            item(key = "talkback_engine_card") {
                TalkBackEngineCard()
            }
        }
    }
}

private fun readClipboard(context: Context): String {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return ""
    return cm.primaryClip?.takeIf { it.itemCount > 0 }
        ?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
}
