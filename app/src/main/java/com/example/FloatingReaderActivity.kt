package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.AccessibilityPrefs
import com.example.data.AvaDatabase
import com.example.data.AvaRepository
import com.example.data.LexiconEntry
import com.example.data.LocalPrefsDataStore
import com.example.speech.AvaSpeechEngine
import com.example.ui.components.AvaController
import com.example.ui.components.AvaFloatingSpeakButton
import com.example.ui.components.AvaReadableTextRow
import com.example.ui.components.LocalAvaController
import com.example.ui.theme.AvaTaskTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Zero-permission system-wide floating reader popup triggered from Android text selection
 * ("خواندن با آوا" via ACTION_PROCESS_TEXT) or Share sheet (ACTION_SEND).
 */
class FloatingReaderActivity : ComponentActivity() {

    private lateinit var speechEngine: AvaSpeechEngine
    private lateinit var localPrefsDataStore: LocalPrefsDataStore
    private lateinit var repository: AvaRepository

    private var incomingTextState by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        speechEngine = AvaSpeechEngine(applicationContext)
        localPrefsDataStore = LocalPrefsDataStore(applicationContext)
        val db = AvaDatabase.getInstance(applicationContext)
        repository = AvaRepository(db.lexiconDao())
        incomingTextState = extractIncomingText(intent)

        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                FloatingReaderContent(
                    incomingText = incomingTextState,
                    speechEngine = speechEngine,
                    localPrefsDataStore = localPrefsDataStore,
                    repository = repository,
                    onClose = { finish() },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incomingTextState = extractIncomingText(intent)
    }

    private fun extractIncomingText(intent: Intent?): String {
        if (intent == null) return ""
        val processText = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
        return (processText ?: sharedText).orEmpty().trim()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::speechEngine.isInitialized) {
            speechEngine.shutdown()
        }
    }
}

@Composable
private fun FloatingReaderContent(
    incomingText: String,
    speechEngine: AvaSpeechEngine,
    localPrefsDataStore: LocalPrefsDataStore,
    repository: AvaRepository,
    onClose: () -> Unit,
) {
    val speechState by speechEngine.state.collectAsStateWithLifecycle()
    val prefs by localPrefsDataStore.prefsFlow.collectAsStateWithLifecycle(
        initialValue = AccessibilityPrefs()
    )
    var lexicon by remember { mutableStateOf<List<LexiconEntry>>(emptyList()) }
    var autoSpoken by remember(incomingText) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        runCatching {
            repository.ensureStarterLexiconIfEmpty()
            lexicon = repository.observeLexicon().first()
        }
    }

    val controller = remember(speechState, prefs, lexicon) {
        AvaController(
            speechEngine = speechEngine,
            speechState = speechState,
            prefs = prefs,
            lexicon = lexicon,
        )
    }

    LaunchedEffect(speechState.isReady, incomingText) {
        if (speechState.isReady && incomingText.isNotBlank() && !autoSpoken) {
            autoSpoken = true
            controller.speak("floating_popup_text", incomingText)
        }
    }

    AvaTaskTheme(
        darkTheme = prefs.darkMode,
        highContrast = prefs.highContrast,
        largeTextScale = prefs.largeTextScale,
    ) {
        CompositionLocalProvider(LocalAvaController provides controller) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.42f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClose,
                    )
                    .padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .widthIn(max = 520.dp)
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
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
                                utteranceId = "floating_popup_header",
                                text = "خوانشگر شناور آوا",
                                style = MaterialTheme.typography.titleMedium,
                                compactButton = true,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = {
                                    speechEngine.stop()
                                    onClose()
                                },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("floating_close_btn"),
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "بستن پنجره خوانشگر")
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 84.dp, max = 240.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState())
                                    .padding(12.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = incomingText.ifBlank { "متنی برای خواندن دریافت نشد." },
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier.weight(1f),
                                )
                                if (incomingText.isNotBlank()) {
                                    AvaFloatingSpeakButton(
                                        utteranceId = "floating_popup_text",
                                        textToRead = incomingText,
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            AssistChip(
                                onClick = {
                                    val nextRate = when {
                                        prefs.speechRate < 0.95 -> 1.0
                                        prefs.speechRate < 1.2 -> 1.25
                                        prefs.speechRate < 1.45 -> 1.5
                                        prefs.speechRate < 1.95 -> 2.0
                                        prefs.speechRate < 2.4 -> 2.5
                                        else -> 0.85
                                    }
                                    scope.launch {
                                        localPrefsDataStore.save(prefs.copy(speechRate = nextRate))
                                    }
                                },
                                label = {
                                    Text("سرعت: ${String.format(Locale.US, "%.2g×", prefs.speechRate)}")
                                },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Speed, contentDescription = null)
                                },
                                modifier = Modifier.minimumInteractiveComponentSize(),
                            )

                            Text(
                                text = if (speechState.isSpeaking) "در حال خواندن..." else "آماده خوانش",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = {
                                    if (speechState.isSpeaking) {
                                        speechEngine.stop()
                                    } else if (incomingText.isNotBlank()) {
                                        controller.speak("floating_popup_text", incomingText)
                                    }
                                },
                                enabled = incomingText.isNotBlank() && speechState.isReady,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("floating_play_stop_btn"),
                            ) {
                                Icon(
                                    imageVector = if (speechState.isSpeaking) Icons.Rounded.Stop else Icons.Rounded.RecordVoiceOver,
                                    contentDescription = null,
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (speechState.isSpeaking) "توقف" else "خواندن")
                            }

                            OutlinedButton(
                                onClick = {
                                    speechEngine.stop()
                                    onClose()
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("floating_dismiss_btn"),
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("بستن")
                            }
                        }
                    }
                }
            }
        }
    }
}
