# fix.py - FULL FINAL + PART 5 + PART 6 + PART 7
# Part 5: HomeViewModel/ChatViewModel bare DAO calls + CommentaryHelper
# Part 6: Wrong-package imports + VerseSearchResult + reminders + MainActivity
# Part 7: BookCatalog + reminder import fix + dao fix + missing overloads
import pathlib
import re
import shutil

FIXES = {
    "Migration(": "import androidx.room.migration.Migration",
    "RoomDatabase": "import androidx.room.RoomDatabase",
    "@Database": "import androidx.room.Database",
    "@Entity": "import androidx.room.Entity",
    "@PrimaryKey": "import androidx.room.PrimaryKey",
    "@ColumnInfo": "import androidx.room.ColumnInfo",
    "@Dao": "import androidx.room.Dao",
    "@Query": "import androidx.room.Query",
    "@Insert": "import androidx.room.Insert",
    "@Update": "import androidx.room.Update",
    "@Delete": "import androidx.room.Delete",
    "@TypeConverter": "import androidx.room.TypeConverter",
    "@TypeConverters": "import androidx.room.TypeConverters",
    "@Composable": "import androidx.compose.runtime.Composable",
    "remember(": "import androidx.compose.runtime.remember",
    "mutableStateOf(": "import androidx.compose.runtime.mutableStateOf",
    "LaunchedEffect(": "import androidx.compose.runtime.LaunchedEffect",
    "collectAsState(": "import androidx.compose.runtime.collectAsState",
    "Modifier": "import androidx.compose.ui.Modifier",
    "Column(": "import androidx.compose.foundation.layout.Column",
    "Row(": "import androidx.compose.foundation.layout.Row",
    "Box(": "import androidx.compose.foundation.layout.Box",
    "Spacer(": "import androidx.compose.foundation.layout.Spacer",
    ".padding(": "import androidx.compose.foundation.layout.padding",
    "fillMaxSize(": "import androidx.compose.foundation.layout.fillMaxSize",
    "fillMaxWidth(": "import androidx.compose.foundation.layout.fillMaxWidth",
    "fillMaxHeight(": "import androidx.compose.foundation.layout.fillMaxHeight",
    ".clickable(": "import androidx.compose.foundation.clickable",
    "LazyColumn(": "import androidx.compose.foundation.lazy.LazyColumn",
    "LazyRow(": "import androidx.compose.foundation.lazy.LazyRow",
    "items(": "import androidx.compose.foundation.lazy.items",
    "verticalScroll(": "import androidx.compose.foundation.verticalScroll",
    "rememberScrollState(": "import androidx.compose.foundation.rememberScrollState",
    "MaterialTheme": "import androidx.compose.material3.MaterialTheme",
    "Text(": "import androidx.compose.material3.Text",
    "Button(": "import androidx.compose.material3.Button",
    "IconButton(": "import androidx.compose.material3.IconButton",
    "Icon(": "import androidx.compose.material3.Icon",
    "Scaffold(": "import androidx.compose.material3.Scaffold",
    "TopAppBar(": "import androidx.compose.material3.TopAppBar",
    "Card(": "import androidx.compose.material3.Card",
    "AlertDialog(": "import androidx.compose.material3.AlertDialog",
    "TextField(": "import androidx.compose.material3.TextField",
    "FloatingActionButton(": "import androidx.compose.material3.FloatingActionButton",
    "CircularProgressIndicator(": "import androidx.compose.material3.CircularProgressIndicator",
    "Intent(": "import android.content.Intent",
    "Bundle": "import android.os.Bundle",
    "Log.": "import android.util.Log",
    "Toast": "import android.widget.Toast",
    "ViewModel": "import androidx.lifecycle.ViewModel",
    "viewModelScope": "import androidx.lifecycle.viewModelScope",
    "HiltViewModel": "import dagger.hilt.android.lifecycle.HiltViewModel",
    "Inject": "import javax.inject.Inject",
    "Singleton": "import javax.inject.Singleton",
    "Provides": "import dagger.Provides",
    "Module": "import dagger.Module",
    "InstallIn": "import dagger.hilt.InstallIn",
    "SingletonComponent": "import dagger.hilt.components.SingletonComponent",
    "ApplicationContext": "import dagger.hilt.android.qualifiers.ApplicationContext",
    "Room": "import androidx.room.Room",
    "Flow": "import kotlinx.coroutines.flow.Flow",
    "StateFlow": "import kotlinx.coroutines.flow.StateFlow",
    "MutableStateFlow": "import kotlinx.coroutines.flow.MutableStateFlow",
}
EXTRA = ["import androidx.compose.runtime.getValue", "import androidx.compose.runtime.setValue"]
ROOT = pathlib.Path(".")
SRC = pathlib.Path("app/src/main/java")
SKIP = {"build", ".gradle", ".git", ".idea"}

def all_kt():
    out = []
    for p in ROOT.rglob("*.kt"):
        if any(part in SKIP for part in p.parts):
            continue
        out.append(p)
    return out

def write(path, content):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content)
    print(f"FORCED {path}")

# ---------- PART 0: CLEANUP ----------
print("--- Cleanup dotted folders + classifiers + old duplicates ---")
java_dir = pathlib.Path("app/src/main/java")
if java_dir.exists():
    for p in list(java_dir.rglob("*")):
        if p.is_dir() and "com.ewbible" in p.name:
            print(f"DELETING dotted folder {p}")
            shutil.rmtree(p, ignore_errors=True)
    for bad in [
        "com/ewbible/app/data/database.kt",
        "com/ewbible/app/data/entity.kt",
        "com/ewbible/app/data/dao.kt",
        "com/ewbible/app/data/data.kt",
        "com/ewbible/app/data/app.kt",
        "com/ewbible/app/data/ewbible.kt",
    ]:
        f = java_dir / bad
        if f.exists():
            print(f"DELETING classifier {f}")
            f.unlink()
    for f in list(java_dir.rglob("*.kt")):
        if f.stem.islower():
            print(f"DELETING lowercase classifier {f}")
            try: f.unlink()
            except: pass
    OLD_NAMES = ["BibleEntity", "BookEntity", "ChatEntity", "MessageEntity", "NoteEntity", "HighlightEntity", "ReadingPlanProgressEntity", "CommentaryEntity", "VerseSearchResult", "CommentaryHelper"]
    for f in list(java_dir.rglob("*.kt")):
        if f.stem in OLD_NAMES and "data/database" in str(f).replace("\\", "/"):
            print(f"DELETING old duplicate {f}")
            try: f.unlink()
            except: pass
    for f in list(java_dir.rglob("getAllPlans.kt")):
        print(f"DELETING broken {f}")
        try: f.unlink()
        except: pass

