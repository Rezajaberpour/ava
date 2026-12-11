package com.example.speech

import com.example.data.LexiconEntry

data class SpeechSegment(
    val text: String,
    val isEnglish: Boolean,
)

/**
 * Bilingual (Persian + English) text normalizer & prosodic clause chunker aligned with:
 * - mallahyari/tiny-ava & persian-g2p-tiny (preserves natural ZWNJ / ezafe cues)
 * - mehdi-hf/cilla-mini-demo (persian.js & persian_tables.js decimal/fraction/scale conversion)
 * - mallahyari/keplai entity spacing (splits CamelCase / technical identifiers cleanly)
 */
object PersianTextNormalizer {

    private val timeRegex = Regex("""(?<!\d)([0-2]?\d):([0-5]\d)(?!\d)""")
    private val commaGroupedNumberRegex = Regex("""(?<=\d),(?=\d{3}(?!\d))""")
    private val decimalRegex = Regex("""(?<!\d)(\d{1,9})[.\u066B](\d{1,4})(?!\d)""")
    private val numberRegex = Regex("""(?<!\d)\d{1,12}(?!\d)""")
    private val persianLetterRegex = Regex("""[\u0600-\u06FF\u0750-\u077F\uFB50-\uFDFF\uFE70-\uFEFF]""")
    private val latinWordRegex = Regex("""[A-Za-z]+(?:[\s'’\-:/&]+[A-Za-z0-9]+)*|[A-Za-z]""")

    private val ones = arrayOf(
        "صفر", "یک", "دو", "سه", "چهار", "پنج", "شش", "هفت", "هشت", "نه",
        "ده", "یازده", "دوازده", "سیزده", "چهارده", "پانزده", "شانزده", "هفده", "هجده", "نوزده",
    )
    private val tens = arrayOf(
        "", "", "بیست", "سی", "چهل", "پنجاه", "شصت", "هفتاد", "هشتاد", "نود",
    )
    private val hundreds = arrayOf(
        "", "یکصد", "دویست", "سیصد", "چهارصد", "پانصد", "ششصد", "هفتصد", "هشتصد", "نهصد",
    )
    private val scales = listOf(
        1_000_000_000_000L to "تریلیون",
        1_000_000_000L to "میلیارد",
        1_000_000L to "میلیون",
        1_000L to "هزار",
    )
    private val fractionUnits = mapOf(
        1 to "دهم",
        2 to "صدم",
        3 to "هزارم",
        4 to "ده‌هزارم",
    )

