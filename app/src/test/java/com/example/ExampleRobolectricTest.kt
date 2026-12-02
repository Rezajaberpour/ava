package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.AvaDatabase
import com.example.data.AvaRepository
import com.example.data.LexiconEntry
import com.example.speech.PersianTextNormalizer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read app_name string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("آوا", appName)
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
    fun `offline Room repository saves and deletes lexicon entries without login`() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = AvaDatabase.getInstance(context)
            val repo = AvaRepository(db.lexiconDao())

            val addResult = repo.addLexiconEntry("Compose", "کامپوز")
            assertTrue(addResult.isSuccess)

            val entries = repo.observeLexicon().first()
            val created = entries.first { it.term == "Compose" }
            assertEquals("کامپوز", created.pronunciation)

            repo.deleteLexiconEntry(created.id)
            val remaining = repo.observeLexicon().first()
            assertFalse(remaining.any { it.id == created.id })
        }
    }

    @Test
    fun `voice personas Parisa and Mana have distinct profiles and normalizer toggle works`() {
        assertEquals("پریسا", com.example.data.AvaVoicePersona.PARISA.displayNameFa)
        assertEquals("مانا", com.example.data.AvaVoicePersona.MANA.displayNameFa)
        assertTrue(
            com.example.data.AvaVoicePersona.MANA.pitchMultiplier >
                com.example.data.AvaVoicePersona.PARISA.pitchMultiplier
        )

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
        val wav = com.example.ai.PcmAudioRecorder.encodePcmToWav(pcm, sampleRate = 16000)
        assertEquals(3244, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))

        val codes = com.example.data.AvaLanguage.entries.map { it.code }
        assertTrue(codes.containsAll(listOf("fa", "en", "ar", "es")))
    }

    @Test
    fun `persian pack repository parses tiny-ava parisa metadata and inspects local directory`() {
        val sampleJson = """{"voice":"parisa","sample_rate":24000,"symbols":["a","b","c","d"]}"""
        val meta = com.example.data.PersianPackRepository.parseParisaConfigJson(sampleJson)
        assertEquals("parisa", meta.voiceName)
        assertEquals(24000, meta.sampleRateHz)
        assertEquals(4, meta.ipaSymbolCount)

        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = com.example.data.PersianPackRepository(context)
        val status = repo.inspectLocalPackStatus()
        assertEquals("https://github.com/mallahyari/", status.sourceUrl)
    }

    @Test
    fun `speech recognizer cleanup normalizes Persian letters and quota errors map cleanly to Persian`() {
        val cleaned = com.example.speech.AndroidSpeechRecognizerBridge.cleanRecognizedText(
            raw = "سلام يار عزيز كتاب Android Studio ?",
            language = com.example.data.AvaLanguage.PERSIAN,
        )
        assertTrue(cleaned.contains("یار"))
        assertTrue(cleaned.contains("کتاب"))
        assertTrue(cleaned.contains("Android Studio"))
        assertTrue(cleaned.endsWith("؟"))

        val quotaEx = IllegalStateException("Quota exceeded for metric: generativelanguage.googleapis.com/free_tier_requests")
        assertTrue(com.example.ai.AvaMultilingualAiEngine.isQuotaError(quotaEx))
        val friendly = com.example.ai.AvaMultilingualAiEngine.toFriendlyPersianError(quotaEx)
        assertFalse(friendly.contains("https://"))
        assertTrue(friendly.contains("سهمیه"))

        assertEquals("en-US", com.example.data.CaptionSourceLanguage.ENGLISH.speechLocaleTag)
        assertEquals("fa-IR", com.example.data.CaptionSourceLanguage.PERSIAN.speechLocaleTag)
        assertEquals(
            com.example.data.DictationEngineMode.AUTO_HYBRID,
            com.example.data.DictationEngineMode.fromId("unknown")
        )
    }

    @Test
    fun `tiny-ava Persian G2P tokenizer encodes IPA symbols and 3-class stress-ezafe channel`() {
        val table = com.example.speech.PersianG2pTokenizer.loadSymbolTable(null)
        assertTrue(table.size >= 40)

        val encoded = com.example.speech.PersianG2pTokenizer.encodePersianText("کتابِ آوا", table)
        assertTrue(encoded.phonemeIds.isNotEmpty())
        assertEquals(encoded.phonemeIds.size, encoded.stressEzafeIds.size)
        // Ezafe kasra on "کتابِ" emits class 2 in the stress/ezafe channel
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

        val cues = com.example.captions.SubtitleParser.parse(sampleSrt)
        assertEquals(2, cues.size)
        assertEquals("Hello world", cues[0].text)
        assertEquals(1000L, cues[0].startMs)
        assertEquals(3500L, cues[0].endMs)

        val hit = com.example.captions.SubtitleParser.findCueAt(cues, 4500L)
        assertEquals("زیرنویس آزمایشی فارسی", hit?.text)

        val formatted = com.example.captions.SubtitleParser.formatAsSrt(cues)
        assertTrue(formatted.contains("00:00:01,000 --> 00:00:03,500"))
        assertTrue(formatted.contains("زیرنویس آزمایشی فارسی"))
    }

    @Test
    fun `tiny-ava ONNX readiness check and Persian RTL rendering helper behave safely`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertFalse(com.example.speech.TinyAvaOnnxEngine.isModelReady(context))

        val formatted = com.example.ui.theme.AvaPersianRendering.formatMixedRtlText("سلام Android Studio ۱۴:۳۰")
        assertTrue(formatted.contains("سلام"))
        assertTrue(formatted.contains("Android Studio"))
    }
}