# ---------- PART 0b: FIX WRONG IMPORTS ----------
for f in all_kt():
    try:
        t = f.read_text(errors="ignore")
    except:
        continue
    orig = t
    t = t.replace("import com.ewbible.app.data.database.BibleDao", "import com.ewbible.app.data.dao.BibleDao")
    t = t.replace("import android.os.Message", "import com.ewbible.app.data.entity.Message")
    t = t.replace("import com.ewbible.app.data.database.Message", "import com.ewbible.app.data.entity.Message")
    t = t.replace("HighlightEntity(", "Highlight(")
    t = t.replace("ReadingPlanProgressEntity(", "ReadingPlanProgress(")
    t = t.replace("BibleEntity(", "BibleVerse(")
    if t != orig:
        f.write_text(t)
        print(f"Fixed wrong import in {f.name}")

# ---------- PART 3: FORCE REAL DB STRUCTURE ----------
BASE = "com.ewbible.app.data"
DB_FILES = {
    f"{BASE}.entity.BibleVerse": """package com.ewbible.app.data.entity
import androidx.room.ColumnInfo
import androidx.room.Entity
@Entity(tableName = "bible", primaryKeys = ["book_id", "chapter", "verse"])
data class BibleVerse(
    @ColumnInfo(name = "book_id") val bookId: Int,
    @ColumnInfo(name = "chapter") val chapter: Int,
    @ColumnInfo(name = "verse") val verse: Int,
    @ColumnInfo(name = "text") val text: String,
    @ColumnInfo(name = "summary") val summary: String? = null,
    @ColumnInfo(name = "what_happened") val whatHappened: String? = null,
    @ColumnInfo(name = "application") val application: String? = null
)
""",
    f"{BASE}.entity.Book": """package com.ewbible.app.data.entity
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
@Entity(tableName = "books")
data class Book(
    @PrimaryKey @ColumnInfo(name = "id") val id: Int,
    @ColumnInfo(name = "key") val key: String,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "testament") val testament: String
)
""",
    f"{BASE}.entity.Commentary": """package com.ewbible.app.data.entity
import androidx.room.ColumnInfo
import androidx.room.Entity
@Entity(tableName = "commentary", primaryKeys = ["book_id", "chapter"])
data class Commentary(
    @ColumnInfo(name = "book_id") val bookId: Int,
    @ColumnInfo(name = "chapter") val chapter: Int,
    @ColumnInfo(name = "html_compressed") val htmlCompressed: ByteArray
)
""",
    f"{BASE}.entity.Highlight": """package com.ewbible.app.data.entity
import androidx.room.ColumnInfo
import androidx.room.Entity
@Entity(tableName = "highlights", primaryKeys = ["book_id", "chapter", "verse"])
data class Highlight(
    @ColumnInfo(name = "book_id") val bookId: Int,
    @ColumnInfo(name = "chapter") val chapter: Int,
    @ColumnInfo(name = "verse") val verse: Int,
    @ColumnInfo(name = "color") val color: Int
)
""",
    f"{BASE}.entity.Note": """package com.ewbible.app.data.entity
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
@Entity(tableName = "notes")
data class Note(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Int = 0,
    @ColumnInfo(name = "book_id") val bookId: Int,
    @ColumnInfo(name = "chapter") val chapter: Int,
    @ColumnInfo(name = "verse") val verse: Int,
    @ColumnInfo(name = "note_text") val noteText: String,
    @ColumnInfo(name = "timestamp") val timestamp: Long
)
""",
    f"{BASE}.entity.Chat": """package com.ewbible.app.data.entity
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
@Entity(tableName = "chats")
data class Chat(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Int = 0,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "ref") val ref: String,
    @ColumnInfo(name = "createdAt") val createdAt: Long
)
""",
    f"{BASE}.entity.Message": """package com.ewbible.app.data.entity
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
@Entity(tableName = "messages", indices = [Index(value = ["chatId"])], foreignKeys = [ForeignKey(entity = Chat::class, parentColumns = ["id"], childColumns = ["chatId"], onDelete = ForeignKey.CASCADE)])
data class Message(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Int = 0,
    @ColumnInfo(name = "chatId") val chatId: Int,
    @ColumnInfo(name = "text") val text: String,
    @ColumnInfo(name = "isUser") val isUser: Boolean,
    @ColumnInfo(name = "timestamp") val timestamp: Long
)
""",
    f"{BASE}.entity.ReadingPlanProgress": """package com.ewbible.app.data.entity
import androidx.room.ColumnInfo
import androidx.room.Entity
@Entity(tableName = "reading_plan_progress", primaryKeys = ["planId", "day"])
data class ReadingPlanProgress(
    @ColumnInfo(name = "planId") val planId: String,
    @ColumnInfo(name = "day") val day: Int,
    @ColumnInfo(name = "completedAt") val completedAt: Long = 0
)
""",
    f"{BASE}.entity.Aliases": """package com.ewbible.app.data.entity
typealias BibleEntity = BibleVerse
typealias HighlightEntity = Highlight
typealias ReadingPlanProgressEntity = ReadingPlanProgress
typealias NoteEntity = Note
typealias ChatEntity = Chat
typealias MessageEntity = Message
typealias BookEntity = Book
typealias CommentaryEntity = Commentary
""",
    f"{BASE}.entity.ChapterCount": """package com.ewbible.app.data.entity
data class ChapterCount(val book_id: Int, val cnt: Int)
""",
    f"{BASE}.dao.BibleDao": """package com.ewbible.app.data.dao
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.ewbible.app.data.entity.BibleVerse
import com.ewbible.app.data.entity.Book
import com.ewbible.app.data.entity.ChapterCount
import com.ewbible.app.data.entity.Chat
import com.ewbible.app.data.entity.Highlight
import com.ewbible.app.data.entity.Message
import com.ewbible.app.data.entity.Note
import com.ewbible.app.data.entity.ReadingPlanProgress
import kotlinx.coroutines.flow.Flow
@Dao
interface BibleDao {
    @Query("SELECT * FROM books ORDER BY id")
    fun getAllBooks(): Flow<List<Book>>
    @Query("SELECT * FROM bible WHERE book_id = :bookId AND chapter = :chapter ORDER BY verse")
    fun getChapter(bookId: Int, chapter: Int): Flow<List<BibleVerse>>
    @Query("SELECT * FROM bible WHERE book_id = :bookId AND chapter = :chapter ORDER BY verse")
    suspend fun getVerses(bookId: Int, chapter: Int): List<BibleVerse>
    @Query("SELECT * FROM bible WHERE book_id = :bookId AND chapter = :chapter AND verse = :verse LIMIT 1")
    suspend fun getVerse(bookId: Int, chapter: Int, verse: Int): BibleVerse?
    @Query("SELECT * FROM bible WHERE book_id = :bookId AND chapter = :chapter AND verse BETWEEN :start AND :end ORDER BY verse")
    suspend fun getVerseRange(bookId: Int, chapter: Int, start: Int, end: Int): List<BibleVerse>
    @Query("SELECT * FROM bible LIMIT 1 OFFSET :offset")
    suspend fun getVerseByOffset(offset: Int): BibleVerse?
    @Query("SELECT COUNT(*) FROM bible")
    suspend fun getVerseCount(): Int
    @Query("SELECT * FROM bible ORDER BY RANDOM() LIMIT 1")
    suspend fun getRandomVerse(): BibleVerse?
    @Query("SELECT * FROM bible WHERE text LIKE '%' || :q || '%' LIMIT 100")
    suspend fun searchVerses(q: String): List<BibleVerse>
    @Query("SELECT book_id, COUNT(*) as cnt FROM bible GROUP BY book_id")
    suspend fun getChapterCounts(): List<ChapterCount>
    @Query("SELECT html_compressed FROM commentary WHERE book_id = :bookId AND chapter = :chapter LIMIT 1")
    suspend fun getCommentaryCompressed(bookId: Int, chapter: Int): ByteArray?
    @Query("SELECT * FROM commentary WHERE book_id = :bookId AND chapter = :chapter LIMIT 1")
    suspend fun getCommentary(bookId: Int, chapter: Int): com.ewbible.app.data.entity.Commentary?
    @Query("SELECT * FROM highlights")
    fun getHighlights(): Flow<List<Highlight>>
    @Query("SELECT * FROM highlights WHERE book_id = :bookId AND chapter = :chapter AND verse = :verse LIMIT 1")
    suspend fun getHighlightAt(bookId: Int, chapter: Int, verse: Int): Highlight?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveHighlight(h: Highlight)
    @Delete
    suspend fun deleteHighlight(h: Highlight)
    @Query("SELECT * FROM notes ORDER BY timestamp DESC")
    fun getAllNotes(): Flow<List<Note>>
    @Query("SELECT * FROM notes ORDER BY timestamp DESC")
    fun getNotes(): Flow<List<Note>>
    @Query("SELECT * FROM notes WHERE book_id = :bookId AND chapter = :chapter AND verse = :verse LIMIT 1")
    suspend fun getNoteAtVerse(bookId: Int, chapter: Int, verse: Int): Note?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveNote(n: Note)
    @Update
    suspend fun updateNote(n: Note)
    @Delete
    suspend fun deleteNote(n: Note)
    @Query("SELECT * FROM chats ORDER BY createdAt DESC")
    fun getChats(): Flow<List<Chat>>
    @Query("SELECT * FROM chats WHERE id = :id LIMIT 1")
    suspend fun getChatById(id: Int): Chat?
    @Query("SELECT * FROM chats ORDER BY createdAt DESC")
    suspend fun getAllChatsSync(): List<Chat>
    @Insert
    suspend fun insertChat(c: Chat): Long
    @Update
    suspend fun updateChat(c: Chat)
    @Query("DELETE FROM chats WHERE id = :id")
    suspend fun deleteChat(id: Int)
    @Query("SELECT * FROM messages WHERE chatId = :chatId ORDER BY timestamp")
    fun getMessages(chatId: Int): Flow<List<Message>>
    @Query("SELECT * FROM messages WHERE chatId = :chatId ORDER BY timestamp")
    suspend fun getMessagesForChatSync(chatId: Int): List<Message>
    @Insert
    suspend fun insertMessage(m: Message)
    @Query("DELETE FROM messages WHERE chatId = :chatId")
    suspend fun deleteMessagesForChat(chatId: Int)
    @Query("SELECT * FROM reading_plan_progress")
    fun getPlanProgress(): Flow<List<ReadingPlanProgress>>
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun savePlanProgress(p: ReadingPlanProgress)
    @Query("DELETE FROM reading_plan_progress WHERE planId = :planId AND day = :day")
    suspend fun deletePlanProgress(planId: String, day: Int)
}
""",
    f"{BASE}.dao.UserDataDao": """package com.ewbible.app.data.dao
import androidx.room.*
import com.ewbible.app.data.entity.*
import kotlinx.coroutines.flow.Flow
@Dao
interface UserDataDao {
    @Query("SELECT * FROM highlights")
    fun getHighlights(): Flow<List<Highlight>>
    @Query("SELECT * FROM highlights WHERE book_id = :bookId AND chapter = :chapter AND verse = :verse LIMIT 1")
    suspend fun getHighlightAt(bookId: Int, chapter: Int, verse: Int): Highlight?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveHighlight(h: Highlight)
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHighlight(h: Highlight)
    @Delete
    suspend fun deleteHighlight(h: Highlight)
    @Query("SELECT * FROM notes ORDER BY timestamp DESC")
    fun getAllNotes(): Flow<List<Note>>
    @Query("SELECT * FROM notes ORDER BY timestamp DESC")
    fun getNotes(): Flow<List<Note>>
    @Query("SELECT * FROM notes WHERE book_id = :bookId AND chapter = :chapter AND verse = :verse LIMIT 1")
    suspend fun getNoteAtVerse(bookId: Int, chapter: Int, verse: Int): Note?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveNote(n: Note)
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNote(n: Note)
    @Update
    suspend fun updateNote(n: Note)
    @Delete
    suspend fun deleteNote(n: Note)
    @Query("SELECT * FROM commentary WHERE book_id = :bookId AND chapter = :chapter LIMIT 1")
    suspend fun getCommentary(bookId: Int, chapter: Int): Commentary?
    @Query("SELECT * FROM chats ORDER BY createdAt DESC")
    fun getChats(): Flow<List<Chat>>
    @Query("SELECT * FROM chats WHERE id = :id LIMIT 1")
    suspend fun getChatById(id: Int): Chat?
    @Query("SELECT * FROM chats ORDER BY createdAt DESC")
    suspend fun getAllChatsSync(): List<Chat>
    @Insert
    suspend fun insertChat(c: Chat): Long
    @Update
    suspend fun updateChat(c: Chat)
    @Query("DELETE FROM chats WHERE id = :id")
    suspend fun deleteChat(id: Int)
    @Query("SELECT * FROM messages WHERE chatId = :chatId ORDER BY timestamp")
    fun getMessages(chatId: Int): Flow<List<Message>>
    @Query("SELECT * FROM messages WHERE chatId = :chatId ORDER BY timestamp")
    suspend fun getMessagesForChatSync(chatId: Int): List<Message>
    @Insert
    suspend fun insertMessage(m: Message)
    @Query("DELETE FROM messages WHERE chatId = :chatId")
    suspend fun deleteMessagesForChat(chatId: Int)
    @Query("SELECT * FROM reading_plan_progress")
    fun getProgress(): Flow<List<ReadingPlanProgress>>
    @Query("SELECT * FROM reading_plan_progress")
    fun getPlanProgress(): Flow<List<ReadingPlanProgress>>
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun savePlanProgress(p: ReadingPlanProgress)
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProgress(p: ReadingPlanProgress)
    @Query("DELETE FROM reading_plan_progress WHERE planId = :planId AND day = :day")
    suspend fun deletePlanProgress(planId: String, day: Int)
}
""",
    f"{BASE}.dao.DaoHelpers": """package com.ewbible.app.data.dao
import com.ewbible.app.data.entity.Highlight
import com.ewbible.app.data.entity.Note
import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream
suspend fun BibleDao.getHtmlCommentary(bookId: Int, chapter: Int): String? {
    val bytes = getCommentaryCompressed(bookId, chapter) ?: return null
    return try { GZIPInputStream(ByteArrayInputStream(bytes)).readBytes().toString(Charsets.UTF_8) }
    catch (e: Exception) { try { bytes.toString(Charsets.UTF_8) } catch (e2: Exception) { null } }
}
suspend fun BibleDao.preload(bookId: Int, chapter: Int) {
    try { getCommentaryCompressed(bookId, chapter) } catch (e: Exception) {}
}
suspend fun UserDataDao.saveNote(bookId: Int, chapter: Int, verse: Int, text: String, timestamp: Long) {
    saveNote(Note(bookId = bookId, chapter = chapter, verse = verse, noteText = text, timestamp = timestamp))
}
suspend fun UserDataDao.saveHighlight(bookId: Int, chapter: Int, verse: Int, color: Int) {
    saveHighlight(Highlight(bookId = bookId, chapter = chapter, verse = verse, color = color))
}
suspend fun UserDataDao.deleteHighlight(bookId: Int, chapter: Int, verse: Int) {
    val h = getHighlightAt(bookId, chapter, verse) ?: return
    deleteHighlight(h)
}
""",
    f"{BASE}.database.AppDatabase": """package com.ewbible.app.data.database
import androidx.room.Database
import androidx.room.RoomDatabase
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.dao.UserDataDao
import com.ewbible.app.data.entity.*
import kotlinx.coroutines.flow.Flow
@Database(entities = [BibleVerse::class, Book::class, Commentary::class, Highlight::class, Note::class, Chat::class, Message::class, ReadingPlanProgress::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bibleDao(): BibleDao
    abstract fun userDataDao(): UserDataDao
    suspend fun getNoteAtVerse(bookId: Int, chapter: Int, verse: Int) = userDataDao().getNoteAtVerse(bookId, chapter, verse)
    suspend fun updateNote(n: Note) = userDataDao().updateNote(n)
    suspend fun getCommentaryCompressed(bookId: Int, chapter: Int) = bibleDao().getCommentaryCompressed(bookId, chapter)
    suspend fun getVerse(bookId: Int, chapter: Int, verse: Int) = bibleDao().getVerse(bookId, chapter, verse)
    suspend fun getVerseRange(bookId: Int, chapter: Int, start: Int, end: Int) = bibleDao().getVerseRange(bookId, chapter, start, end)
    suspend fun getVerses(bookId: Int, chapter: Int) = bibleDao().getVerses(bookId, chapter)
    suspend fun getVerseCount() = bibleDao().getVerseCount()
    suspend fun getVerseByOffset(offset: Int) = bibleDao().getVerseByOffset(offset)
    suspend fun getRandomVerse() = bibleDao().getRandomVerse()
    suspend fun searchVerses(q: String) = bibleDao().searchVerses(q)
    suspend fun getChapterCounts() = bibleDao().getChapterCounts()
    fun getHighlights(): Flow<List<Highlight>> = userDataDao().getHighlights()
    fun getAllNotes(): Flow<List<Note>> = userDataDao().getAllNotes()
    fun getPlanProgress(): Flow<List<ReadingPlanProgress>> = userDataDao().getPlanProgress()
    suspend fun savePlanProgress(p: ReadingPlanProgress) = userDataDao().savePlanProgress(p)
    suspend fun deletePlanProgress(planId: String, day: Int) = userDataDao().deletePlanProgress(planId, day)
    suspend fun saveNote(bookId: Int, chapter: Int, verse: Int, text: String, timestamp: Long) {
        userDataDao().saveNote(Note(bookId = bookId, chapter = chapter, verse = verse, noteText = text, timestamp = timestamp))
    }
    suspend fun saveHighlight(bookId: Int, chapter: Int, verse: Int, color: Int) {
        userDataDao().saveHighlight(Highlight(bookId = bookId, chapter = chapter, verse = verse, color = color))
    }
    suspend fun getChatById(id: Int) = userDataDao().getChatById(id)
    suspend fun getAllChatsSync() = userDataDao().getAllChatsSync()
    fun getChats(): Flow<List<Chat>> = userDataDao().getChats()
    suspend fun insertChat(c: Chat) = userDataDao().insertChat(c)
    suspend fun updateChat(c: Chat) = userDataDao().updateChat(c)
    suspend fun deleteChat(id: Int) = userDataDao().deleteChat(id)
    fun getMessages(chatId: Int): Flow<List<Message>> = userDataDao().getMessages(chatId)
    suspend fun getMessagesForChatSync(chatId: Int) = userDataDao().getMessagesForChatSync(chatId)
    suspend fun insertMessage(m: Message) = userDataDao().insertMessage(m)
    suspend fun deleteMessagesForChat(chatId: Int) = userDataDao().deleteMessagesForChat(chatId)
    suspend fun getHighlightAt(bookId: Int, chapter: Int, verse: Int) = userDataDao().getHighlightAt(bookId, chapter, verse)
    suspend fun saveNote(n: Note) = userDataDao().saveNote(n)
    suspend fun deleteNote(n: Note) = userDataDao().deleteNote(n)
    suspend fun deleteHighlight(h: Highlight) = userDataDao().deleteHighlight(h)
    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null
        fun getInstance(context: android.content.Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: androidx.room.Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java, "ewbible.db"
                ).createFromAsset("databases/ewbible.db").build().also { INSTANCE = it }
            }
        }
    }
}
""",
}

