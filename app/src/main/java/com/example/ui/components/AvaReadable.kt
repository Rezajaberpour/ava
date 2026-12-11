package com.example.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.AccessibilityPrefs
import com.example.data.LexiconEntry
import com.example.speech.AvaSpeechEngine
import com.example.speech.SpeechUiState
import com.example.ui.theme.LocalHighContrastMode

@Immutable
class AvaController(
    val speechEngine: AvaSpeechEngine,
    val speechState: SpeechUiState,
    val prefs: AccessibilityPrefs,
    val lexicon: List<LexiconEntry>,
    val onCycleSpeed: (() -> Unit)? = null,
) {
    private val orderedTexts = mutableStateMapOf<Int, String>()

    fun registerReadable(orderKey: Int, text: String) {
        if (text.isNotBlank()) {
            orderedTexts[orderKey] = text
        }
    }

    fun unregisterReadable(orderKey: Int) {
        orderedTexts.remove(orderKey)
    }

    fun speak(utteranceId: String, text: String) {
        speechEngine.toggleOrSpeak(
            utteranceId = utteranceId,
            rawText = text,
            lexicon = lexicon,
            speechRate = prefs.speechRate.toFloat(),
            speechPitch = prefs.speechPitch.toFloat(),
            fluentPauseMode = prefs.fluentPauseMode,
            bilingualAutoDetect = prefs.bilingualAutoDetect,
            normalizeNumbersAndTime = prefs.normalizePersianNumbersAndTime,
            voicePersona = prefs.voicePersonaEnum,
        )
    }

    fun speakAllRegistered() {
        if (speechState.isSpeaking && speechState.activeUtteranceId == PAGE_UTTERANCE_ID) {
            speechEngine.stop()
            return
        }
        val blocks = orderedTexts.entries
            .sortedBy { it.key }
            .map { it.value }
            .distinct()
        if (blocks.isNotEmpty()) {
            speechEngine.speakBlocks(
                groupUtteranceId = PAGE_UTTERANCE_ID,
                blocks = blocks,
                lexicon = lexicon,
                speechRate = prefs.speechRate.toFloat(),
                speechPitch = prefs.speechPitch.toFloat(),
                fluentPauseMode = prefs.fluentPauseMode,
                bilingualAutoDetect = prefs.bilingualAutoDetect,
                normalizeNumbersAndTime = prefs.normalizePersianNumbersAndTime,
                voicePersona = prefs.voicePersonaEnum,
            )
        }
    }

    companion object {
        const val PAGE_UTTERANCE_ID = "ava_read_entire_page"
    }
}

val LocalAvaController = staticCompositionLocalOf<AvaController?> { null }

/**
 * Floating tactile Read-Aloud button placed directly next to every text block.
 * Meets 48dp minimum touch target, animates while speaking, and supports High-Contrast mode.
 */
@Composable
fun AvaFloatingSpeakButton(
    utteranceId: String,
    textToRead: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val controller = LocalAvaController.current ?: return
    val isThisSpeaking =
        controller.speechState.isSpeaking && controller.speechState.activeUtteranceId == utteranceId
    val highContrast = LocalHighContrastMode.current

    val pulseScale = if (isThisSpeaking) {
        val transition = rememberInfiniteTransition(label = "ava_pulse")
        val scale by transition.animateFloat(
            initialValue = 1f,
            targetValue = 1.1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 550),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "pulse_scale"
        )
        scale
    } else {
        1f
    }

    val containerColor = if (isThisSpeaking) {
        MaterialTheme.colorScheme.secondary
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val contentColor = if (isThisSpeaking) {
        MaterialTheme.colorScheme.onSecondary
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }
    val borderStroke = when {
        isThisSpeaking -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.onSurface)
        highContrast -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)
        else -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
    }

    val visualSize = if (compact) 36.dp else 40.dp
    val iconSize = if (compact) 18.dp else 20.dp
    val semanticText = if (isThisSpeaking) {
        "توقف خواندن متن"
    } else {
        "خواندن متن: $textToRead"
    }

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .testTag("speak_btn_$utteranceId"),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            onClick = { controller.speak(utteranceId, textToRead) },
            shape = CircleShape,
            color = containerColor,
            contentColor = contentColor,
            shadowElevation = if (isThisSpeaking) 8.dp else 4.dp,
            tonalElevation = 4.dp,
            border = borderStroke,
            modifier = Modifier
                .size(visualSize)
                .scale(pulseScale)
                .semantics { contentDescription = semanticText },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (isThisSpeaking) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.VolumeUp,
                    contentDescription = semanticText,
                    modifier = Modifier.size(iconSize),
                )
            }
        }
    }
}

/**
 * Displays any text cleanly alongside its dedicated floating Ava Read-Aloud button,
 * and registers the text in the screen's sequential full-page reader.
 */
@Composable
fun AvaReadableTextRow(
    utteranceId: String,
    text: String,
    modifier: Modifier = Modifier,
    speechText: String = text,
    readOrder: Int? = null,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    color: Color = MaterialTheme.colorScheme.onSurface,
    textDecoration: TextDecoration? = null,
    maxLines: Int = Int.MAX_VALUE,
    compactButton: Boolean = false,
) {
    val controller = LocalAvaController.current
    if (readOrder != null && controller != null) {
        DisposableEffect(readOrder, speechText) {
            controller.registerReadable(readOrder, speechText)
            onDispose { controller.unregisterReadable(readOrder) }
        }
    }

    val isSpeakingThis =
        controller?.speechState?.isSpeaking == true &&
            controller.speechState.activeUtteranceId == utteranceId

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = text,
            style = style,
            color = if (isSpeakingThis) MaterialTheme.colorScheme.primary else color,
            textDecoration = textDecoration,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        AvaFloatingSpeakButton(
            utteranceId = utteranceId,
            textToRead = speechText,
            compact = compactButton,
        )
    }
}

/**
 * Compact floating circular Ava button for reading the entire page fluently or stopping playback.
 */
@Composable
fun FloatingAvaPlayerBar(
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val controller = LocalAvaController.current ?: return
    val speech = controller.speechState
    val highContrast = LocalHighContrastMode.current

    val pulseScale = if (speech.isSpeaking) {
        val transition = rememberInfiniteTransition(label = "ava_circle_pulse")
        val scale by transition.animateFloat(
            initialValue = 1f,
            targetValue = 1.08f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 550),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "ava_circle_scale"
        )
        scale
    } else {
        1f
    }

    val label = if (speech.isSpeaking) "توقف خواندن آوا" else "خواندن کل صفحه با آوا"
    val buttonSize = if (compact) 48.dp else 56.dp
    val iconSize = if (compact) 22.dp else 26.dp

    Surface(
        onClick = {
            if (speech.isSpeaking) {
                controller.speechEngine.stop()
            } else {
                controller.speakAllRegistered()
            }
        },
        shape = CircleShape,
        color = if (speech.isSpeaking) {
            MaterialTheme.colorScheme.secondary
        } else {
            MaterialTheme.colorScheme.primary
        },
        contentColor = if (speech.isSpeaking) {
            MaterialTheme.colorScheme.onSecondary
        } else {
            MaterialTheme.colorScheme.onPrimary
        },
        shadowElevation = 6.dp,
        tonalElevation = 4.dp,
        border = if (highContrast || speech.isSpeaking) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.onSurface)
        } else {
            null
        },
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(buttonSize)
            .scale(pulseScale)
            .semantics { contentDescription = label }
            .testTag("ava_read_page_btn"),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = if (speech.isSpeaking) Icons.Rounded.Stop else Icons.Rounded.RecordVoiceOver,
                contentDescription = label,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}
