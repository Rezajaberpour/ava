package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.UUID

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class AvaLanguage(
    val code: String,
    val displayNameFa: String,
    val nativeName: String,
    val bcp47: String,
) {
    PERSIAN("fa", "فارسی", "فارسی", "fa-IR"),
    ENGLISH("en", "انگلیسی", "English", "en-US"),
    ARABIC("ar", "عربی", "العربية", "ar-SA"),
    SPANISH("es", "اسپانیایی", "Español", "es-ES");

    companion object {
        fun fromCode(code: String?): AvaLanguage =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: PERSIAN
    }
}

enum class AvaVoicePersona(
    val id: String,
    val displayNameFa: String,
    val subtitleFa: String,
    val pitchMultiplier: Float,
    val rateMultiplier: Float,
    val samplePhraseFa: String,
) {
    PARISA(
        id = "parisa",
        displayNameFa = "پریسا",
        subtitleFa = "صدای زن گرم و ملایم برای مطالعه طولانی",
        pitchMultiplier = 1.03f,
        rateMultiplier = 0.97f,
        samplePhraseFa = "سلام، من پریسا هستم. متن‌های فارسی و English شما را با لحن آرام و روان می‌خوانم.",
    ),
    MANA(
        id = "mana",
        displayNameFa = "مانا",
        subtitleFa = "صدای زن رسا و شفاف برای پیام‌ها و خبرها",
        pitchMultiplier = 1.16f,
        rateMultiplier = 1.05f,
        samplePhraseFa = "سلام، من مانا هستم. ساعت ۱۴:۳۰ متن‌های فارسی و English شما را با صدای رسا می‌خوانم.",
    );

    companion object {
        fun fromId(id: String?): AvaVoicePersona =
            entries.firstOrNull { it.id == id } ?: PARISA
    }
}

data class OverlineCaptionItem(
    val id: String = UUID.randomUUID().toString(),
    val originalText: String,
    val translatedText: String,
    val detectedLanguage: String,
    val targetLanguage: AvaLanguage,
    val timestampMillis: Long = System.currentTimeMillis(),
)

data class MallahyariRepoSummary(
    val name: String,
    val description: String,
    val htmlUrl: String,
    val stars: Int,
)

data class PersianPackStatus(
    val isInstalled: Boolean = false,
    val isDownloading: Boolean = false,
    val progressFraction: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val statusMessage: String = "بسته زبان فارسی (tiny-ava) هنوز دریافت نشده است.",
    val voiceName: String = "parisa",
    val sampleRateHz: Int = 24000,
    val ipaSymbolCount: Int = 0,
    val sourceUrl: String = "https://github.com/mallahyari/",
    val repos: List<MallahyariRepoSummary> = emptyList(),
    val errorMessage: String? = null,
)

@Entity(tableName = "lexicon")
data class LexiconEntry(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val term: String = "",
    val pronunciation: String = "",
    val createdAtMillis: Long = System.currentTimeMillis(),
)

enum class DictationEngineMode(
    val id: String,
    val labelFa: String,
    val subtitleFa: String,
) {
    AUTO_HYBRID(
        id = "auto",
        labelFa = "هوشمند (فوری + بدون محدودیت)",
        subtitleFa = "استفاده از تشخیص زنده فارسی و English؛ در صورت دسترس نبودن یا نیاز به اصلاح دوزبانه از هوش مصنوعی استفاده می‌کند",
    ),
    DEVICE_SPEECH(
        id = "device",
        labelFa = "تشخیص زنده دستگاه",
        subtitleFa = "تبدیل سریع گفتار فارسی، انگلیسی، عربی و اسپانیایی بدون محدودیت سهمیه روزانه",
    ),
    CLOUD_AI(
        id = "cloud",
        labelFa = "هوش مصنوعی ابری آوا",
        subtitleFa = "تبدیل دقیق جملات ترکیبی فارسی و حفظ کلمات تخصصی English",
    );

    companion object {
        fun fromId(id: String?): DictationEngineMode =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: AUTO_HYBRID
    }
}

enum class CaptionSourceLanguage(
    val code: String,
    val labelFa: String,
    val speechLocaleTag: String,
) {
    AUTO("auto", "خودکار (انگلیسی / فارسی)", "en-US"),
    ENGLISH("en", "انگلیسی (English)", "en-US"),
    PERSIAN("fa", "فارسی (فارسی)", "fa-IR"),
    ARABIC("ar", "عربی (العربية)", "ar-SA"),
    SPANISH("es", "اسپانیایی (Español)", "es-ES");

    fun toAvaLanguageOrNull(): AvaLanguage? = when (this) {
        AUTO -> null
        ENGLISH -> AvaLanguage.ENGLISH
        PERSIAN -> AvaLanguage.PERSIAN
        ARABIC -> AvaLanguage.ARABIC
        SPANISH -> AvaLanguage.SPANISH
    }

    companion object {
        fun fromCode(code: String?): CaptionSourceLanguage =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: ENGLISH
    }
}

data class AccessibilityPrefs(
    val voicePersona: String = AvaVoicePersona.PARISA.id,
    val speechRate: Double = 1.0,
    val speechPitch: Double = 1.0,
    val highContrast: Boolean = false,
    val darkMode: Boolean = false,
    val largeTextScale: Boolean = false,
    val autoReadFeedback: Boolean = true,
    val fluentPauseMode: Boolean = true,
    val normalizePersianNumbersAndTime: Boolean = true,
    val bilingualAutoDetect: Boolean = true,
    val dictationLanguage: String = AvaLanguage.PERSIAN.code,
    val dictationEngineMode: String = DictationEngineMode.AUTO_HYBRID.id,
    val captionSourceLanguage: String = CaptionSourceLanguage.ENGLISH.code,
    val captionTargetLanguage: String = AvaLanguage.PERSIAN.code,
    val showDualCaptions: Boolean = true,
    val dubSubtitlesAloud: Boolean = false,
    val keepEnglishWordsInEnglish: Boolean = true,
) {
    val voicePersonaEnum: AvaVoicePersona
        get() = AvaVoicePersona.fromId(voicePersona)

    val dictationLanguageEnum: AvaLanguage
        get() = AvaLanguage.fromCode(dictationLanguage)

    val dictationEngineModeEnum: DictationEngineMode
        get() = DictationEngineMode.fromId(dictationEngineMode)

    val captionSourceLanguageEnum: CaptionSourceLanguage
        get() = CaptionSourceLanguage.fromCode(captionSourceLanguage)

    val captionTargetLanguageEnum: AvaLanguage
        get() = AvaLanguage.fromCode(captionTargetLanguage)
}