    fun normalizeForSpeech(
        rawText: String,
        lexicon: List<LexiconEntry> = emptyList(),
        normalizeNumbersAndTime: Boolean = true,
    ): String {
        if (rawText.isBlank()) return ""
        val prepared = applyBaseNormalizationAndLexicon(rawText, lexicon)
        val processed = if (normalizeNumbersAndTime) {
            normalizePersianNumbersAndTimes(prepared)
        } else {
            prepared
        }
        return processed
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun normalizeAndSegmentForSpeech(
        rawText: String,
        lexicon: List<LexiconEntry> = emptyList(),
        bilingualAutoDetect: Boolean = true,
        fluentPauseMode: Boolean = true,
        normalizeNumbersAndTime: Boolean = true,
    ): List<SpeechSegment> {
        if (rawText.isBlank()) return emptyList()
        val prepared = applyBaseNormalizationAndLexicon(rawText, lexicon)
        if (prepared.isBlank()) return emptyList()

        if (!bilingualAutoDetect) {
            val processed = if (normalizeNumbersAndTime) {
                normalizePersianNumbersAndTimes(prepared)
            } else {
                prepared
            }
            val normalized = processed.replace(Regex("\\s+"), " ").trim()
            val clauses = if (fluentPauseMode) splitIntoFluentClauses(normalized) else listOf(normalized)
            val defaultIsEnglish = !persianLetterRegex.containsMatchIn(normalized) &&
                latinWordRegex.containsMatchIn(normalized)
            return clauses.map { SpeechSegment(text = it, isEnglish = defaultIsEnglish) }
        }

        val hasPersianContext = persianLetterRegex.containsMatchIn(prepared)
        if (!hasPersianContext && latinWordRegex.containsMatchIn(prepared)) {
            val clauses = if (fluentPauseMode) splitIntoFluentClauses(prepared) else listOf(prepared)
            return clauses.map { SpeechSegment(text = it, isEnglish = true) }
        }

        val rawSegments = mutableListOf<SpeechSegment>()
        var cursor = 0
        for (match in latinWordRegex.findAll(prepared)) {
            if (match.range.first > cursor) {
                val persianChunk = prepared.substring(cursor, match.range.first)
                addNormalizedPersianChunks(
                    rawChunk = persianChunk,
                    fluentPauseMode = fluentPauseMode,
                    hasPersianContext = hasPersianContext,
                    normalizeNumbersAndTime = normalizeNumbersAndTime,
                    target = rawSegments,
                )
            }
            val englishChunk = match.value
                .replace(Regex("([a-z])([A-Z])"), "$1 $2")
                .trim()
            if (englishChunk.isNotBlank()) {
                val clauses = if (fluentPauseMode) splitIntoFluentClauses(englishChunk) else listOf(englishChunk)
                clauses.forEach { clause ->
                    rawSegments += SpeechSegment(text = clause, isEnglish = true)
                }
            }
            cursor = match.range.last + 1
        }
        if (cursor < prepared.length) {
            val tail = prepared.substring(cursor)
            addNormalizedPersianChunks(
                rawChunk = tail,
                fluentPauseMode = fluentPauseMode,
                hasPersianContext = hasPersianContext,
                normalizeNumbersAndTime = normalizeNumbersAndTime,
                target = rawSegments,
            )
        }

        return rawSegments.filter { it.text.isNotBlank() }
    }

    private fun addNormalizedPersianChunks(
        rawChunk: String,
        fluentPauseMode: Boolean,
        hasPersianContext: Boolean,
        normalizeNumbersAndTime: Boolean,
        target: MutableList<SpeechSegment>,
    ) {
        val trimmed = rawChunk.trim()
        if (trimmed.isBlank()) return
        val normalized = if (normalizeNumbersAndTime && (hasPersianContext || persianLetterRegex.containsMatchIn(trimmed))) {
            normalizePersianNumbersAndTimes(trimmed)
        } else {
            trimmed
        }.replace(Regex("\\s+"), " ").trim()

        if (normalized.isBlank()) return
        val clauses = if (fluentPauseMode) splitIntoFluentClauses(normalized) else listOf(normalized)
        clauses.forEach { clause ->
            if (clause.isNotBlank()) {
                target += SpeechSegment(text = clause, isEnglish = false)
            }
        }
    }

    private fun applyBaseNormalizationAndLexicon(
        rawText: String,
        lexicon: List<LexiconEntry>,
    ): String {
        var text = rawText
            // cilla-mini-demo CHAR_MAP: normalize Arabic / variant letters to standard Persian
            .replace('ي', 'ی')
            .replace('ى', 'ی')
            .replace('ۍ', 'ی')
            .replace('ې', 'ی')
            .replace('ك', 'ک')
            .replace('ڪ', 'ک')
            .replace('ة', 'ه')
            .replace('ۀ', 'ه')
            .replace('ۂ', 'ه')
            .replace('أ', 'ا')
            .replace('إ', 'ا')
            .replace('ٱ', 'ا')
            .replace('ؤ', 'و')
            .replace("٬", "")
            .replace("ـ", "")
            .map { ch ->
                when (ch) {
                    in '۰'..'۹' -> ('0' + (ch - '۰'))
                    in '٠'..'٩' -> ('0' + (ch - '٠'))
                    else -> ch
                }
            }
            .joinToString("")
            // Collapse duplicated ZWNJ cleanly while preserving real word-internal ZWNJ (نیم‌فاصله) for G2P
            .replace(Regex("\u200C+"), "\u200C")
            .replace(Regex("\\s*\u200C\\s*"), "\u200C")

        val hasPersian = persianLetterRegex.containsMatchIn(text)
        if (hasPersian) {
            text = text
                .replace("%", " درصد ")
                .replace("٪", " درصد ")
                .replace("+", " به علاوه ")
                .replace("×", " برابر ")
        } else {
            text = text
                .replace("%", " percent ")
                .replace("&", " and ")
                .replace("+", " plus ")
        }

        val sortedLexicon = lexicon
            .filter { it.term.isNotBlank() && it.pronunciation.isNotBlank() }
            .sortedByDescending { it.term.length }

        for (entry in sortedLexicon) {
            val escaped = Regex.escape(entry.term.trim())
            val pattern = Regex("(?iu)(?<![\\p{L}\\p{N}])$escaped(?![\\p{L}\\p{N}])")
            text = pattern.replace(text, " ${entry.pronunciation.trim()} ")
        }

        return text.replace(Regex("[ \\t]+"), " ").trim()
    }

    private fun normalizePersianNumbersAndTimes(input: String): String {
        var text = commaGroupedNumberRegex.replace(input, "")

        text = timeRegex.replace(text) { match ->
            val hour = match.groupValues[1].toIntOrNull() ?: return@replace match.value
            val minute = match.groupValues[2].toIntOrNull() ?: return@replace match.value
            if (hour in 0..23 && minute in 0..59) {
                if (minute == 0) {
                    "ساعت ${numberToPersianWords(hour)}"
                } else {
                    "ساعت ${numberToPersianWords(hour)} و ${numberToPersianWords(minute)} دقیقه"
                }
            } else {
                match.value
            }
        }

        text = decimalRegex.replace(text) { match ->
            val whole = match.groupValues[1].toLongOrNull() ?: return@replace match.value
            val fracRaw = match.groupValues[2].trimEnd('0')
            if (fracRaw.isEmpty()) {
                longToPersianWords(whole)
            } else {
                val fracVal = fracRaw.toLongOrNull() ?: return@replace match.value
                val unit = fractionUnits[fracRaw.length]
                if (unit != null) {
                    "${longToPersianWords(whole)} ممیز ${longToPersianWords(fracVal)} $unit"
                } else {
                    val digits = fracRaw.map { ones[it - '0'] }.joinToString(" ")
                    "${longToPersianWords(whole)} ممیز $digits"
                }
            }
        }

        text = numberRegex.replace(text) { match ->
            val value = match.value.toLongOrNull() ?: return@replace match.value
            longToPersianWords(value)
        }
        return text
    }

    fun splitIntoFluentClauses(normalizedText: String): List<String> {
        if (normalizedText.isBlank()) return emptyList()
        return normalizedText
            .split(Regex("""(?<=[.!?؟؛،\n])\s+|[\n]+"""))
            .map { it.trim().trimEnd('،', '؛') }
            .filter { it.isNotBlank() }
            .ifEmpty { listOf(normalizedText) }
    }

    fun numberToPersianWords(number: Int): String = longToPersianWords(number.toLong())

    fun longToPersianWords(number: Long): String {
        if (number == 0L) return ones[0]
        if (number < 0L) return "منفی ${longToPersianWords(-number)}"
        if (number >= 1_000_000_000_000_000L) return number.toString()

        var rem = number
        val parts = mutableListOf<String>()
        for ((scaleValue, scaleName) in scales) {
            if (rem >= scaleValue) {
                val count = (rem / scaleValue).toInt()
                rem %= scaleValue
                val head = if (count == 1 && scaleValue == 1_000L) "" else "${underThousandToWords(count)} "
                parts += "${head}$scaleName".trim()
            }
        }
        if (rem > 0L) {
            parts += underThousandToWords(rem.toInt())
        }
        return parts.joinToString(" و ")
    }

    private fun underThousandToWords(n: Int): String {
        val h = n / 100
        val rem = n % 100
        val parts = mutableListOf<String>()
        if (h > 0) parts += hundreds[h]
        if (rem > 0) {
            if (rem < 20) {
                parts += ones[rem]
            } else {
                val t = rem / 10
                val o = rem % 10
                if (o == 0) parts += tens[t] else parts += "${tens[t]} و ${ones[o]}"
            }
        }
        return parts.joinToString(" و ")
    }
}
