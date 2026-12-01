package com.ewbible.app.data.database

import android.content.Context
import androidx.room.*

@Entity(tableName = "books")
data class BookEntity(
    @PrimaryKey val id: Int,
    val key: String = "",
    val name: String,
    val testament: String = ""
)

// NEW: Replaces VerseEntity + SummaryEntity
// Matches clean DB: bible(book_id, chapter, verse, text, summary, what_happened, application)
@Entity(
    tableName = "bible",
    primaryKeys = ["book_id", "chapter", "verse"]
)
data class BibleEntity(
    @ColumnInfo(name = "book_id") val bookId: Int,
    val chapter: Int,
    val verse: Int,
    val text: String,
    val summary: String? = null,
    @ColumnInfo(name = "what_happened") val whatHappened: String? = null,
    val application: String? = null
)

// DELETED: VerseEntity - table verses deleted from DB
// DELETED: SummaryEntity - table summaries deleted from DB

@Entity(
    tableName = "commentary",
    primaryKeys = ["book_id", "chapter"]
)
data class CommentaryEntity(
    @ColumnInfo(name = "book_id") val bookId: Int,
    val chapter: Int,
    @ColumnInfo(name = "html_compressed", typeAffinity = ColumnInfo.BLOB) val htmlCompressed: ByteArray = byteArrayOf()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CommentaryEntity) return false
        return bookId == other.bookId && chapter == other.chapter && htmlCompressed.contentEquals(other.htmlCompressed)
    }
    override fun hashCode(): Int {
        var result = bookId
        result = 31 * result + chapter
        result = 31 * result + htmlCompressed.contentHashCode()
        return result
    }
}

@Entity(
    tableName = "highlights",
    primaryKeys = ["book_id", "chapter", "verse"]
)
data class HighlightEntity(
    @ColumnInfo(name = "book_id") val bookId: Int,
    val chapter: Int,
    val verse: Int,
    val color: Int
)

@Entity(tableName = "notes")
data class NoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    @ColumnInfo(name = "book_id") val bookId: Int,
    val chapter: Int,
    val verse: Int,
    @ColumnInfo(name = "note_text") val text: String,
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "chats")
data class ChatEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String = "New Chat",
    val ref: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ChatEntity::class,
            parentColumns = ["id"],
            childColumns = ["chatId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("chatId")]
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val chatId: Long,
    val text: String,
    val isUser: Boolean,
    val timestamp: Long = System.currentTimeMillis()
)

// NEW: Reading Plan checkmarks only
@Entity(
    tableName = "reading_plan_progress",
    primaryKeys = ["planId", "day"]
)
data class ReadingPlanProgressEntity(
    val planId: String, // "bible_1yr" or "bible_6mo"
    val day: Int,
    val completedAt: Long = System.currentTimeMillis()
)

@Database(
    entities = [
        BookEntity::class,
        BibleEntity::class, // NEW - replaces VerseEntity + SummaryEntity
        CommentaryEntity::class,
        HighlightEntity::class,
        NoteEntity::class,
        ChatEntity::class,
        MessageEntity::class,
        ReadingPlanProgressEntity::class // NEW
    ],
    version = 4, // BUMPED from 3 -> schema changed
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bibleDao(): BibleDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "ewbible.db"
                )
                    .createFromAsset("ewbible.db")
                    .fallbackToDestructiveMigration(true)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}