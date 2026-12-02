package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface LexiconDao {
    @Query("SELECT * FROM lexicon ORDER BY createdAtMillis DESC")
    fun observeAllLexicon(): Flow<List<LexiconEntry>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEntry(entry: LexiconEntry)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entries: List<LexiconEntry>)

    @Query("DELETE FROM lexicon WHERE id = :entryId")
    suspend fun deleteEntryById(entryId: String)

    @Query("SELECT COUNT(*) FROM lexicon")
    suspend fun count(): Int
}

@Database(
    entities = [LexiconEntry::class],
    version = 2,
    exportSchema = false,
)
abstract class AvaDatabase : RoomDatabase() {
    abstract fun lexiconDao(): LexiconDao

    companion object {
        @Volatile
        private var INSTANCE: AvaDatabase? = null

        fun getInstance(context: Context): AvaDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AvaDatabase::class.java,
                    "ava_task_offline.db"
                )
                    .fallbackToDestructiveMigration(true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