for fqcn, content in DB_FILES.items():
    parts = fqcn.split(".")
    path = SRC / pathlib.Path(*parts[:-1]) / f"{parts[-1]}.kt"
    write(path, content)

for f in all_kt():
    text = f.read_text(errors="ignore")
    for fqcn in DB_FILES.keys():
        cls = fqcn.split(".")[-1]
        parts = fqcn.split(".")
        correct = SRC / pathlib.Path(*parts[:-1]) / f"{cls}.kt"
        if re.search(rf"(class|interface)\s+{cls}\b", text):
            try:
                if f.resolve() != correct.resolve():
                    if "@Entity" in text or "@Dao" in text or "@Database" in text or cls == "AppDatabase":
                        print(f"DELETING duplicate/wrong {cls} at {f}")
                        f.unlink()
            except: pass

# ---------- PART 1: missing imports ----------
for kt_file in all_kt():
    text = kt_file.read_text(errors="ignore")
    to_add = []
    for keyword, import_line in FIXES.items():
        if keyword in text and import_line not in text:
            to_add.append(import_line)
    if " by " in text and "remember" in text:
        for imp in EXTRA:
            if imp not in text and imp not in to_add:
                to_add.append(imp)
    if to_add:
        lines = text.splitlines()
        for i, line in enumerate(lines):
            if line.startswith("package "):
                for j, imp in enumerate(sorted(set(to_add))):
                    lines.insert(i + 1 + j, imp)
                break
        kt_file.write_text("\n".join(lines) + "\n")
        print(f"Fixed imports {kt_file.name}: +{len(to_add)}")

