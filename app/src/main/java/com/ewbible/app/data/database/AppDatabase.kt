package com.ewbible.app.data.database

import android.content.Context
import android.util.Log
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.entity.BibleEntity
import com.ewbible.app.data.entity.BibleTranslationEntity
import com.ewbible.app.data.entity.BookEntity
import com.ewbible.app.data.entity.ChatEntity
import com.ewbible.app.data.entity.CommentaryEntity
import com.ewbible.app.data.entity.HighlightEntity
import com.ewbible.app.data.entity.MessageEntity
import com.ewbible.app.data.entity.NoteEntity
import com.ewbible.app.data.entity.ReadingPlanProgressEntity
import java.io.File
import java.io.FileOutputStream

@Database(
    entities = [
        BibleEntity::class,
        BookEntity::class,
        ChatEntity::class,
        CommentaryEntity::class,
        HighlightEntity::class,
        MessageEntity::class,
        NoteEntity::class,
        ReadingPlanProgressEntity::class,
        BibleTranslationEntity::class
    ],
    version = 6,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun bibleDao(): BibleDao

    companion object {
        private const val TAG = "AppDatabase"
        private const val DATABASE_NAME = "ewbible.db"
        private const val SEED_ASSET = "ewbible_seed.db"

        // Migration 3 -> 4: add other Bible translations.
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `bible_translations` (
                        `translation` TEXT NOT NULL,
                        `book_id` INTEGER NOT NULL,
                        `chapter` INTEGER NOT NULL,
                        `verse` INTEGER NOT NULL,
                        `text` TEXT NOT NULL,
                        PRIMARY KEY(
                            `translation`,
                            `book_id`,
                            `chapter`,
                            `verse`
                        )
                    )
                    """.trimIndent()
                )
            }
        }

        // Migration 4 -> 5: add cloudId for chat synchronization.
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `chats` ADD COLUMN `cloudId` TEXT NOT NULL DEFAULT ''"
                )
            }
        }

        // Migration 5 -> 6: add indexes without modifying existing records.
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_books_key` ON `books` (`key`)"
                )

                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_chats_createdAt` ON `chats` (`createdAt`)"
                )

                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_messages_chatId_timestamp` ON `messages` (`chatId`, `timestamp`)"
                )

                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_notes_book_id_chapter_verse_timestamp` ON `notes` (`book_id`, `chapter`, `verse`, `timestamp`)"
                )
            }
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            INSTANCE?.let { return it }

            return synchronized(this) {
                INSTANCE?.let { return@synchronized it }

                val appContext = context.applicationContext

                val database = Room.databaseBuilder(
                    appContext,
                    AppDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6
                    )
                    .fallbackToDestructiveMigration(true)
                    .build()

                try {
                    val db = database.openHelper.writableDatabase

                    val verseCount = countRowsSafe(db, "bible")
                    Log.i(TAG, "DB opened, bible count=$verseCount")

                    if (verseCount == 0L) {
                        seedBibleData(appContext, db)
                    }

                    val seededCount = countRowsSafe(db, "bible")
                    val booksCount = countRowsSafe(db, "books")

                    Log.i(
                        TAG,
                        "Database ready: $seededCount verses, $booksCount books"
                    )

                    check(seededCount > 0L) {
                        "Bible database contains no verses after initialization. " +
                            "Check $SEED_ASSET asset and its schema."
                    }

                    INSTANCE = database
                    database
                } catch (e: Throwable) {
                    database.close()
                    INSTANCE = null

                    Log.e(
                        TAG,
                        "Database initialization failed: ${e.message}",
                        e
                    )

                    throw IllegalStateException(
                        "Could not initialize the Bible database: ${e.message}",
                        e
                    )
                }
            }
        }

        private fun countRowsSafe(
            db: SupportSQLiteDatabase,
            table: String
        ): Long {
            var cursor: android.database.Cursor? = null

            return try {
                cursor = db.query(
                    "SELECT COUNT(*) FROM `$table`",
                    emptyArray()
                )

                if (cursor.moveToFirst()) cursor.getLong(0) else 0L
            } catch (e: Exception) {
                Log.w(
                    TAG,
                    "countRows failed for $table: ${e.message}"
                )
                0L
            } finally {
                try {
                    cursor?.close()
                } catch (_: Exception) {
                }
            }
        }

        private fun seedTableExists(
            db: SupportSQLiteDatabase,
            table: String
        ): Boolean {
            var cursor: android.database.Cursor? = null

            return try {
                cursor = db.query(
                    """
                    SELECT name
                    FROM bible_seed.sqlite_master
                    WHERE type = 'table' AND name = ?
                    """.trimIndent(),
                    arrayOf(table)
                )

                cursor.moveToFirst()
            } catch (e: Exception) {
                Log.w(
                    TAG,
                    "seedTableExists check failed for $table: ${e.message}"
                )
                false
            } finally {
                try {
                    cursor?.close()
                } catch (_: Exception) {
                }
            }
        }

        private fun logSeedSchema(db: SupportSQLiteDatabase) {
            if (!Log.isLoggable(TAG, Log.DEBUG)) return

            var cursor: android.database.Cursor? = null

            try {
                cursor = db.query(
                    """
                    SELECT name, sql
                    FROM bible_seed.sqlite_master
                    WHERE type = 'table'
                    """.trimIndent(),
                    emptyArray()
                )

                while (cursor.moveToNext()) {
                    Log.d(
                        TAG,
                        "SEED TABLE: ${cursor.getString(0)} -> ${cursor.getString(1)}"
                    )
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not log seed schema: ${e.message}")
            } finally {
                try {
                    cursor?.close()
                } catch (_: Exception) {
                }
            }
        }

        private fun seedBibleData(
            context: Context,
            db: SupportSQLiteDatabase
        ) {
            val seedFile = File(context.cacheDir, SEED_ASSET)
            var attached = false

            try {
                seedFile.delete()

                try {
                    context.assets.open(SEED_ASSET).use { input ->
                        FileOutputStream(seedFile).use { output ->
                            input.copyTo(output)
                        }
                    }
                } catch (e: Exception) {
                    val assets = try {
                        context.assets.list("")?.toList() ?: emptyList()
                    } catch (_: Exception) {
                        emptyList()
                    }

                    throw IllegalStateException(
                        "Seed asset NOT FOUND: $SEED_ASSET. " +
                            "Assets found: $assets. " +
                            "Put the file in app/src/main/assets/$SEED_ASSET",
                        e
                    )
                }

                check(seedFile.length() > 0L) {
                    "Seed asset was empty (0 bytes). Git LFS file not downloaded?"
                }

                Log.i(
                    TAG,
                    "Seed file copied: ${seedFile.length()} bytes"
                )

                val escapedPath = seedFile.absolutePath.replace("'", "''")

                db.execSQL(
                    "ATTACH DATABASE '$escapedPath' AS bible_seed"
                )
                attached = true

                logSeedSchema(db)

                val hasBooks = seedTableExists(db, "books")
                val hasBible = seedTableExists(db, "bible")
                val hasCommentary = seedTableExists(db, "commentary")

                Log.i(
                    TAG,
                    "Seed has books=$hasBooks bible=$hasBible commentary=$hasCommentary"
                )

                check(hasBible) {
                    "Seed DB has no 'bible' table. Check seed schema."
                }

                check(hasBooks) {
                    "Seed DB has no 'books' table. Check seed schema."
                }

                db.beginTransaction()

                try {
                    db.execSQL(
                        """
                        INSERT OR REPLACE INTO books
                            (id, `key`, name, testament)
                        SELECT
                            id, `key`, name, testament
                        FROM bible_seed.books
                        """.trimIndent()
                    )

                    Log.i(
                        TAG,
                        "Seeded books: ${countRowsSafe(db, "books")} rows"
                    )

                    db.execSQL(
                        """
                        INSERT OR REPLACE INTO bible
                            (
                                book_id,
                                chapter,
                                verse,
                                text,
                                summary,
                                what_happened,
                                application
                            )
                        SELECT
                            book_id,
                            chapter,
                            verse,
                            text,
                            summary,
                            what_happened,
                            application
                        FROM bible_seed.bible
                        """.trimIndent()
                    )

                    Log.i(
                        TAG,
                        "Seeded bible: ${countRowsSafe(db, "bible")} rows"
                    )

                    if (hasCommentary) {
                        try {
                            db.execSQL(
                                """
                                INSERT OR REPLACE INTO commentary
                                    (book_id, chapter, html_compressed)
                                SELECT
                                    book_id,
                                    chapter,
                                    html_compressed
                                FROM bible_seed.commentary
                                """.trimIndent()
                            )

                            Log.i(
                                TAG,
                                "Seeded commentary: ${countRowsSafe(db, "commentary")} rows"
                            )
                        } catch (e: Exception) {
                            Log.w(
                                TAG,
                                "Commentary seed failed, continuing without it: ${e.message}"
                            )
                        }
                    } else {
                        Log.w(
                            TAG,
                            "Seed has no commentary table, skipping commentary seed"
                        )
                    }

                    val versesAfterImport = countRowsSafe(db, "bible")
                    val booksAfterImport = countRowsSafe(db, "books")

                    check(versesAfterImport > 0L) {
                        "Seed import produced no Bible verses"
                    }

                    check(booksAfterImport >= 66L) {
                        "Seed import produced only $booksAfterImport books"
                    }

                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            } catch (e: Throwable) {
                Log.e(
                    TAG,
                    "Bible seed import failed: ${e.message}",
                    e
                )

                throw IllegalStateException(
                    "Failed to seed Bible data: ${e.message}",
                    e
                )
            } finally {
                if (attached) {
                    try {
                        db.execSQL("DETACH DATABASE bible_seed")
                    } catch (detachError: Throwable) {
                        Log.w(
                            TAG,
                            "Could not detach seed database",
                            detachError
                        )
                    }
                }

                seedFile.delete()
            }
        }
    }
}
