package com.ewbible.app.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.ewbible.app.data.entity.BibleEntity
import com.ewbible.app.data.entity.BibleTranslationEntity
import com.ewbible.app.data.entity.BookEntity
import com.ewbible.app.data.entity.ChatEntity
import com.ewbible.app.data.entity.HighlightEntity
import com.ewbible.app.data.entity.MessageEntity
import com.ewbible.app.data.entity.NoteEntity
import com.ewbible.app.data.entity.ReadingPlanProgressEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BibleDao {

    // --- Bible / Books - NKJV ONLY ---

    @Query("""
        SELECT * FROM bible
        WHERE book_id = :bookId AND chapter = :chapter
        ORDER BY verse ASC
    """)
    fun getVerses(bookId: Int, chapter: Int): Flow<List<BibleEntity>>

    @Query("""
        SELECT * FROM bible
        WHERE book_id = :bookId
          AND chapter = :chapter
          AND verse = :verse
        LIMIT 1
    """)
    suspend fun getVerse(
        bookId: Int,
        chapter: Int,
        verse: Int
    ): BibleEntity?

    @Query("""
        SELECT * FROM bible
        WHERE book_id = :bookId
          AND chapter = :chapter
          AND verse BETWEEN :from AND :to
        ORDER BY verse ASC
    """)
    suspend fun getVerseRange(
        bookId: Int,
        chapter: Int,
        from: Int,
        to: Int
    ): List<BibleEntity>

    @Query("""
        SELECT * FROM bible
        ORDER BY book_id ASC, chapter ASC, verse ASC
    """)
    suspend fun getAllVersesSync(): List<BibleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVerses(verses: List<BibleEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVerse(verse: BibleEntity)

    // --- Other translations - separate table ---

    @Query("""
        SELECT * FROM bible_translations
        WHERE translation = :translation
          AND book_id = :bookId
          AND chapter = :chapter
        ORDER BY verse ASC
    """)
    fun getTranslationVerses(
        translation: String,
        bookId: Int,
        chapter: Int
    ): Flow<List<BibleTranslationEntity>>

    @Query("""
        SELECT * FROM bible_translations
        WHERE translation = :translation
          AND book_id = :bookId
          AND chapter = :chapter
        ORDER BY verse ASC
    """)
    suspend fun getTranslationVersesSync(
        translation: String,
        bookId: Int,
        chapter: Int
    ): List<BibleTranslationEntity>

    @Query("""
        SELECT * FROM bible_translations
        WHERE translation = :translation
          AND book_id = :bookId
          AND chapter = :chapter
          AND verse = :verse
        LIMIT 1
    """)
    suspend fun getTranslationVerse(
        translation: String,
        bookId: Int,
        chapter: Int,
        verse: Int
    ): BibleTranslationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTranslationVerses(
        verses: List<BibleTranslationEntity>
    )

    @Query("""
        SELECT DISTINCT translation
        FROM bible_translations
        ORDER BY translation ASC
    """)
    suspend fun getCachedTranslations(): List<String>

    // --- Search ---

    @Query("""
        SELECT * FROM bible
        WHERE text LIKE '%' || :query || '%'
        ORDER BY book_id ASC, chapter ASC, verse ASC
        LIMIT 100
    """)
    suspend fun searchVerses(query: String): List<BibleEntity>

    // --- Daily Verse / Random Verse ---

    @Query("SELECT COUNT(*) FROM bible")
    suspend fun getVerseCount(): Int

    @Query("""
        SELECT * FROM bible
        ORDER BY book_id ASC, chapter ASC, verse ASC
        LIMIT 1 OFFSET :offset
    """)
    suspend fun getVerseByOffset(offset: Int): BibleEntity?

    @Query("""
        SELECT * FROM bible
        ORDER BY book_id ASC, chapter ASC, verse ASC
        LIMIT 1
        OFFSET (
            (
                (random() % (SELECT COUNT(*) FROM bible))
                + (SELECT COUNT(*) FROM bible)
            ) % (SELECT COUNT(*) FROM bible)
        )
    """)
    suspend fun getRandomVerse(): BibleEntity?

    @Query("SELECT * FROM books ORDER BY id ASC")
    fun getAllBooks(): Flow<List<BookEntity>>

    @Query("""
        SELECT * FROM books
        WHERE `key` = :key
        LIMIT 1
    """)
    suspend fun getBookByKey(key: String): BookEntity?

    @Query("SELECT * FROM books WHERE id = :id LIMIT 1")
    suspend fun getBookById(id: Int): BookEntity?

    // --- Commentary ---

    @Query("""
        SELECT html_compressed FROM commentary
        WHERE book_id = :bookId AND chapter = :chapter
        LIMIT 1
    """)
    suspend fun getCommentaryCompressed(
        bookId: Int,
        chapter: Int
    ): ByteArray?

    // --- Highlights ---

    @Query("""
        SELECT * FROM highlights
        WHERE book_id = :bookId AND chapter = :chapter
    """)
    fun getHighlightsForChapter(
        bookId: Int,
        chapter: Int
    ): Flow<List<HighlightEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHighlight(h: HighlightEntity)

    @Query("""
        DELETE FROM highlights
        WHERE book_id = :bookId
          AND chapter = :chapter
          AND verse = :verse
    """)
    suspend fun deleteHighlight(
        bookId: Int,
        chapter: Int,
        verse: Int
    )

    // --- Notes ---

    @Query("""
        SELECT * FROM notes
        WHERE book_id = :bookId
          AND chapter = :chapter
          AND verse = :verse
        ORDER BY timestamp DESC
    """)
    fun getNotesForVerse(
        bookId: Int,
        chapter: Int,
        verse: Int
    ): Flow<List<NoteEntity>>

    @Query("""
        SELECT * FROM notes
        WHERE book_id = :bookId
          AND chapter = :chapter
        ORDER BY timestamp DESC
    """)
    fun getNotesForChapter(
        bookId: Int,
        chapter: Int
    ): Flow<List<NoteEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNote(note: NoteEntity)

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun deleteNote(id: Int)

    // --- Chats / Messages ---

    @Query("SELECT * FROM chats ORDER BY createdAt DESC")
    fun getAllChats(): Flow<List<ChatEntity>>

    @Query("SELECT * FROM chats ORDER BY createdAt DESC")
    suspend fun getAllChatsSync(): List<ChatEntity>

    @Query("SELECT * FROM chats WHERE id = :chatId LIMIT 1")
    suspend fun getChatById(chatId: Int): ChatEntity?

    @Update
    suspend fun updateChat(chat: ChatEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChat(chat: ChatEntity): Long

    @Query("DELETE FROM chats WHERE id = :id")
    suspend fun deleteChat(id: Int)

    @Query("""
        SELECT * FROM messages
        WHERE chatId = :chatId
        ORDER BY timestamp ASC
    """)
    fun getMessagesForChat(chatId: Int): Flow<List<MessageEntity>>

    @Query("""
        SELECT * FROM messages
        WHERE chatId = :chatId
        ORDER BY timestamp ASC
    """)
    suspend fun getMessagesForChatSync(chatId: Int): List<MessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(msg: MessageEntity): Long

    @Query("DELETE FROM messages WHERE chatId = :chatId")
    suspend fun deleteMessagesForChat(chatId: Int)

    // --- Reading Plan ---

    @Query("""
        SELECT * FROM reading_plan_progress
        WHERE planId = :planId
        ORDER BY day ASC
    """)
    fun getProgressForPlan(
        planId: String
    ): Flow<List<ReadingPlanProgressEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProgress(p: ReadingPlanProgressEntity)

    @Query("""
        DELETE FROM reading_plan_progress
        WHERE planId = :planId AND day = :day
    """)
    suspend fun deleteProgress(planId: String, day: Int)
}
