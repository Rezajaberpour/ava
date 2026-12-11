package com.example.speech

import org.json.JSONObject

/**
 * Persian Grapheme-to-Phoneme (G2P) and IPA + 3-class stress/ezafe encoder.
 * Also generates pronounceable Latin phonetic syllables when neither ONNX nor device fa-IR TTS is ready.
 */
object PersianG2pTokenizer {

    data class EncodedPhonemeInput(
        val phonemeIds: LongArray,
        val stressEzafeIds: LongArray,
        val ipaString: String,
    )

    // Exact 46-symbol Persian IPA table matching tiny-ava-parisa.json (v1)
    private val defaultSymbols: List<String> = listOf(
        "<pad>", "<bos>", "<eos>", "<sp>", "<unk>",
        "،", ".", "؟", "!", "؛", ":", "«", "»", "(", ")", "—", "…",
        "p", "b", "t", "d", "k", "ɡ", "q", "ʔ",
        "f", "v", "s", "z", "ʃ", "ʒ", "x", "h",
        "tʃ", "dʒ", "m", "n", "l", "r", "j",
        "a", "e", "o", "i", "u", "ɑ",
    )

    fun loadSymbolTable(parisaJsonRaw: String?): Map<String, Int> {
        if (parisaJsonRaw.isNullOrBlank()) {
            return defaultSymbols.withIndex().associate { (idx, sym) -> sym to idx }
        }
        return runCatching {
            val obj = JSONObject(parisaJsonRaw)
            val map = linkedMapOf<String, Int>()
            when {
                obj.has("symbol_to_id") -> {
                    val symObj = obj.getJSONObject("symbol_to_id")
                    val keys = symObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        map[k] = symObj.getInt(k)
                    }
                }
                obj.has("id_to_symbol") -> {
                    val symObj = obj.getJSONObject("id_to_symbol")
                    val keys = symObj.keys()
                    while (keys.hasNext()) {
                        val idStr = keys.next()
                        val id = idStr.toIntOrNull() ?: continue
                        map[symObj.getString(idStr)] = id
                    }
                }
                obj.has("symbols") -> {
                    val arr = obj.getJSONArray("symbols")
                    for (i in 0 until arr.length()) {
                        map[arr.getString(i)] = i
                    }
                }
                obj.has("phonemes") -> {
                    val arr = obj.getJSONArray("phonemes")
                    for (i in 0 until arr.length()) {
                        map[arr.getString(i)] = i
                    }
                }
                obj.has("vocab") -> {
                    val symObj = obj.getJSONObject("vocab")
                    val keys = symObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        map[k] = symObj.getInt(k)
                    }
                }
            }
            if (map.isEmpty()) {
                defaultSymbols.withIndex().associate { (idx, sym) -> sym to idx }
            } else {
                map
            }
        }.getOrElse {
            defaultSymbols.withIndex().associate { (idx, sym) -> sym to idx }
        }
    }

    fun encodePersianText(
        rawText: String,
        symbolTable: Map<String, Int>,
    ): EncodedPhonemeInput {
        val cleaned = normalizePersianGraphemes(rawText)
        val words = cleaned.split(Regex("\\s+")).filter { it.isNotEmpty() }

        val tokenIds = mutableListOf<Long>()
        val stressIds = mutableListOf<Long>()
        val ipaPreview = StringBuilder()

        // CRITICAL: tiny-ava-parisa.json & tiny-ava-v2.json store space at "<sp>" (id 3), while id 2 is "<eos>"
        val spaceId = (symbolTable["<sp>"] ?: symbolTable[" "] ?: symbolTable["<space>"] ?: 3).toLong()
        val padId = (symbolTable["<pad>"] ?: 0).toLong()
        val unkId = (symbolTable["<unk>"] ?: padId.toInt()).toLong()
        val bosId = (symbolTable["<bos>"] ?: symbolTable["bos"] ?: symbolTable["^"])?.toLong()
        val eosId = (symbolTable["<eos>"] ?: symbolTable["eos"] ?: symbolTable["$"])?.toLong()

        if (bosId != null) {
            tokenIds.add(bosId)
            stressIds.add(0L)
        }

        words.forEachIndexed { wordIndex, word ->
            val wordPhonemes = wordToIpaTokens(word)
            val isEzafeWord = word.endsWith("\u0650")
            val lastVowelIdx = wordPhonemes.indexOfLast { it in VOWEL_IPA_SET }

            wordPhonemes.forEachIndexed { idx, ipa ->
                val resolvedId = resolveSymbolId(ipa, symbolTable, unkId)
                val stressClass = when {
                    isEzafeWord && idx == wordPhonemes.lastIndex -> 2L
                    idx == lastVowelIdx -> 1L
                    else -> 0L
                }
                tokenIds.add(resolvedId)
                stressIds.add(stressClass)
                ipaPreview.append(ipa)
            }

            if (wordIndex < words.lastIndex) {
                tokenIds.add(spaceId)
                stressIds.add(0L)
                ipaPreview.append(' ')
            }
        }

        if (eosId != null) {
            tokenIds.add(eosId)
            stressIds.add(0L)
        }

        if (tokenIds.isEmpty()) {
            tokenIds.add(padId)
            stressIds.add(0L)
        }

        return EncodedPhonemeInput(
            phonemeIds = tokenIds.toLongArray(),
            stressEzafeIds = stressIds.toLongArray(),
            ipaString = ipaPreview.toString().trim(),
        )
    }

    /**
     * Converts Persian text into pronounceable Latin phonetic syllables ONLY as an emergency
     * last-resort fallback when neither tiny-ava ONNX nor a device fa-IR TTS voice exists.
     */
    fun toPronounceableLatin(rawText: String): String {
        val cleaned = normalizePersianGraphemes(rawText)
        val words = cleaned.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return ""
        return words.joinToString(" ") { word ->
            val ipaList = wordToIpaTokens(word)
            ipaList.joinToString("") { ipa ->
                when (ipa) {
                    "ɒ", "ɑ" -> "aa"
                    "a" -> "a"
                    "e" -> "eh"
                    "o" -> "o"
                    "i" -> "ee"
                    "u" -> "oo"
                    "ʃ" -> "sh"
                    "ʒ" -> "zh"
                    "tʃ" -> "ch"
                    "dʒ" -> "j"
                    "x" -> "kh"
                    "ɢ", "q" -> "gh"
                    "ɡ", "g" -> "g"
                    "ʔ" -> ""
                    "j" -> "y"
                    "،", "," -> ","
                    "؟", "?" -> "?"
                    else -> ipa
                }
            }
        }.replace(Regex("\\s+"), " ").trim()
    }

    fun normalizePersianGraphemes(text: String): String {
        return text
            .replace('\u064A', '\u06CC')
            .replace('\u0643', '\u06A9')
            .replace('\u0629', '\u0647')
            .replace('\u0623', '\u0627')
            .replace('\u0625', '\u0627')
            .replace('\u200C', ' ')
            .trim()
    }

    private fun resolveSymbolId(
        ipa: String,
        symbolTable: Map<String, Int>,
        fallbackId: Long,
    ): Long {
        symbolTable[ipa]?.let { return it.toLong() }
        val alt = when (ipa) {
            "ɒ" -> "ɑ"
            "ɑ" -> "ɒ"
            "ɡ" -> "g"
            "g" -> "ɡ"
            "q" -> "ɢ"
            "ɢ" -> "q"
            "," -> "،"
            "،" -> ","
            "?" -> "؟"
            "؟" -> "?"
            else -> null
        }
        if (alt != null) {
            symbolTable[alt]?.let { return it.toLong() }
        }
        return fallbackId
    }

    private fun wordToIpaTokens(word: String): List<String> {
        val tokens = mutableListOf<String>()
        var i = 0
        while (i < word.length) {
            val ch = word[i]
            val next = word.getOrNull(i + 1)

            if (ch == '\u0651' && tokens.isNotEmpty()) {
                tokens.add(tokens.last())
                i++
                continue
            }

            when (ch) {
                '\u064E' -> { tokens.add("a"); i++; continue }
                '\u0650' -> { tokens.add("e"); i++; continue }
                '\u064F' -> { tokens.add("o"); i++; continue }
                '\u064B' -> { tokens.add("a"); tokens.add("n"); i++; continue }
            }

            if (ch == 'خ' && next == 'و') {
                tokens.add("x")
                tokens.add("o")
                i += 2
                continue
            }

            val consonantOrVowel = when (ch) {
                'آ' -> "ɑ"
                'ا' -> if (i == 0) "a" else "ɑ"
                'ب' -> "b"
                'پ' -> "p"
                'ت', 'ط' -> "t"
                'ث', 'س', 'ص' -> "s"
                'ج' -> "dʒ"
                'چ' -> "tʃ"
                'ح', 'ه' -> if (i == word.lastIndex && word.length > 1) "e" else "h"
                'خ' -> "x"
                'د' -> "d"
                'ذ', 'ز', 'ض', 'ظ' -> "z"
                'ر' -> "r"
                'ژ' -> "ʒ"
                'ش' -> "ʃ"
                'ع', 'ء', 'ئ', 'أ', 'ؤ' -> "ʔ"
                'غ', 'ق' -> "q"
                'ف' -> "f"
                'ک' -> "k"
                'گ' -> "ɡ"
                'ل' -> "l"
                'م' -> "m"
                'ن' -> "n"
                'و' -> if (i == 0) "v" else "u"
                'ی' -> if (i == 0) "j" else "i"
                '،', ',' -> ","
                '؟', '?' -> "?"
                '.', '!' -> ch.toString()
                else -> null
            }

            if (consonantOrVowel != null) {
                tokens.add(consonantOrVowel)
                val isVowelOut = consonantOrVowel in VOWEL_IPA_SET
                val hasExplicitVowelNext = next in DIACRITIC_SET || next in VOWEL_LETTER_SET
                if (!isVowelOut && next != null && !hasExplicitVowelNext && i < word.lastIndex - 1 &&
                    next != '،' && next != '؟' && next != '.' && tokens.size % 2 == 1
                ) {
                    tokens.add("e")
                }
            }
            i++
        }
        return tokens
    }

    private val VOWEL_IPA_SET = setOf("a", "e", "o", "i", "u", "ɒ", "ɑ")
    private val DIACRITIC_SET = setOf('\u064E', '\u0650', '\u064F', '\u0651')
    private val VOWEL_LETTER_SET = setOf('ا', 'آ', 'و', 'ی')
}
