package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.avaPrefsDataStore by preferencesDataStore(name = "ava_accessibility_prefs")

class LocalPrefsDataStore(private val context: Context) {

    private object Keys {
        val VOICE_PERSONA = stringPreferencesKey("voice_persona")
        val SPEECH_RATE = doublePreferencesKey("speech_rate")
        val SPEECH_PITCH = doublePreferencesKey("speech_pitch")
        val HIGH_CONTRAST = booleanPreferencesKey("high_contrast")
        val DARK_MODE = booleanPreferencesKey("dark_mode")
        val LARGE_TEXT_SCALE = booleanPreferencesKey("large_text_scale")
        val AUTO_READ_FEEDBACK = booleanPreferencesKey("auto_read_new_task")
        val FLUENT_PAUSE_MODE = booleanPreferencesKey("fluent_pause_mode")
        val NORMALIZE_PERSIAN_NUMBERS_AND_TIME =
            booleanPreferencesKey("normalize_persian_numbers_and_time")
        val BILINGUAL_AUTO_DETECT = booleanPreferencesKey("bilingual_auto_detect")
        val DICTATION_LANGUAGE = stringPreferencesKey("dictation_language")
        val DICTATION_ENGINE_MODE = stringPreferencesKey("dictation_engine_mode")
        val CAPTION_SOURCE_LANGUAGE = stringPreferencesKey("caption_source_language")
        val CAPTION_TARGET_LANGUAGE = stringPreferencesKey("caption_target_language")
        val SHOW_DUAL_CAPTIONS = booleanPreferencesKey("show_dual_captions")
        val DUB_SUBTITLES_ALOUD = booleanPreferencesKey("dub_subtitles_aloud")
        val KEEP_ENGLISH_WORDS = booleanPreferencesKey("keep_english_words_in_english")
    }

    val prefsFlow: Flow<AccessibilityPrefs> = context.avaPrefsDataStore.data.map { prefs ->
        AccessibilityPrefs(
            voicePersona = AvaVoicePersona.fromId(prefs[Keys.VOICE_PERSONA]).id,
            speechRate = prefs[Keys.SPEECH_RATE] ?: 1.0,
            speechPitch = prefs[Keys.SPEECH_PITCH] ?: 1.0,
            highContrast = prefs[Keys.HIGH_CONTRAST] ?: false,
            darkMode = prefs[Keys.DARK_MODE] ?: false,
            largeTextScale = prefs[Keys.LARGE_TEXT_SCALE] ?: false,
            autoReadFeedback = prefs[Keys.AUTO_READ_FEEDBACK] ?: true,
            fluentPauseMode = prefs[Keys.FLUENT_PAUSE_MODE] ?: true,
            normalizePersianNumbersAndTime =
                prefs[Keys.NORMALIZE_PERSIAN_NUMBERS_AND_TIME] ?: true,
            bilingualAutoDetect = prefs[Keys.BILINGUAL_AUTO_DETECT] ?: true,
            dictationLanguage = AvaLanguage.fromCode(prefs[Keys.DICTATION_LANGUAGE]).code,
            dictationEngineMode = DictationEngineMode.fromId(prefs[Keys.DICTATION_ENGINE_MODE]).id,
            captionSourceLanguage = CaptionSourceLanguage.fromCode(prefs[Keys.CAPTION_SOURCE_LANGUAGE]).code,
            captionTargetLanguage = AvaLanguage.fromCode(prefs[Keys.CAPTION_TARGET_LANGUAGE]).code,
            showDualCaptions = prefs[Keys.SHOW_DUAL_CAPTIONS] ?: true,
            dubSubtitlesAloud = prefs[Keys.DUB_SUBTITLES_ALOUD] ?: false,
            keepEnglishWordsInEnglish = prefs[Keys.KEEP_ENGLISH_WORDS] ?: true,
        )
    }

    suspend fun save(prefs: AccessibilityPrefs) {
        context.avaPrefsDataStore.edit { store ->
            store[Keys.VOICE_PERSONA] = AvaVoicePersona.fromId(prefs.voicePersona).id
            store[Keys.SPEECH_RATE] = prefs.speechRate.coerceIn(0.5, 2.5)
            store[Keys.SPEECH_PITCH] = prefs.speechPitch.coerceIn(0.6, 1.5)
            store[Keys.HIGH_CONTRAST] = prefs.highContrast
            store[Keys.DARK_MODE] = prefs.darkMode
            store[Keys.LARGE_TEXT_SCALE] = prefs.largeTextScale
            store[Keys.AUTO_READ_FEEDBACK] = prefs.autoReadFeedback
            store[Keys.FLUENT_PAUSE_MODE] = prefs.fluentPauseMode
            store[Keys.NORMALIZE_PERSIAN_NUMBERS_AND_TIME] = prefs.normalizePersianNumbersAndTime
            store[Keys.BILINGUAL_AUTO_DETECT] = prefs.bilingualAutoDetect
            store[Keys.DICTATION_LANGUAGE] = AvaLanguage.fromCode(prefs.dictationLanguage).code
            store[Keys.DICTATION_ENGINE_MODE] =
                DictationEngineMode.fromId(prefs.dictationEngineMode).id
            store[Keys.CAPTION_SOURCE_LANGUAGE] =
                CaptionSourceLanguage.fromCode(prefs.captionSourceLanguage).code
            store[Keys.CAPTION_TARGET_LANGUAGE] =
                AvaLanguage.fromCode(prefs.captionTargetLanguage).code
            store[Keys.SHOW_DUAL_CAPTIONS] = prefs.showDualCaptions
            store[Keys.DUB_SUBTITLES_ALOUD] = prefs.dubSubtitlesAloud
            store[Keys.KEEP_ENGLISH_WORDS] = prefs.keepEnglishWordsInEnglish
        }
    }
}
