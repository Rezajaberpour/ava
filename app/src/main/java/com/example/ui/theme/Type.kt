package com.example.ui.theme

import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.widget.TextView
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import androidx.core.text.BidiFormatter
import com.example.R
import java.util.Locale

val VazirmatnFontFamily = FontFamily(
    Font(R.font.vazirmatn, FontWeight.Normal),
    Font(R.font.vazirmatn, FontWeight.Medium),
    Font(R.font.vazirmatn, FontWeight.SemiBold),
    Font(R.font.vazirmatn, FontWeight.Bold),
    Font(R.font.plus_jakarta_sans, FontWeight.Normal),
)

val PlusJakartaFontFamily = FontFamily(
    Font(R.font.plus_jakarta_sans, FontWeight.Normal),
    Font(R.font.plus_jakarta_sans, FontWeight.Medium),
    Font(R.font.plus_jakarta_sans, FontWeight.Bold),
)

private val PersianPrimaryLocales = LocaleList("fa-IR,en-US")

object AvaPersianRendering {
    private val persianLocale: Locale = Locale.forLanguageTag("fa-IR")

    fun loadPersianTypeface(context: Context): Typeface? {
        return runCatching { ResourcesCompat.getFont(context, R.font.vazirmatn) }.getOrNull()
    }

    fun applyPersianScriptFallback(textView: TextView, context: Context, bold: Boolean = false) {
        val tf = loadPersianTypeface(context)
        if (tf != null) {
            textView.setTypeface(tf, if (bold) Typeface.BOLD else Typeface.NORMAL)
        } else {
            textView.setTypeface(
                if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT,
                if (bold) Typeface.BOLD else Typeface.NORMAL,
            )
        }
        textView.textLocale = persianLocale
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            textView.isFallbackLineSpacing = true
        }
    }

    fun formatMixedRtlText(text: String): String {
        if (text.isBlank()) return text
        return BidiFormatter.getInstance(persianLocale).unicodeWrap(text)
    }
}

fun createAvaTypography(largeTextScale: Boolean): Typography {
    val scale = if (largeTextScale) 1.18f else 1.0f
    return Typography(
        headlineMedium = TextStyle(
            fontFamily = VazirmatnFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = (24f * scale).sp,
            lineHeight = (34f * scale).sp,
            localeList = PersianPrimaryLocales,
        ),
        titleLarge = TextStyle(
            fontFamily = VazirmatnFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = (20f * scale).sp,
            lineHeight = (29f * scale).sp,
            localeList = PersianPrimaryLocales,
        ),
        titleMedium = TextStyle(
            fontFamily = VazirmatnFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = (17f * scale).sp,
            lineHeight = (25f * scale).sp,
            localeList = PersianPrimaryLocales,
        ),
        titleSmall = TextStyle(
            fontFamily = VazirmatnFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = (15f * scale).sp,
            lineHeight = (22f * scale).sp,
            localeList = PersianPrimaryLocales,
        ),
        bodyLarge = TextStyle(
            fontFamily = VazirmatnFontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = (16f * scale).sp,
            lineHeight = (26f * scale).sp,
            localeList = PersianPrimaryLocales,
        ),
        bodyMedium = TextStyle(
            fontFamily = VazirmatnFontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = (14.5f * scale).sp,
            lineHeight = (23f * scale).sp,
            localeList = PersianPrimaryLocales,
        ),
        bodySmall = TextStyle(
            fontFamily = VazirmatnFontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = (13f * scale).sp,
            lineHeight = (20f * scale).sp,
            localeList = PersianPrimaryLocales,
        ),
        labelLarge = TextStyle(
            fontFamily = VazirmatnFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = (14f * scale).sp,
            lineHeight = (20f * scale).sp,
            localeList = PersianPrimaryLocales,
        ),
        labelMedium = TextStyle(
            fontFamily = VazirmatnFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = (12.5f * scale).sp,
            lineHeight = (18f * scale).sp,
            localeList = PersianPrimaryLocales,
        ),
        labelSmall = TextStyle(
            fontFamily = VazirmatnFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = (11.5f * scale).sp,
            lineHeight = (16f * scale).sp,
            localeList = PersianPrimaryLocales,
        ),
    )
}
