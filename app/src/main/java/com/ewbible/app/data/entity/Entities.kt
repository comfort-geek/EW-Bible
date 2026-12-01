package com.ewbible.app.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "books")
data class BookEntity(
    @PrimaryKey val id: Int,
    val name: String,
    val testament: String = "",
    val abbreviation: String = ""
)

@Entity(tableName = "bible", primaryKeys = ["book_id", "chapter", "verse"])
data class BibleEntity(
    val book_id: Int,
    val chapter: Int,
    val verse: Int,
    val text: String,
    val summary: String? = null,
    val what_happened: String? = null,
    val application: String? = null
)

@Entity(tableName = "highlights", primaryKeys = ["book_id", "chapter", "verse"])
data class HighlightEntity(
    val book_id: Int,
    val chapter: Int,
    val verse: Int,
    val color: Int = 0,
    val timestamp: Long = 0L
)

@Entity(tableName = "notes")
data class NoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val book_id: Int,
    val chapter: Int,
    val verse: Int,
    val text: String = "",
    val timestamp: Long = 0L
)

@Entity(tableName = "chats")
data class ChatEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String = "New Chat",
    val createdAt: Long = 0L
)

@Entity(tableName = "messages")
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val chatId: Long,
    val isUser: Boolean = true,
    val text: String = "",
    val timestamp: Long = 0L
)

@Entity(tableName = "reading_plan_progress", primaryKeys = ["planId", "day"])
data class ReadingPlanProgressEntity(
    val planId: String,
    val day: Int,
    val completedAt: Long = 0L
)
