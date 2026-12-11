package com.example.speech

/**
 * Direct Repr. 1 phoneme names for single-character Persian letters, diacritics, and ZWNJ.
 * Allows tiny-ava v2 to speak individual keyboard/TalkBack characters cleanly without G2P overhead.
 */
object PersianKeyboardPhonemes {

    private val PERSIAN_CHAR_REPR1: Map<Char, String> = mapOf(
        'آ' to "A", 'ا' to "alef", 'ب' to "be", 'پ' to "pe", 'ت' to "te",
        'ث' to "se-ye se noqte", 'ج' to "jim", 'چ' to "Ce", 'ح' to "he-ye jimi", 'خ' to "xe",
        'د' to "dAl", 'ذ' to "zAl", 'ر' to "re", 'ز' to "ze", 'ژ' to "Ze",
        'س' to "sin", 'ش' to "Sin", 'ص' to "sAd", 'ض' to "zAd", 'ط' to "tA",
        'ظ' to "zA", 'ع' to "eyn", 'غ' to "qeyn", 'ف' to "fe", 'ق' to "qAf",
        'ک' to "kAf", 'گ' to "gAf", 'ل' to "lAm", 'م' to "mim", 'ن' to "nun",
        'و' to "vAv", 'ه' to "he", 'ی' to "ye",
        'ك' to "kAf-e ?arabi", 'ي' to "ye-ye ?arabi", 'ى' to "ye",
        'ئ' to "ye hamze", 'ؤ' to "vAv hamze", 'ۀ' to "he hamze",
        'أ' to "alef hamze", 'إ' to "alef hamze zir", 'ء' to "hamze",
        '۰' to "sefr", '۱' to "yek", '۲' to "do", '۳' to "se", '۴' to "CahAr",
        '۵' to "panj", '۶' to "SeS", '۷' to "haft", '۸' to "haSt", '۹' to "noh",
        '\u200c' to "nim fAsele",
    )

    fun lookupSingleCharRepr1(raw: String): String? {
        if (raw == "\u200c") return PERSIAN_CHAR_REPR1['\u200c']
        val trimmed = raw.trim()
        if (trimmed.length != 1) return null
        return PERSIAN_CHAR_REPR1[trimmed[0]]
    }
}
