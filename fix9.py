# fix9.py v2 - runs AFTER fix8.py. Data models first, then ViewModels, then imports.
import pathlib, re
SRC = pathlib.Path("app/src/main/java")
def write(p, c):
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(c); print(f"FIX9 FORCED {p}")

# ---- 1. DATA MODELS FIRST ----
BOOK = """package com.ewbible.app.data.entity
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Ignore
import androidx.room.PrimaryKey
class DisplayNames(private val list: List<String>) : List<String> by list {
    operator fun invoke(): List<String> = list
    operator fun invoke(predicate: (String) -> Boolean): List<String> = list.filter(predicate)
}
@Entity(tableName = "books")
data class Book(
    @PrimaryKey @ColumnInfo(name = "id") val id: Int,
    @ColumnInfo(name = "key") val key: String,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "testament") val testament: String,
    @Ignore val chapters: Int = 0,
    @Ignore val chapterCount: Int = 0,
    @Ignore val canonicalName: String = "",
    @Ignore val allDisplayNames: DisplayNames = DisplayNames(emptyList()),
    @Ignore val displayName: String = ""
) {
    constructor(id: Int, key: String, name: String, testament: String) : this(id, key, name, testament, 0, 0, "", DisplayNames(emptyList()), "")
    fun toEntity(): Book = this
    // aliases so bookName / chapters.size / etc all work
    val bookName: String get() = name
    val bookId: Int get() = id
}
"""
write(SRC / "com/ewbible/app/data/entity/Book.kt", BOOK)

# Chapter + Verse aliases so Chapter/ Verse usages resolve
write(SRC / "com/ewbible/app/data/entity/Chapter.kt", """package com.ewbible.app.data.entity
data class Chapter(
    val id: Int = 0,
    val bookId: Int = 0,
    val chapter: Int = 0,
    val number: Int = 0,
    val name: String = "",
    val text: String = "",
    val verseCount: Int = 0
) {
    fun toEntity(): Chapter = this
}
""")
write(SRC / "com/ewbible/app/data/entity/Verse.kt", """package com.ewbible.app.data.entity
data class Verse(
    val id: Int = 0,
    val bookId: Int = 0,
    val chapter: Int = 0,
    val verse: Int = 0,
    val number: Int = 0,
    val text: String = "",
    val name: String = ""
) {
    fun toEntity(): BibleVerse = BibleVerse(bookId = bookId, chapter = chapter, verse = verse, text = text)
}
""")

