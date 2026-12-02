package com.example

import com.example.ai.AvaMultilingualAiEngine
import com.example.ai.PcmAudioRecorder
import com.example.captions.SubtitleParser
import com.example.data.AvaLanguage
import com.example.data.AvaVoicePersona
import com.example.data.CaptionSourceLanguage
import com.example.data.DictationEngineMode
import com.example.data.LexiconEntry
import com.example.speech.AndroidSpeechRecognizerBridge
import com.example.speech.PersianG2pTokenizer
import com.example.speech.PersianTextNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Local JVM unit tests covering Persian TTS G2P, normalization, SRT parsing,
 * WAV encoding, speech cleanup, and tiny-ava pack parsing without network access.
 */
class ExampleUnitTest {

    @Test
    fun addition_isCorrect() {
        assertEquals(4, 2 + 2)
    }

    @Test
    fun `persian normalizer converts numbers time and custom lexicon fluently`() {
        val lexicon = listOf(
            LexiconEntry(id = "1", term = "TTS", pronunciation = "تبدیل متن به گفتار")
        )
        val input = "جلسه TTS ساعت ۱۴:۳۰ با ۱۲ شرکت‌کننده"
        val normalized = PersianTextNormalizer.normalizeForSpeech(input, lexicon)
        assertTrue(normalized.contains("تبدیل متن به گفتار"))
        assertTrue(normalized.contains("ساعت چهارده و سی دقیقه"))
        assertTrue(normalized.contains("دوازده"))
    }

    @Test
    fun `bilingual segmentation separates Persian and English clauses cleanly`() {
        val input = "بررسی پروژه Android Studio ساعت ۱۴:۳۰ و ارسال گزارش"
        val segments = PersianTextNormalizer.normalizeAndSegmentForSpeech(
            rawText = input,
            lexicon = emptyList(),
            bilingualAutoDetect = true,
            fluentPauseMode = true,
        )
        assertTrue(segments.any { !it.isEnglish && it.text.contains("بررسی پروژه") })
        assertTrue(segments.any { it.isEnglish && it.text == "Android Studio" })
        assertTrue(segments.any { !it.isEnglish && it.text.contains("ساعت چهارده و سی دقیقه") })

        val pureEnglish = PersianTextNormalizer.normalizeAndSegmentForSpeech(
            rawText = "Finish Compose unit tests at 10:30",
            bilingualAutoDetect = true,
            fluentPauseMode = true,
        )
        assertEquals(1, pureEnglish.size)
        assertTrue(pureEnglish.first().isEnglish)
        assertFalse(pureEnglish.first().text.contains("ساعت"))
    }

    @Test
    fun `voice personas Parisa and Mana have distinct profiles and normalizer toggle works`() {
        assertEquals("پریسا", AvaVoicePersona.PARISA.displayNameFa)
        assertEquals("مانا", AvaVoicePersona.MANA.displayNameFa)
        assertTrue(AvaVoicePersona.MANA.pitchMultiplier > AvaVoicePersona.PARISA.pitchMultiplier)

        val raw = "جلسه ساعت ۱۴:۳۰ با ۱۲ نفر"
        val normalized = PersianTextNormalizer.normalizeForSpeech(raw, normalizeNumbersAndTime = true)
        assertTrue(normalized.contains("ساعت چهارده و سی دقیقه"))
        assertTrue(normalized.contains("دوازده"))

        val unexpanded = PersianTextNormalizer.normalizeForSpeech(raw, normalizeNumbersAndTime = false)
        assertTrue(unexpanded.contains("14:30"))
        assertTrue(unexpanded.contains("12"))
    }

    @Test
    fun `wav encoder generates valid 44-byte RIFF WAVE header and multilingual options exist`() {
        val pcm = ByteArray(3200) { 0x10 }
        val wav = PcmAudioRecorder.encodePcmToWav(pcm, sampleRate = 16000)
        assertEquals(3244, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))

        val codes = AvaLanguage.entries.map { it.code }
        assertTrue(codes.containsAll(listOf("fa", "en", "ar", "es")))
    }

    @Test
    fun `speech recognizer cleanup normalizes Persian letters and quota errors map cleanly to Persian`() {
        val cleaned = AndroidSpeechRecognizerBridge.cleanRecognizedText(
            raw = "سلام يار عزيز كتاب Android Studio ?",
            language = AvaLanguage.PERSIAN,
        )
        assertTrue(cleaned.contains("یار"))
        assertTrue(cleaned.contains("کتاب"))
        assertTrue(cleaned.contains("Android Studio"))
        assertTrue(cleaned.endsWith("؟"))

        val quotaEx = IllegalStateException("Quota exceeded for metric: generativelanguage.googleapis.com/free_tier_requests")
        assertTrue(AvaMultilingualAiEngine.isQuotaError(quotaEx))
        val friendly = AvaMultilingualAiEngine.toFriendlyPersianError(quotaEx)
        assertFalse(friendly.contains("https://"))
        assertTrue(friendly.contains("سهمیه"))

        assertEquals("en-US", CaptionSourceLanguage.ENGLISH.speechLocaleTag)
        assertEquals("fa-IR", CaptionSourceLanguage.PERSIAN.speechLocaleTag)
        assertEquals(DictationEngineMode.AUTO_HYBRID, DictationEngineMode.fromId("unknown"))
    }

    @Test
    fun `tiny-ava Persian G2P tokenizer encodes IPA symbols and 3-class stress-ezafe channel`() {
        val table = PersianG2pTokenizer.loadSymbolTable(null)
        assertTrue(table.size >= 40)

        val encoded = PersianG2pTokenizer.encodePersianText("کتابِ آوا", table)
        assertTrue(encoded.phonemeIds.isNotEmpty())
        assertEquals(encoded.phonemeIds.size, encoded.stressEzafeIds.size)
        assertTrue(encoded.stressEzafeIds.any { it == 2L })
        assertTrue(encoded.stressEzafeIds.any { it == 1L })
        assertTrue(encoded.ipaString.contains(" "))
    }

    @Test
    fun `subtitle parser parses SRT and VTT cues accurately and formats SRT output`() {
        val sampleSrt = """
            1
            00:00:01,000 --> 00:00:03,500
            <i>Hello world</i>

            2
            00:00:04,000 --> 00:00:06,200
            زیرنویس آزمایشی فارسی
        """.trimIndent()

        val cues = SubtitleParser.parse(sampleSrt)
        assertEquals(2, cues.size)
        assertEquals("Hello world", cues[0].text)
        assertEquals(1000L, cues[0].startMs)
        assertEquals(3500L, cues[0].endMs)

        val hit = SubtitleParser.findCueAt(cues, 4500L)
        assertEquals("زیرنویس آزمایشی فارسی", hit?.text)

        val formatted = SubtitleParser.formatAsSrt(cues)
        assertTrue(formatted.contains("00:00:01,000 --> 00:00:03,500"))
        assertTrue(formatted.contains("زیرنویس آزمایشی فارسی"))
    }
}
