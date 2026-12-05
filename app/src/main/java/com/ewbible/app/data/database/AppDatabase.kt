package com.ewbible.app.data.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.entity.BibleEntity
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
        ReadingPlanProgressEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bibleDao(): BibleDao

    companion object {
        private const val TAG = "AppDatabase"
        private const val DATABASE_NAME = "ewbible.db"
        private const val SEED_ASSET = "ewbible_seed.db"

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
                    .fallbackToDestructiveMigration(true)
                    .build()

                try {
                    val db = database.openHelper.writableDatabase
                    val verseCount = countRows(db, "bible")
                    if (verseCount == 0L) {
                        seedBibleData(appContext, db)
                    }

                    val seededCount = countRows(db, "bible")
                    check(seededCount > 0L) {
                        "Bible database contains no verses after initialization. Check the $SEED_ASSET asset and its schema."
                    }
                    Log.i(TAG, "Database ready: $seededCount Bible verses")
                    INSTANCE = database
                    database
                } catch (e: Throwable) {
                    database.close()
                    Log.e(TAG, "Database initialization failed", e)
                    throw IllegalStateException("Could not initialize the Bible database: ${e.message}", e)
                }
            }
        }

        private fun countRows(db: SQLiteDatabase, table: String): Long =
            db.rawQuery("SELECT COUNT(*) FROM `$table`", null).use { cursor ->
                check(cursor.moveToFirst()) { "Could not count rows in $table" }
                cursor.getLong(0)
            }

        private fun seedBibleData(context: Context, db: SQLiteDatabase) {
            val seedFile = File(context.cacheDir, "ewbible_seed.db")
            var attached = false
            try {
                seedFile.delete()
                context.assets.open(SEED_ASSET).use { input ->
                    FileOutputStream(seedFile).use { output -> input.copyTo(output) }
                }
                check(seedFile.length() > 0L) { "Seed asset was empty" }

                val escapedPath = seedFile.absolutePath.replace("'", "''")
                db.execSQL("ATTACH DATABASE '$escapedPath' AS bible_seed")
                attached = true

                // Import required content as one transaction so a failed seed cannot
                // leave a partially initialized database that appears healthy.
                db.beginTransaction()
                try {
                    db.execSQL("INSERT OR REPLACE INTO books (id, `key`, name, testament) SELECT id, `key`, name, testament FROM bible_seed.books")
                    db.execSQL("INSERT OR REPLACE INTO bible (book_id, chapter, verse, text, summary, what_happened, application) SELECT book_id, chapter, verse, text, summary, what_happened, application FROM bible_seed.bible")
                    db.execSQL("INSERT OR REPLACE INTO commentary (book_id, chapter, html_compressed) SELECT book_id, chapter, html_compressed FROM bible_seed.commentary")

                    val versesAfterImport = countRows(db, "bible")
                    val booksAfterImport = countRows(db, "books")
                    check(versesAfterImport > 0L) { "Seed import produced no Bible verses" }
                    check(booksAfterImport >= 66L) { "Seed import produced only $booksAfterImport books" }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Bible seed import failed", e)
                throw IllegalStateException("Failed to seed Bible data: ${e.message}", e)
            } finally {
                if (attached) {
                    try {
                        db.execSQL("DETACH DATABASE bible_seed")
                    } catch (detachError: Throwable) {
                        Log.w(TAG, "Could not detach seed database", detachError)
                    }
                }
                seedFile.delete()
            }
        }
    }
}
