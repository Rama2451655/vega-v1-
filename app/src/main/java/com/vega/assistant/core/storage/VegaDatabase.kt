package com.vega.assistant.core.storage

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.vega.assistant.core.model.ChatMessageEntity
import com.vega.assistant.core.model.NoteReminderEntity
import com.vega.assistant.core.model.SavedContactEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_messages ORDER BY id ASC LIMIT 250")
    fun observeMessages(): Flow<List<ChatMessageEntity>>

    @Insert
    suspend fun insert(msg: ChatMessageEntity)

    @Query("DELETE FROM chat_messages")
    suspend fun clearAll()
}

@Dao
interface NoteReminderDao {
    @Query("SELECT * FROM notes_reminders ORDER BY id DESC")
    fun observeAll(): Flow<List<NoteReminderEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: NoteReminderEntity): Long

    @Query("SELECT * FROM notes_reminders WHERE type = :type AND isCompleted = 0 ORDER BY id ASC")
    suspend fun getOpenByType(type: String): List<NoteReminderEntity>

    @Query("DELETE FROM notes_reminders WHERE type = :type")
    suspend fun deleteByType(type: String)

    @Query("SELECT * FROM notes_reminders WHERE type = 'reminder' AND isCompleted = 0 AND triggerAtMillis IS NOT NULL ORDER BY triggerAtMillis ASC")
    suspend fun getPendingReminders(): List<NoteReminderEntity>

    @Query("UPDATE notes_reminders SET isCompleted = 1 WHERE id = :id")
    suspend fun markCompleted(id: Long)

    @Query("DELETE FROM notes_reminders WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM notes_reminders")
    suspend fun clearAll()
}

@Dao
interface ContactDao {
    @Query("SELECT * FROM saved_contacts ORDER BY displayName ASC")
    fun observeContacts(): Flow<List<SavedContactEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(contact: SavedContactEntity)

    @Query("DELETE FROM saved_contacts")
    suspend fun clearAll()
}

@Database(
    entities = [ChatMessageEntity::class, NoteReminderEntity::class, SavedContactEntity::class],
    version = 1,
    exportSchema = false
)
abstract class VegaDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao
    abstract fun noteReminderDao(): NoteReminderDao
    abstract fun contactDao(): ContactDao

    companion object {
        @Volatile
        private var INSTANCE: VegaDatabase? = null

        fun get(context: Context): VegaDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    VegaDatabase::class.java,
                    "nexa_assistant.db"
                ).fallbackToDestructiveMigration().build().also { INSTANCE = it }
            }
    }
}
