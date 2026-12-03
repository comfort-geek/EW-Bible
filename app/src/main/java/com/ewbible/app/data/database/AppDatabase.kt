package com.ewbible.app.data.database

import android.content.Context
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
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val ctx = context.applicationContext
                val instance = Room.databaseBuilder(
                    ctx,
                    AppDatabase::class.java,
                    "ewbible.db"
                )
                    .fallbackToDestructiveMigration(true)
                    .build()

                try {
                    val db = instance.openHelper.writableDatabase
                    var count = 0L
                    db.query("SELECT COUNT(*) FROM bible").use { c ->
                        if (c.moveToFirst()) count = c.getLong(0)
                    }
                    if (count == 0L) {
                        val seedFile = File(ctx.cacheDir, "seed.db")
                        ctx.assets.open("ewbible_seed.db").use { input ->
                            FileOutputStream(seedFile).use { out -> input.copyTo(out) }
                        }
                        db.execSQL("ATTACH DATABASE '${seedFile.absolutePath}' AS seed")

                        // books: 4 cols, matches
                        try { db.execSQL("INSERT INTO books SELECT * FROM seed.books") } catch (e: Exception) { android.util.Log.e("SEED", "books", e) }

                        // bible: 7 cols in seed, Room has auto id -> explicit columns
                        try {
                            db.execSQL("INSERT INTO bible (bookId, chapter, verse, text, summary, whatHappened, application) SELECT book_id, chapter, verse, text, summary, what_happened, application FROM seed.bible")
                        } catch (e1: Exception) {
                            try {
                                db.execSQL("INSERT INTO bible (book_id, chapter, verse, text, summary, what_happened, application) SELECT book_id, chapter, verse, text, summary, what_happened, application FROM seed.bible")
                            } catch (e2: Exception) { android.util.Log.e("SEED", "bible failed", e2) }
                        }

                        // commentary: 3 cols in seed, Room has auto id -> explicit columns, BLOB stays BLOB
                        try {
                            db.execSQL("INSERT INTO commentary (bookId, chapter, htmlCompressed) SELECT book_id, chapter, html_compressed FROM seed.commentary")
                        } catch (e1: Exception) {
                            try {
                                db.execSQL("INSERT INTO commentary (book_id, chapter, html_compressed) SELECT book_id, chapter, html_compressed FROM seed.commentary")
                            } catch (e2: Exception) { android.util.Log.e("SEED", "commentary failed", e2) }
                        }

                        // rest: try SELECT *
                        val rest = listOf("chats", "messages", "highlights", "notes", "reading_plan_progress")
                        for (table in rest) {
                            try { db.execSQL("INSERT INTO $table SELECT * FROM seed.$table") } catch (e: Exception) { android.util.Log.e("SEED", "seed failed for $table", e) }
                        }

                        db.execSQL("DETACH DATABASE seed")
                        seedFile.delete()
                    }
                } catch (e: Exception) {
                    android.util.Log.e("SEED", "seed failed", e)
                }

                INSTANCE = instance
                instance
            }
        }
    }
}