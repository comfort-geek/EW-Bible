package com.ewbible.app.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey

// --- 1. bible ---
@Entity(tableName = "bible", primaryKeys = ["book_id", "chapter", "verse"])
data class BibleEntity(
    @ColumnInfo(name = "book_id") val bookId: Int,
    @ColumnInfo(name = "chapter") val chapter: Int,
    @ColumnInfo(name = "verse") val verse: Int,
    @ColumnInfo(name = "text") val text: String,
    @ColumnInfo(name = "summary") val summary: String?,
    @ColumnInfo(name = "what_happened") val whatHappened: String?,
    @ColumnInfo(name = "application") val application: String?
)

// --- 2. books ---
@Entity(tableName = "books")
data class BookEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: Int,
    @ColumnInfo(name = "key") val key: String,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "testament") val testament: String
)

// --- 3. chats ---
@Entity(tableName = "chats")
data class ChatEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Int = 0,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "ref") val ref: String,
    @ColumnInfo(name = "createdAt") val createdAt: Long
)

// --- 4. commentary ---
@Entity(tableName = "commentary", primaryKeys = ["book_id", "chapter"])
data class CommentaryEntity(
    @ColumnInfo(name = "book_id") val bookId: Int,
    @ColumnInfo(name = "chapter") val chapter: Int,
    @ColumnInfo(name = "html_compressed") val htmlCompressed: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CommentaryEntity) return false
        return bookId == other.bookId && chapter == other.chapter && htmlCompressed.contentEquals(other.htmlCompressed)
    }
    override fun hashCode(): Int {
        var r = bookId
        r = 31 * r + chapter
        r = 31 * r + htmlCompressed.contentHashCode()
        return r
    }
}

// --- 5. highlights ---
@Entity(tableName = "highlights", primaryKeys = ["book_id", "chapter", "verse"])
data class HighlightEntity(
    @ColumnInfo(name = "book_id") val bookId: Int,
    @ColumnInfo(name = "chapter") val chapter: Int,
    @ColumnInfo(name = "verse") val verse: Int,
    @ColumnInfo(name = "color") val color: Int
)

// --- 6. messages - FIXED: NO indices, file has no index ---
@Entity(
    tableName = "messages",
    foreignKeys = [ForeignKey(
        entity = ChatEntity::class,
        parentColumns = ["id"],
        childColumns = ["chatId"],
        onDelete = ForeignKey.CASCADE,
        onUpdate = ForeignKey.NO_ACTION
    )]
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Int = 0,
    @ColumnInfo(name = "chatId") val chatId: Int,
    @ColumnInfo(name = "text") val text: String,
    @ColumnInfo(name = "isUser") val isUser: Boolean,
    @ColumnInfo(name = "timestamp") val timestamp: Long
)

// --- 7. notes ---
@Entity(tableName = "notes")
data class NoteEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Int = 0,
    @ColumnInfo(name = "book_id") val bookId: Int,
    @ColumnInfo(name = "chapter") val chapter: Int,
    @ColumnInfo(name = "verse") val verse: Int,
    @ColumnInfo(name = "note_text") val noteText: String,
    @ColumnInfo(name = "timestamp") val timestamp: Long
)

// --- 8. reading_plan_progress - FIXED: NO = 0L, file has NO default ---
@Entity(tableName = "reading_plan_progress", primaryKeys = ["planId", "day"])
data class ReadingPlanProgressEntity(
    @ColumnInfo(name = "planId") val planId: String,
    @ColumnInfo(name = "day") val day: Int,
    @ColumnInfo(name = "completedAt") val completedAt: Long
)