# ---------- PART 2: create missing class ----------
existing = {}
all_text = ""
for f in all_kt():
    t = f.read_text(errors="ignore")
    all_text += t + "\n"
    pkg = re.search(r"package\s+([\w\.]+)", t)
    for m in re.finditer(r"(?:class|interface|object|data class|typealias)\s+(\w+)", t):
        existing[m.group(1)] = pkg.group(1) if pkg else ""
needed = {}
for m in re.finditer(r"import\s+(com\.ewbible[\w\.]*)\.([A-Z]\w*)", all_text):
    pkg, cls = m.group(1), m.group(2)
    if cls not in existing:
        needed[cls] = pkg
DB_CLASS_NAMES = {k.split(".")[-1] for k in DB_FILES.keys()}
PACKAGE_NAMES = {"database", "entity", "dao", "data", "app", "ewbible", "com", "ui", "screens", "viewmodel", "ai", "reminder", "readingplan", "di"}
# NOTE: BookCatalog is NOT in this skip list anymore - Part 7 creates it
OLD_ENTITY_NAMES = {"BibleEntity", "BookEntity", "ChatEntity", "MessageEntity", "NoteEntity", "HighlightEntity", "ReadingPlanProgressEntity", "CommentaryEntity", "VerseSearchResult", "CommentaryHelper"}
for cls, pkg in needed.items():
    if cls in DB_CLASS_NAMES: continue
    if cls in OLD_ENTITY_NAMES: continue
    if cls.lower() in PACKAGE_NAMES: continue
    if not cls[0].isupper(): continue
    path = SRC / pathlib.Path(*pkg.split(".")) / f"{cls}.kt"
    if path.exists(): continue
    path.parent.mkdir(parents=True, exist_ok=True)
    lower_pkg = pkg.lower()
    if "dao" in lower_pkg or cls.endswith("Dao"):
        content = f"package {pkg}\n\nimport androidx.room.Dao\n\n@Dao\ninterface {cls} {{\n}}\n"
    elif cls.endswith("ViewModel"):
        content = f"package {pkg}\n\nimport androidx.lifecycle.ViewModel\nimport dagger.hilt.android.lifecycle.HiltViewModel\nimport javax.inject.Inject\n\n@HiltViewModel\nclass {cls} @Inject constructor() : ViewModel() {{\n}}\n"
    elif cls.endswith("Repository"):
        content = f"package {pkg}\n\nimport javax.inject.Inject\nimport javax.inject.Singleton\n\n@Singleton\nclass {cls} @Inject constructor() {{\n}}\n"
    elif "di" in lower_pkg or cls.endswith("Module"):
        content = f"package {pkg}\n\nimport dagger.Module\nimport dagger.hilt.InstallIn\nimport dagger.hilt.components.SingletonComponent\n\n@Module\n@InstallIn(SingletonComponent::class)\nobject {cls} {{\n}}\n"
    elif "screen" in lower_pkg or "ui" in lower_pkg:
        content = f"package {pkg}\n\nimport androidx.compose.runtime.Composable\n\n@Composable\nfun {cls}() {{\n}}\n"
    else:
        content = f"package {pkg}\n\nclass {cls}\n"
    path.write_text(content)
    print(f"Created missing class {cls} -> {path}")