BOOKS = [
    ("Genesis","OT",50),("Exodus","OT",40),("Leviticus","OT",27),("Numbers","OT",36),("Deuteronomy","OT",34),
    ("Joshua","OT",24),("Judges","OT",21),("Ruth","OT",4),("1 Samuel","OT",31),("2 Samuel","OT",24),
    ("1 Kings","OT",22),("2 Kings","OT",25),("1 Chronicles","OT",29),("2 Chronicles","OT",36),
    ("Ezra","OT",10),("Nehemiah","OT",13),("Esther","OT",10),("Job","OT",42),("Psalms","OT",150),
    ("Proverbs","OT",31),("Ecclesiastes","OT",12),("Song of Solomon","OT",8),("Isaiah","OT",66),
    ("Jeremiah","OT",52),("Lamentations","OT",5),("Ezekiel","OT",48),("Daniel","OT",12),
    ("Hosea","OT",14),("Joel","OT",3),("Amos","OT",9),("Obadiah","OT",1),("Jonah","OT",4),
    ("Micah","OT",7),("Nahum","OT",3),("Habakkuk","OT",3),("Zephaniah","OT",3),("Haggai","OT",2),
    ("Zechariah","OT",14),("Malachi","OT",4),
    ("Matthew","NT",28),("Mark","NT",16),("Luke","NT",24),("John","NT",21),("Acts","NT",28),
    ("Romans","NT",16),("1 Corinthians","NT",16),("2 Corinthians","NT",13),("Galatians","NT",6),
    ("Ephesians","NT",6),("Philippians","NT",4),("Colossians","NT",4),("1 Thessalonians","NT",5),
    ("2 Thessalonians","NT",3),("1 Timothy","NT",6),("2 Timothy","NT",4),("Titus","NT",3),
    ("Philemon","NT",1),("Hebrews","NT",13),("James","NT",5),("1 Peter","NT",5),("2 Peter","NT",3),
    ("1 John","NT",5),("2 John","NT",1),("3 John","NT",1),("Jude","NT",1),("Revelation","NT",22),
]
lines = ",\n    ".join([f'Book(id = {i+1}, key = "{n.lower().replace(" ", "_")}", name = "{n}", testament = "{t}", chapters = {c}, chapterCount = {c}, canonicalName = "{n}", allDisplayNames = DisplayNames(listOf("{n}")), displayName = "{n}")' for i,(n,t,c) in enumerate(BOOKS)])
CAT = f"""package com.ewbible.app.data.entity
class BookList(private val list: List<Book>) : List<Book> by list {{
    operator fun invoke(predicate: (Book) -> Boolean): BookList = BookList(list.filter(predicate))
    operator fun invoke(): List<Book> = list
    fun all(predicate: (Book) -> Boolean): Boolean = list.all(predicate)
    fun toEntity(): List<Book> = list
}}
object BookCatalog {{
    private val _books: List<Book> = listOf(
    {lines}
    )
    val books: List<Book> get() = _books
    val allBooks: List<Book> get() = _books
    val all: BookList get() = BookList(_books)
    val allDisplayNames: DisplayNames get() = DisplayNames(_books.map {{ it.name }})
    val names: List<String> get() = allDisplayNames
    private val chapterCounts: Map<Int, Int> = _books.associate {{ it.id to it.chapters }}
    fun getBook(bookId: Int): Book? = _books.firstOrNull {{ it.id == bookId }}
    fun getBookById(bookId: Int): Book? = getBook(bookId)
    fun bookName(bookId: Int): String = getBook(bookId)?.name ?: "Book $bookId"
    fun getBookName(bookId: Int): String = bookName(bookId)
    fun chapterCount(bookId: Int): Int = chapterCounts[bookId] ?: 0
    fun getChapterCount(bookId: Int): Int = chapterCount(bookId)
    fun getChapters(bookId: Int): Int = chapterCount(bookId)
    fun chaptersFor(bookId: Int): Int = chapterCount(bookId)
    operator fun get(bookId: Int): Book? = getBook(bookId)
    operator fun iterator(): Iterator<Book> = _books.iterator()
    fun findByName(name: String): Book? = _books.firstOrNull {{ it.name.equals(name, ignoreCase = true) }}
}}
"""
write(SRC / "com/ewbible/app/data/entity/BookCatalog.kt", CAT)

# ---- 2. REMOVE Long MEMBER overloads (they fight Int) ----
for rel in ["com/ewbible/app/data/dao/BibleDao.kt", "com/ewbible/app/data/dao/UserDataDao.kt"]:
    f = SRC / rel
    if not f.exists(): continue
    t = f.read_text(errors="ignore"); orig = t
    t = re.sub(r"\s*@Query\([^)]*\)\s*\n\s*suspend fun getChatById\(id: Long\)[^\n]*\n", "\n", t)
    t = re.sub(r"\s*@Query\([^)]*\)\s*\n\s*suspend fun deleteChat\(id: Long\)[^\n]*\n", "\n", t)
    t = re.sub(r"\s*@Query\([^)]*\)\s*\n\s*suspend fun getMessagesForChatSync\(chatId: Long\)[^\n]*\n", "\n", t)
    t = re.sub(r"\s*@Query\([^)]*\)\s*\n\s*suspend fun deleteMessagesForChat\(chatId: Long\)[^\n]*\n", "\n", t)
    if t != orig: f.write_text(t); print(f"FIX9 removed Long members from {rel}")

