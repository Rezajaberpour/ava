package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.LexiconEntry
import com.example.data.UiState
import com.example.ui.components.AvaFloatingSpeakButton
import com.example.ui.components.AvaReadableTextRow
import com.example.ui.theme.LocalHighContrastMode

@Composable
fun LexiconScreen(
    lexiconState: UiState<List<LexiconEntry>>,
    isSaving: Boolean,
    onAddEntry: (term: String, pronunciation: String, onSuccess: () -> Unit) -> Unit,
    onDeleteEntry: (entryId: String) -> Unit,
    onSeedStarters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var term by remember { mutableStateOf("") }
    var pronunciation by remember { mutableStateOf("") }
    var validationError by remember { mutableStateOf<String?>(null) }
    val highContrast = LocalHighContrastMode.current

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 84.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "lexicon_intro") {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                    ),
                    border = if (highContrast) BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline) else null,
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AvaReadableTextRow(
                            utteranceId = "lexicon_title",
                            text = "واژه‌نامه تلفظ سفارشی آوا",
                            readOrder = 1,
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        AvaReadableTextRow(
                            utteranceId = "lexicon_desc",
                            text = "با الهام از tiny-ava، می‌توانید برای کلمات انگلیسی، اختصارها یا اصطلاحات خاص، تلفظ روان فارسی تعریف کنید تا هنگام روخوانی متون به‌درستی تلفظ شوند.",
                            readOrder = 2,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            compactButton = true,
                        )
                    }
                }
            }

            item(key = "lexicon_form") {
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
                            utteranceId = "lexicon_form_title",
                            text = "افزودن قانون تلفظ جدید",
                            readOrder = 3,
                            style = MaterialTheme.typography.titleMedium,
                            compactButton = true,
                        )

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = term,
                                onValueChange = {
                                    if (it.length <= 60) {
                                        term = it
                                        validationError = null
                                    }
                                },
                                label = { Text("واژه یا اختصار (مثلاً TTS)") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("lexicon_term_input"),
                            )
                            AvaFloatingSpeakButton(
                                utteranceId = "lexicon_term_speak",
                                textToRead = if (term.isBlank()) "کادر واژه اصلی" else term,
                                compact = true,
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = pronunciation,
                                onValueChange = {
                                    if (it.length <= 120) {
                                        pronunciation = it
                                        validationError = null
                                    }
                                },
                                label = { Text("نحوه خوانش روان فارسی") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("lexicon_pron_input"),
                            )
                            AvaFloatingSpeakButton(
                                utteranceId = "lexicon_pron_speak",
                                textToRead = if (pronunciation.isBlank()) "کادر تلفظ روان فارسی" else pronunciation,
                                compact = true,
                            )
                        }

                        if (validationError != null) {
                            AvaReadableTextRow(
                                utteranceId = "lexicon_err",
                                text = validationError.orEmpty(),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                                compactButton = true,
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = {
                                    if (term.isBlank() || pronunciation.isBlank()) {
                                        validationError = "هر دو فیلد واژه و تلفظ فارسی الزامی است."
                                    } else {
                                        onAddEntry(term, pronunciation) {
                                            term = ""
                                            pronunciation = ""
                                        }
                                    }
                                },
                                enabled = !isSaving,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp)
                                    .testTag("lexicon_add_button"),
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("ثبت در واژه‌نامه")
                            }
                        }
                    }
                }
            }

            when (lexiconState) {
                is UiState.Loading -> {
                    item(key = "lexicon_loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                }

                is UiState.Error -> {
                    item(key = "lexicon_error") {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.errorContainer,
                        ) {
                            AvaReadableTextRow(
                                utteranceId = "lexicon_err_msg",
                                text = lexiconState.message,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                }

                is UiState.Success -> {
                    val entries = lexiconState.data
                    if (entries.isEmpty()) {
                        item(key = "lexicon_empty") {
                            Card(
                                shape = MaterialTheme.shapes.large,
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    AvaReadableTextRow(
                                        utteranceId = "lexicon_empty_msg",
                                        text = "هنوز واژه سفارشی ثبت نشده است. می‌توانید بسته پیشنهادی اصطلاحات پرکاربرد را بارگذاری کنید.",
                                        readOrder = 4,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    OutlinedButton(
                                        onClick = onSeedStarters,
                                        enabled = !isSaving,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("lexicon_seed_button"),
                                    ) {
                                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("بارگذاری واژه‌نامه پیشنهادی (TTS, UI, API, ...)")
                                    }
                                }
                            }
                        }
                    } else {
                        itemsIndexed(entries, key = { _, item -> item.id }) { idx, entry ->
                            Card(
                                shape = MaterialTheme.shapes.medium,
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    AvaReadableTextRow(
                                        utteranceId = "lex_entry_${entry.id}",
                                        text = "${entry.term}  ←  ${entry.pronunciation}",
                                        speechText = "واژه ${entry.term} به صورت ${entry.pronunciation} خوانده می‌شود.",
                                        readOrder = 10 + idx,
                                        style = MaterialTheme.typography.bodyLarge,
                                        compactButton = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(
                                        onClick = { onDeleteEntry(entry.id) },
                                        modifier = Modifier.minimumInteractiveComponentSize(),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = "حذف ${entry.term}",
                                            tint = MaterialTheme.colorScheme.error,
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
}
