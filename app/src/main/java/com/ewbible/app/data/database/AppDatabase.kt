package com.ewbible.app.data.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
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
                    instance.openHelper.writableDatabase.close()
                } catch (e: Exception) { }

                try {
                    val dbFile = ctx.getDatabasePath("ewbible.db")
                    val seedFile = File(ctx.cacheDir, "seed.db")
                    ctx.assets.open("ewbible_seed.db").use { input ->
                        FileOutputStream(seedFile).use { out -> input.copyTo(out) }
                    }
                    val db = SQLiteDatabase.openDatabase(
                        dbFile.absolutePath, null,
                        SQLiteDatabase.OPEN_READWRITE
                    )
                    var count = 0L
                    db.rawQuery("SELECT COUNT(*) FROM bible", null).use { c ->
                        if (c.moveToFirst()) count = c.getLong(0)
                    }
                    if (count == 0L) {
                        db.execSQL("ATTACH DATABASE '${seedFile.absolutePath}' AS seed")
                        val tables = listOf(
                            "books",
                            "bible",
                            "commentary",
                            "chats",
                            "messages",
                            "highlights",
                            "notes",
                            "reading_plan_progress"
                        )
                        for (table in tables) {
                            try {
                                db.execSQL("INSERT INTO $table SELECT * FROM seed.$table")
                            } catch (e: Exception) {
                                android.util.Log.e("SEED", "seed failed for $table", e)
                            }
                        }
                        db.execSQL("DETACH DATABASE seed")
                    }
                    db.close()
                    seedFile.delete()
                } catch (e: Exception) {
                    android.util.Log.e("SEED", "seed failed", e)
                }

                INSTANCE = instance
                instance
            }
        }
    }
}