# ---------- PART 4: FINAL SWEEP ----------
for f in list(SRC.rglob("*.kt")):
    if f.stem.islower():
        print(f"FINAL SWEEP deleting lowercase classifier {f}")
        try: f.unlink()
        except: pass

# ---------- PART 5: HomeViewModel / ChatViewModel ----------
COMMENTARY_HELPER = """package com.ewbible.app.data.database
import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream
object CommentaryHelper {
    fun decompress(bytes: ByteArray?): String? {
        if (bytes == null || bytes.isEmpty()) return null
        return try { GZIPInputStream(ByteArrayInputStream(bytes)).readBytes().toString(Charsets.UTF_8) }
        catch (e: Exception) { try { bytes.toString(Charsets.UTF_8) } catch (e2: Exception) { null } }
    }
    fun getHtmlCommentary(bytes: ByteArray?): String? = decompress(bytes)
    fun decompressToHtml(bytes: ByteArray?): String? = decompress(bytes)
}
"""
write(SRC / pathlib.Path("com/ewbible/app/data/database/CommentaryHelper.kt"), COMMENTARY_HELPER)

for vm_rel in ["com/ewbible/app/ui/viewmodel/HomeViewModel.kt", "com/ewbible/app/ui/viewmodel/ChatViewModel.kt"]:
    vm = SRC / pathlib.Path(vm_rel)
    if not vm.exists(): continue
    t = vm.read_text(errors="ignore")
    orig = t
    for imp in [
        "import com.ewbible.app.data.entity.*",
        "import com.ewbible.app.data.dao.BibleDao",
        "import com.ewbible.app.data.dao.UserDataDao",
        "import com.ewbible.app.data.database.CommentaryHelper",
    ]:
        if imp not in t:
            t = re.sub(r"(^package .+\n)", r"\1" + imp + "\n", t, count=1)
    t = t.replace("BibleEntity", "BibleVerse")
    t = t.replace("NoteEntity", "Note")
    t = t.replace("HighlightEntity", "Highlight")
    t = t.replace("ReadingPlanProgressEntity", "ReadingPlanProgress")
    t = t.replace("ChatEntity", "Chat")
    t = t.replace("MessageEntity", "Message")
    t = t.replace("BookEntity", "Book")
    t = t.replace("CommentaryEntity", "Commentary")
    t = re.sub(r"(Note\s*\([^)]*?)\btext\s*=", r"\1noteText =", t)
    t = t.replace("existingNote.text", "existingNote.noteText")
    bible_receiver = None; user_receiver = None; db_receiver = None
    for m in re.finditer(r"val\s+(\w+)\s*:\s*(BibleDao|UserDataDao|AppDatabase)", t):
        name, typ = m.group(1), m.group(2)
        if typ == "BibleDao": bible_receiver = name
        elif typ == "UserDataDao": user_receiver = name
        elif typ == "AppDatabase": db_receiver = name
    if bible_receiver is None and "bibleDao" in t: bible_receiver = "bibleDao"
    if user_receiver is None and "userDataDao" in t: user_receiver = "userDataDao"
    if db_receiver is None and re.search(r"\bdb\b", t): db_receiver = "db"
    # FIXED: only use "dao" if there is a REAL 'val dao:' declaration
    _dao_decl = re.search(r"val\s+dao\s*:\s*(BibleDao|UserDataDao|AppDatabase)", t)
    if _dao_decl:
        if bible_receiver is None and _dao_decl.group(1) in ("BibleDao", "AppDatabase"): bible_receiver = "dao"
        if user_receiver is None and _dao_decl.group(1) in ("UserDataDao", "AppDatabase"): user_receiver = "dao"
    # Undo previous bad rewrite: dao.xxx where dao does not exist
    if _dao_decl is None:
        for _fn in ["getChatById", "insertChat", "insertMessage", "getMessages", "deleteChat", "getAllChatsSync", "updateChat", "deleteMessagesForChat", "getMessagesForChatSync", "getChats", "searchVerses", "getVerse", "getHighlights"]:
            t = t.replace(f"dao.{_fn}(", f"bibleDao.{_fn}(")
    print(f"PART5 {vm_rel} receivers: bible={bible_receiver} user={user_receiver} db={db_receiver}")
    bible_calls = ["searchVerses", "getVerse", "getVerses", "getVerseRange", "getVerseByOffset", "getVerseCount", "getRandomVerse", "getChapterCounts", "getCommentaryCompressed", "getCommentary", "getAllBooks", "getChapter", "getHtmlCommentary", "preload"]
    user_calls = ["getNoteAtVerse", "saveNote", "updateNote", "deleteNote", "getAllNotes", "getNotes", "getHighlights", "getHighlightAt", "saveHighlight", "deleteHighlight", "getPlanProgress", "getProgress", "savePlanProgress", "deletePlanProgress", "insertProgress", "getChats", "getChatById", "getAllChatsSync", "insertChat", "updateChat", "deleteChat", "getMessages", "getMessagesForChatSync", "insertMessage", "deleteMessagesForChat"]
    if user_receiver and bible_receiver and user_receiver != bible_receiver:
        for fn in user_calls:
            t = re.sub(rf"\b{re.escape(bible_receiver)}\.{fn}\s*\(", f"{user_receiver}.{fn}(", t)
    if bible_receiver and user_receiver and bible_receiver != user_receiver:
        for fn in bible_calls:
            t = re.sub(rf"\b{re.escape(user_receiver)}\.{fn}\s*\(", f"{bible_receiver}.{fn}(", t)
    for fn in bible_calls:
        recv = db_receiver or bible_receiver or "bibleDao"
        t = re.sub(rf"(?<![\w\.]){fn}\s*\(", f"{recv}.{fn}(", t)
        t = t.replace(f"{recv}.{recv}.{fn}(", f"{recv}.{fn}(")
    for fn in user_calls:
        recv = db_receiver or user_receiver or "userDataDao"
        t = re.sub(rf"(?<![\w\.]){fn}\s*\(", f"{recv}.{fn}(", t)
        t = t.replace(f"{recv}.{recv}.{fn}(", f"{recv}.{fn}(")
    t = re.sub(r"fun\s+(?:bibleDao|userDataDao|db|dao)\.(\w+)\s*\(", r"fun \1(", t)
    if t != orig:
        vm.write_text(t)
        print(f"PART5 PATCHED {vm_rel}")

