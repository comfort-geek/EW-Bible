package com.ewbible.app.data.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.entity.BibleEntity
import com.ewbible.app.data.entity.BookEntity
import com.ewbible.app.data.entity.ChatEntity
import com.ewbible.app.data.entity.HighlightEntity
import com.ewbible.app.data.entity.MessageEntity
import com.ewbible.app.data.entity.NoteEntity
import com.ewbible.app.data.entity.ReadingPlanProgressEntity

@Database(
    entities = [
        BookEntity::class,
        BibleEntity::class,
        HighlightEntity::class,
        NoteEntity::class,
        ChatEntity::class,
        MessageEntity::class,
        ReadingPlanProgressEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bibleDao(): BibleDao

    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val cols = mutableListOf<String>()
                db.query("PRAGMA table_info(bible)").use { c ->
                    while (c.moveToNext()) cols.add(c.getString(1))
                }
                if ("summary" !in cols) db.execSQL("ALTER TABLE bible ADD COLUMN summary TEXT")
                if ("what_happened" !in cols) db.execSQL("ALTER TABLE bible ADD COLUMN what_happened TEXT")
                if ("application" !in cols) db.execSQL("ALTER TABLE bible ADD COLUMN application TEXT")
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS commentary (
                        book_id INTEGER NOT NULL,
                        chapter INTEGER NOT NULL,
                        html_compressed BLOB NOT NULL,
                        PRIMARY KEY(book_id, chapter)
                    )
                """.trimIndent())
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS reading_plan_progress (
                        planId TEXT NOT NULL, day INTEGER NOT NULL,
                        completedAt INTEGER NOT NULL,
                        PRIMARY KEY(planId, day)
                    )
                """.trimIndent())
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS commentary (
                        book_id INTEGER NOT NULL,
                        chapter INTEGER NOT NULL,
                        html_compressed BLOB NOT NULL,
                        PRIMARY KEY(book_id, chapter)
                    )
                """.trimIndent())
            }
        }

        val MIGRATION_1_3 = object : Migration(1, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_1_2.migrate(db)
                MIGRATION_2_3.migrate(db)
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "ewbible.db"
                )
                    .createFromAsset("ewbible.db")
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_1_3)
                    .fallbackToDestructiveMigration(false)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}