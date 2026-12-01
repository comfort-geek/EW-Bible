# fix.py - FULL FINAL
# Fixes:
# 1. Nested paths only: com/ewbible/app/... never com.ewbible.app...
# 2. Deletes dotted folders + old *Entity duplicates
# 3. Deletes classifier files (database.kt / entity.kt / dao.kt) that caused
#    "Package conflicts with classifier" - Part 2 used to create them from star imports
# 4. Part 2 now only creates Capitalised classes, counts typealias as existing, skips old Entity names
# 5. Forces DB to match REAL ewbible.db, expanded DAOs, AppDatabase.getInstance() + delegates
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
    # 0a. Dotted folders: one folder literally named "com.ewbible.app..."
    for p in list(java_dir.rglob("*")):
        if p.is_dir() and "com.ewbible" in p.name:
            print(f"DELETING dotted folder {p}")
            shutil.rmtree(p, ignore_errors=True)
    # 0b. Classifier files: class database/entity/dao in package com.ewbible.app.data
    # These cause "Package conflicts with classifier" - delete them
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
    # 0c. Any .kt file whose class name is lowercase = package, not class
    for f in list(java_dir.rglob("*.kt")):
        if f.stem.islower():
            print(f"DELETING lowercase classifier {f}")
            try: f.unlink()
            except: pass
    # 0d. Old duplicate Entity files in data/database/
    OLD_NAMES = ["BibleEntity", "BookEntity", "ChatEntity", "MessageEntity", "NoteEntity", "HighlightEntity", "ReadingPlanProgressEntity", "CommentaryEntity", "VerseSearchResult", "CommentaryHelper"]
    for f in list(java_dir.rglob("*.kt")):
        if f.stem in OLD_NAMES and "data/database" in str(f).replace("\\", "/"):
            print(f"DELETING old duplicate {f}")
            try: f.unlink()
            except: pass
    # 0e. Broken getAllPlans.kt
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
    @ColumnInfo(name = "completedAt") val completedAt: Long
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
import androidx.room.Query
import com.ewbible.app.data.entity.BibleVerse
import com.ewbible.app.data.entity.Book
import com.ewbible.app.data.entity.ChapterCount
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
    // Delegates so db.xxx works for callers that use AppDatabase directly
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

# FIXED PATH: split fqcn into nested folders, NEVER use "/ rel"
for fqcn, content in DB_FILES.items():
    parts = fqcn.split(".")
    path = SRC / pathlib.Path(*parts[:-1]) / f"{parts[-1]}.kt"
    write(path, content)

# Delete any WRONG duplicate DB files in other paths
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

# ---------- PART 2: FIXED - create missing class ----------
# - Only Capitalised names: never creates database/entity/dao from star imports
# - typealias counts as existing: never recreates BibleEntity etc.
# - Old Entity names skipped: Aliases.kt covers them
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
OLD_ENTITY_NAMES = {"BibleEntity", "BookEntity", "ChatEntity", "MessageEntity", "NoteEntity", "HighlightEntity", "ReadingPlanProgressEntity", "CommentaryEntity", "VerseSearchResult", "CommentaryHelper", "BookCatalog"}
for cls, pkg in needed.items():
    if cls in DB_CLASS_NAMES:
        continue
    if cls in OLD_ENTITY_NAMES:
        continue
    if cls.lower() in PACKAGE_NAMES:
        continue
    if not cls[0].isupper():
        continue
    path = SRC / pathlib.Path(*pkg.split(".")) / f"{cls}.kt"
    if path.exists():
        continue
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

# ---------- PART 4: FINAL SWEEP - delete any classifier that slipped back in ----------
for f in list(SRC.rglob("*.kt")):
    if f.stem.islower():
        print(f"FINAL SWEEP deleting lowercase classifier {f}")
        try: f.unlink()
        except: pass

print("Done - DB forced to real ewbible.db, dotted folders + classifiers cleaned")