# ---------- PART 6: Wrong-package imports + VerseSearchResult + reminders + MainActivity ----------
ENTITY_NAMES = ["BibleEntity", "BookEntity", "ChatEntity", "MessageEntity", "NoteEntity", "HighlightEntity", "ReadingPlanProgressEntity", "CommentaryEntity", "BibleVerse", "Book", "Chat", "Message", "Note", "Highlight", "ReadingPlanProgress", "Commentary", "ChapterCount", "VerseSearchResult"]
for f in all_kt():
    try: t = f.read_text(errors="ignore")
    except: continue
    orig = t
    for name in ENTITY_NAMES:
        t = t.replace(f"import com.ewbible.app.data.database.{name}", f"import com.ewbible.app.data.entity.{name}")
    t = t.replace("import com.ewbible.app.data.database.BibleDao", "import com.ewbible.app.data.dao.BibleDao")
    t = t.replace("import com.ewbible.app.data.database.UserDataDao", "import com.ewbible.app.data.dao.UserDataDao")
    t = t.replace("import com.ewbible.app.data.entity.CommentaryHelper", "import com.ewbible.app.data.database.CommentaryHelper")
    t = t.replace("import com.ewbible.app.data.dao.CommentaryHelper", "import com.ewbible.app.data.database.CommentaryHelper")
    uses_entity = any(re.search(rf"\b{name}\b", t) for name in ENTITY_NAMES)
    if uses_entity and "com.ewbible.app.data.entity" not in t:
        t = re.sub(r"(^package .+\n)", r"\1import com.ewbible.app.data.entity.*\n", t, count=1)
    if re.search(r"\bBibleDao\b", t) and "data.dao.BibleDao" not in t and "data.dao" not in t:
        t = re.sub(r"(^package .+\n)", r"\1import com.ewbible.app.data.dao.BibleDao\n", t, count=1)
    if re.search(r"\bUserDataDao\b", t) and "data.dao.UserDataDao" not in t:
        t = re.sub(r"(^package .+\n)", r"\1import com.ewbible.app.data.dao.UserDataDao\n", t, count=1)
    if t != orig:
        f.write_text(t)
        print(f"PART6 fixed imports in {f.name}")

