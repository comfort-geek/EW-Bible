package com.ewbible.app.data.database

import android.content.Context
import androidx.room.*
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        BookEntity::class,
        BibleEntity::class,
        CommentaryEntity::class,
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

        // v1 -> v2: bible got summary / what_happened / application
        // + commentary table created
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Add columns if missing - SQLite throws if exists, so check first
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

        // v2 -> v3: reading_plan_progress + ensure all tables exist
        // User data (notes, highlights, chats, messages) is NOT touched
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS reading_plan_progress (
                        planId TEXT NOT NULL, day INTEGER NOT NULL,
                        completedAt INTEGER NOT NULL,
                        PRIMARY KEY(planId, day)
                    )
                """.trimIndent())
                // If v2 phone is missing commentary (old install), create it
                // It will be empty until asset recopy - handled by fallback below
                // for commentary only, not user data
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

        // v1 -> v3 direct (fresh old users who skipped v2)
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
                    // Safety net ONLY if migration still fails:
                    // Room will wipe and recopy asset, but user notes will be lost
                    // in that rare case. Better than blank screen forever.
                    .fallbackToDestructiveMigration(false)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}