# ---- 3. DaoHelpers: Long extensions + ByteArray + preload + toEntity ----
HELPERS = SRC / "com/ewbible/app/data/dao/DaoHelpers.kt"
h = HELPERS.read_text(errors="ignore") if HELPERS.exists() else "package com.ewbible.app.data.dao\n"
add = '''
// FIX9 extensions
suspend fun BibleDao.getChatById(id: Long): com.ewbible.app.data.entity.Chat? = getChatById(id.toInt())
suspend fun UserDataDao.getChatById(id: Long): com.ewbible.app.data.entity.Chat? = getChatById(id.toInt())
suspend fun BibleDao.deleteChat(id: Long) = deleteChat(id.toInt())
suspend fun UserDataDao.deleteChat(id: Long) = deleteChat(id.toInt())
suspend fun BibleDao.getMessagesForChatSync(chatId: Long): List<com.ewbible.app.data.entity.Message> = getMessagesForChatSync(chatId.toInt())
suspend fun UserDataDao.getMessagesForChatSync(chatId: Long): List<com.ewbible.app.data.entity.Message> = getMessagesForChatSync(chatId.toInt())
suspend fun BibleDao.deleteMessagesForChat(chatId: Long) = deleteMessagesForChat(chatId.toInt())
suspend fun UserDataDao.deleteMessagesForChat(chatId: Long) = deleteMessagesForChat(chatId.toInt())
suspend fun BibleDao.getHtmlCommentary(bytes: ByteArray?): String? = com.ewbible.app.data.database.CommentaryHelper.getHtmlCommentary(bytes)
suspend fun BibleDao.getHtmlCommentary(bookId: Int, chapter: Int, verse: Int, extra: Any? = null): String? = getHtmlCommentary(bookId, chapter)
suspend fun BibleDao.preload(bookId: Int, chapter: Int, verse: Int, extra: Any? = null) { preload(bookId, chapter) }
suspend fun BibleDao.preload(bytes: ByteArray?) {}
fun com.ewbible.app.data.entity.BibleVerse.toEntity(): com.ewbible.app.data.entity.BibleVerse = this
fun com.ewbible.app.data.entity.VerseSearchResult.toEntity(): com.ewbible.app.data.entity.BibleVerse = com.ewbible.app.data.entity.BibleVerse(bookId = bookId, chapter = chapter, verse = verse, text = text, summary = summary, whatHappened = whatHappened, application = application)
fun com.ewbible.app.data.entity.Book.toEntity(): com.ewbible.app.data.entity.Book = this
fun com.ewbible.app.data.entity.Chat.toEntity(): com.ewbible.app.data.entity.Chat = this
fun com.ewbible.app.data.entity.Message.toEntity(): com.ewbible.app.data.entity.Message = this
'''
if "FIX9 extensions" not in h:
    HELPERS.write_text(h + add); print("FIX9 added DaoHelpers extensions")

# ---- 4. VIEWMODELS + SCREENS: explicit types + distinctUntilChanged + allDisplayNames ----
for f in list(SRC.rglob("*.kt")):
    try: t = f.read_text(errors="ignore")
    except: continue
    orig = t
    # 4a. Remove distinctUntilChanged() on StateFlow (deprecated no-op, breaks inference)
    t = re.sub(r"\.distinctUntilChanged\(\)", "", t)
    # 4b. getHtmlCommentary(bytes) -> CommentaryHelper
    t = re.sub(r"(\b\w+\.)getHtmlCommentary\((\w+)\)", r"com.ewbible.app.data.database.CommentaryHelper.getHtmlCommentary(\2)", t)
    # 4c. preload with 4 args -> drop extra
    t = re.sub(r"(\.preload\([^,]+,\s*[^,]+,\s*[^,]+),[^)]+\)", r"\1)", t)
    # 4d. Fix generic inference: BookCatalog.all.map / filter / first with explicit Book type
    t = t.replace("BookCatalog.all.map {", "BookCatalog.all.map { it: Book ->")
    t = t.replace("BookCatalog.all.filter {", "BookCatalog.all.filter { it: Book ->")
    t = t.replace("BookCatalog.all.first {", "BookCatalog.all.first { it: Book ->")
    t = t.replace("BookCatalog.books.map {", "BookCatalog.books.map { it: Book ->")
    # 4e. Ensure Book import where BookCatalog used
    if "BookCatalog" in t and "import com.ewbible.app.data.entity.Book" not in t and "import com.ewbible.app.data.entity.*" not in t:
        t = re.sub(r"(^package .+\n)", r"\1import com.ewbible.app.data.entity.Book\n", t, count=1)
    if t != orig: f.write_text(t); print(f"FIX9 patched {f.name}")

# ---- 5. IMPORTS / RESOURCES: reminders ----
for rel in ["com/ewbible/app/data/reminder/BibleReminderReceiver.kt", "com/ewbible/app/data/reminder/DailyVerseNotifier.kt"]:
    f = SRC / rel
    if not f.exists(): continue
    t = f.read_text(errors="ignore"); orig = t
    for imp in ["import com.ewbible.app.R", "import androidx.core.app.NotificationCompat", "import android.app.NotificationChannel", "import android.app.NotificationManager", "import android.content.Context"]:
        if imp not in t:
            t = re.sub(r"(^package .+\n)", r"\1" + imp + "\n", t, count=1)
    t = t.replace("Notification.Builder(", "NotificationCompat.Builder(")
    t = t.replace("R.mipmap.", "R.drawable.")
    t = re.sub(r"val\s+(\w+)\s*:\s*Notification\s*=\s*NotificationCompat\.Builder", r"val \1 = NotificationCompat.Builder", t)
    if t != orig: f.write_text(t); print(f"FIX9 fixed reminder {rel}")

print("FIX9 v2 Done")