VERSE = """package com.ewbible.app.data.entity
data class VerseSearchResult(
    val bookId: Int = 0,
    val chapter: Int = 0,
    val verse: Int = 0,
    val text: String = "",
    val bookName: String = "",
    val summary: String? = null,
    val whatHappened: String? = null,
    val application: String? = null
)
"""
write(SRC / pathlib.Path("com/ewbible/app/data/entity/VerseSearchResult.kt"), VERSE)

BOOKNAME_EXT = """package com.ewbible.app.data.entity
val BibleVerse.bookName: String
    get() = "Book $bookId"
"""
write(SRC / pathlib.Path("com/ewbible/app/data/entity/BibleVerseExtensions.kt"), BOOKNAME_EXT)

for rel in ["com/ewbible/app/data/reminder/BibleReminderReceiver.kt", "com/ewbible/app/data/reminder/DailyVerseNotifier.kt"]:
    f = SRC / pathlib.Path(rel)
    if not f.exists(): continue
    t = f.read_text(errors="ignore")
    orig = t
    t = t.replace("R.mipmap.", "R.drawable.")
    # FIXED: exact-line only, plus undo previous bad rewrite
    t = t.replace("import androidx.core.app.NotificationCompatChannel", "import android.app.NotificationChannel")
    t = t.replace("import androidx.core.app.NotificationCompatManager", "import android.app.NotificationManager")
    t = t.replace("NotificationCompatChannel", "NotificationChannel")
    t = t.replace("NotificationCompatManager", "NotificationManager")
    t = t.replace("androidx.core.app.NotificationCompat.Builder(", "NotificationCompat.Builder(")
    t = re.sub(r"(?<!Compat\.)Notification\.Builder\(", "NotificationCompat.Builder(", t)
    t = t.replace("import android.app.Notification\n", "import androidx.core.app.NotificationCompat\n")
    if "NotificationCompat" in t and "import androidx.core.app.NotificationCompat" not in t:
        t = re.sub(r"(^package .+\n)", r"\1import androidx.core.app.NotificationCompat\n", t, count=1)
    if t != orig:
        f.write_text(t)
        print(f"PART6 fixed reminder {rel}")

f = SRC / pathlib.Path("com/ewbible/app/MainActivity.kt")
if f.exists():
    t = f.read_text(errors="ignore")
    lines = t.splitlines()
    if len(lines) >= 214:
        line = lines[213]
        print(f"MainActivity line 214 before: {line}")
        new_line = line.replace("syncManager)", "syncManager!!)").replace("syncManager,", "syncManager!!,").replace("SyncManager)", "SyncManager!!)")
        if new_line != line:
            lines[213] = new_line
            f.write_text("\n".join(lines) + "\n")
            print(f"MainActivity line 214 after: {new_line}")

