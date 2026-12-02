package com.example.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow

class AvaRepository(
    private val lexiconDao: LexiconDao,
) {
    constructor(context: Context) : this(
        AvaDatabase.getInstance(context).lexiconDao(),
    )

    fun observeLexicon(): Flow<List<LexiconEntry>> =
        lexiconDao.observeAllLexicon()

    suspend fun addLexiconEntry(term: String, pronunciation: String): Result<Unit> {
        return try {
            val cleanTerm = term.trim()
            val cleanPron = pronunciation.trim()
            require(cleanTerm.isNotEmpty() && cleanTerm.length <= 60) {
                "واژه باید بین ۱ تا ۶۰ کاراکتر باشد."
            }
            require(cleanPron.isNotEmpty() && cleanPron.length <= 120) {
                "تلفظ جایگزین باید بین ۱ تا ۱۲۰ کاراکتر باشد."
            }
            lexiconDao.insertEntry(
                LexiconEntry(
                    term = cleanTerm,
                    pronunciation = cleanPron,
                )
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteLexiconEntry(entryId: String): Result<Unit> {
        return try {
            lexiconDao.deleteEntryById(entryId)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun seedStarterLexicon(): Result<Unit> {
        return try {
            val starters = listOf(
                "TTS" to "تبدیل متن به گفتار",
                "UI" to "رابط کاربری",
                "API" to "اِی پی آی",
                "PDF" to "پی دی اف",
                "Wi-Fi" to "وای‌فای",
                "AI" to "هوش مصنوعی",
            ).map { (term, pron) ->
                LexiconEntry(term = term, pronunciation = pron)
            }
            lexiconDao.insertAll(starters)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun ensureStarterLexiconIfEmpty() {
        if (lexiconDao.count() == 0) {
            seedStarterLexicon()
        }
    }
}