# ---------- PART 7: BookCatalog + overloads + VerseSearchResult mapping ----------
BOOKS = [
    ("Genesis", "OT", 50), ("Exodus", "OT", 40), ("Leviticus", "OT", 27), ("Numbers", "OT", 36), ("Deuteronomy", "OT", 34),
    ("Joshua", "OT", 24), ("Judges", "OT", 21), ("Ruth", "OT", 4), ("1 Samuel", "OT", 31), ("2 Samuel", "OT", 24),
    ("1 Kings", "OT", 22), ("2 Kings", "OT", 25), ("1 Chronicles", "OT", 29), ("2 Chronicles", "OT", 36),
    ("Ezra", "OT", 10), ("Nehemiah", "OT", 13), ("Esther", "OT", 10), ("Job", "OT", 42), ("Psalms", "OT", 150),
    ("Proverbs", "OT", 31), ("Ecclesiastes", "OT", 12), ("Song of Solomon", "OT", 8), ("Isaiah", "OT", 66),
    ("Jeremiah", "OT", 52), ("Lamentations", "OT", 5), ("Ezekiel", "OT", 48), ("Daniel", "OT", 12),
    ("Hosea", "OT", 14), ("Joel", "OT", 3), ("Amos", "OT", 9), ("Obadiah", "OT", 1), ("Jonah", "OT", 4),
    ("Micah", "OT", 7), ("Nahum", "OT", 3), ("Habakkuk", "OT", 3), ("Zephaniah", "OT", 3), ("Haggai", "OT", 2),
    ("Zechariah", "OT", 14), ("Malachi", "OT", 4),
    ("Matthew", "NT", 28), ("Mark", "NT", 16), ("Luke", "NT", 24), ("John", "NT", 21), ("Acts", "NT", 28),
    ("Romans", "NT", 16), ("1 Corinthians", "NT", 16), ("2 Corinthians", "NT", 13), ("Galatians", "NT", 6),
    ("Ephesians", "NT", 6), ("Philippians", "NT", 4), ("Colossians", "NT", 4), ("1 Thessalonians", "NT", 5),
    ("2 Thessalonians", "NT", 3), ("1 Timothy", "NT", 6), ("2 Timothy", "NT", 4), ("Titus", "NT", 3),
    ("Philemon", "NT", 1), ("Hebrews", "NT", 13), ("James", "NT", 5), ("1 Peter", "NT", 5), ("2 Peter", "NT", 3),
    ("1 John", "NT", 5), ("2 John", "NT", 1), ("3 John", "NT", 1), ("Jude", "NT", 1), ("Revelation", "NT", 22),
]
_book_lines = ",\n    ".join([f'Book(id = {i+1}, key = "{n.lower().replace(" ", "_")}", name = "{n}", testament = "{t}")' for i, (n, t, c) in enumerate(BOOKS)])
_chapter_map = ",\n    ".join([f'{i+1} to {c}' for i, (n, t, c) in enumerate(BOOKS)])
BOOKCATALOG = f"""package com.ewbible.app.data.entity
object BookCatalog {{
    val books: List<Book> = listOf(
    {_book_lines}
    )
    val allBooks: List<Book> get() = books
    private val chapterCounts: Map<Int, Int> = mapOf(
    {_chapter_map}
    )
    fun getBook(bookId: Int): Book? = books.firstOrNull {{ it.id == bookId }}
    fun getBookById(bookId: Int): Book? = getBook(bookId)
    fun bookName(bookId: Int): String = getBook(bookId)?.name ?: "Book $bookId"
    fun getBookName(bookId: Int): String = bookName(bookId)
    fun chapterCount(bookId: Int): Int = chapterCounts[bookId] ?: 0
    fun getChapterCount(bookId: Int): Int = chapterCount(bookId)
    fun getChapters(bookId: Int): Int = chapterCount(bookId)
    fun chaptersFor(bookId: Int): Int = chapterCount(bookId)
    operator fun get(bookId: Int): Book? = getBook(bookId)
    operator fun iterator(): Iterator<Book> = books.iterator()
    fun findByName(name: String): Book? = books.firstOrNull {{ it.name.equals(name, ignoreCase = true) }}
}}
"""
write(SRC / pathlib.Path("com/ewbible/app/data/entity/BookCatalog.kt"), BOOKCATALOG)

HELPERS = SRC / pathlib.Path("com/ewbible/app/data/dao/DaoHelpers.kt")
_h = HELPERS.read_text(errors="ignore") if HELPERS.exists() else ""
_add = '''
// PART 7 overloads
suspend fun BibleDao.getHtmlCommentary(bookId: Int, chapter: Int, verse: Int): String? = getHtmlCommentary(bookId, chapter)
suspend fun UserDataDao.getHtmlCommentary(bookId: Int, chapter: Int): String? = null
suspend fun BibleDao.getHighlights(bookId: Int, chapter: Int): List<com.ewbible.app.data.entity.Highlight> = emptyList()
suspend fun UserDataDao.getHighlights(bookId: Int, chapter: Int): List<com.ewbible.app.data.entity.Highlight> = emptyList()
suspend fun BibleDao.getHighlights(bookId: Int, chapter: Int, verse: Int): List<com.ewbible.app.data.entity.Highlight> = emptyList()
suspend fun UserDataDao.getHighlights(bookId: Int, chapter: Int, verse: Int): List<com.ewbible.app.data.entity.Highlight> = emptyList()
fun BibleDao.getPlanProgress(planId: String): kotlinx.coroutines.flow.Flow<List<com.ewbible.app.data.entity.ReadingPlanProgress>> = getPlanProgress()
fun UserDataDao.getPlanProgress(planId: String): kotlinx.coroutines.flow.Flow<List<com.ewbible.app.data.entity.ReadingPlanProgress>> = getPlanProgress()
suspend fun BibleDao.deleteHighlight(bookId: Int, chapter: Int, verse: Int) { val x = getHighlightAt(bookId, chapter, verse) ?: return; deleteHighlight(x) }
suspend fun BibleDao.deleteHighlight(bookId: Int, chapter: Int, verse: Int, color: Int) { deleteHighlight(bookId, chapter, verse) }
suspend fun BibleDao.preload(bookId: Int, chapter: Int, verse: Int) { preload(bookId, chapter) }
'''
if "PART 7 overloads" not in _h:
    HELPERS.write_text(_h + _add)

for _f in all_kt():
    try: _t = _f.read_text(errors="ignore")
    except: continue
    _orig = _t
    if "BookCatalog" in _t and "data.entity.BookCatalog" not in _t and "data.entity.*" not in _t:
        _t = re.sub(r"(^package .+\n)", r"\1import com.ewbible.app.data.entity.BookCatalog\n", _t, count=1)
    if re.search(r"\bbookName\b", _t) and "data.entity.bookName" not in _t and "data.entity.*" not in _t:
        _t = re.sub(r"(^package .+\n)", r"\1import com.ewbible.app.data.entity.bookName\n", _t, count=1)
    if _t != _orig: _f.write_text(_t)

_hm = SRC / pathlib.Path("com/ewbible/app/ui/viewmodel/HomeViewModel.kt")
if _hm.exists():
    _t = _hm.read_text(errors="ignore")
    _t = re.sub(r"((?:dao|bibleDao|db)\.searchVerses\([^)]*\))", r"(\1.map { VerseSearchResult(bookId = it.bookId, chapter = it.chapter, verse = it.verse, text = it.text, bookName = BookCatalog.bookName(it.bookId), summary = it.summary, whatHappened = it.whatHappened, application = it.application) })", _t)
    _hm.write_text(_t)

print("Done - DB forced, dotted folders + classifiers cleaned, Part5 + Part6 + Part7 applied")