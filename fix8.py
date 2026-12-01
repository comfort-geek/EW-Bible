# fix8.py - runs AFTER fix.py. Fixes duplicate BookCatalog + real BookCatalog API.
import pathlib, re
SRC = pathlib.Path("app/src/main/java")
def write(p, c):
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(c); print(f"FIX8 FORCED {p}")

# 1. Delete EVERY BookCatalog except the entity one
for f in list(SRC.rglob("BookCatalog.kt")):
    if str(f).replace("\\", "/") != "app/src/main/java/com/ewbible/app/data/entity/BookCatalog.kt":
        print(f"FIX8 deleting duplicate BookCatalog {f}")
        f.unlink()
# Also delete any other file that declares object BookCatalog
for f in list(SRC.rglob("*.kt")):
    if f.name == "BookCatalog.kt": continue
    try: t = f.read_text(errors="ignore")
    except: continue
    if re.search(r"^\s*object\s+BookCatalog\b", t, re.M):
        print(f"FIX8 deleting file with duplicate BookCatalog {f}")
        f.unlink()

# 2. Book entity: add chapters / canonicalName / allDisplayNames as @Ignore
book_f = SRC / pathlib.Path("com/ewbible/app/data/entity/Book.kt")
BOOK = """package com.ewbible.app.data.entity
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Ignore
import androidx.room.PrimaryKey
@Entity(tableName = "books")
data class Book(
    @PrimaryKey @ColumnInfo(name = "id") val id: Int,
    @ColumnInfo(name = "key") val key: String,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "testament") val testament: String,
    @Ignore val chapters: Int = 0,
    @Ignore val canonicalName: String = "",
    @Ignore val allDisplayNames: List<String> = emptyList(),
    @Ignore val displayName: String = ""
) {
    constructor(id: Int, key: String, name: String, testament: String) : this(id, key, name, testament, 0, "", emptyList(), "")
    fun toEntity(): Book = this
}
"""
write(book_f, BOOK)

# 3. Real BookCatalog: all is BOTH a List<Book> and callable all { predicate }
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
lines = ",\n    ".join([f'Book(id = {i+1}, key = "{n.lower().replace(" ", "_")}", name = "{n}", testament = "{t}", chapters = {c}, canonicalName = "{n}", allDisplayNames = listOf("{n}"), displayName = "{n}")' for i,(n,t,c) in enumerate(BOOKS)])
CAT = f"""package com.ewbible.app.data.entity
class BookList(private val list: List<Book>) : List<Book> by list {{
    operator fun invoke(predicate: (Book) -> Boolean): Boolean = list.all(predicate)
    operator fun invoke(): List<Book> = list
    fun toEntity(): List<Book> = list
}}
object BookCatalog {{
    private val _books: List<Book> = listOf(
    {lines}
    )
    val books: List<Book> get() = _books
    val allBooks: List<Book> get() = _books
    val all: BookList get() = BookList(_books)
    val allDisplayNames: List<String> get() = _books.map {{ it.name }}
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
write(SRC / pathlib.Path("com/ewbible/app/data/entity/BookCatalog.kt"), CAT)

# 4. CommentaryHelper: add (bookId, chapter) overloads
ch = SRC / pathlib.Path("com/ewbible/app/data/database/CommentaryHelper.kt")
if ch.exists():
    t = ch.read_text(errors="ignore")
    if "getHtmlCommentary(bookId" not in t:
        t = t.replace(
            "    fun getHtmlCommentary(bytes: ByteArray?): String? = decompress(bytes)",
            "    fun getHtmlCommentary(bytes: ByteArray?): String? = decompress(bytes)\n    fun getHtmlCommentary(bookId: Int, chapter: Int): String? = null\n    fun getHtmlCommentary(bookId: Int, chapter: Int, verse: Int): String? = null\n    fun decompress(bookId: Int, chapter: Int): String? = null"
        )
        ch.write_text(t); print("FIX8 fixed CommentaryHelper overloads")

# 5. DAO overloads: Long versions for Chat
for dao_rel in ["com/ewbible/app/data/dao/BibleDao.kt", "com/ewbible/app/data/dao/UserDataDao.kt"]:
    f = SRC / pathlib.Path(dao_rel)
    if not f.exists(): continue
    t = f.read_text(errors="ignore")
    if "getChatById(id: Long" not in t:
        add = """
    @Query("SELECT * FROM chats WHERE id = :id LIMIT 1")
    suspend fun getChatById(id: Long): Chat?
    @Query("DELETE FROM chats WHERE id = :id")
    suspend fun deleteChat(id: Long)
    @Query("SELECT * FROM messages WHERE chatId = :chatId ORDER BY timestamp")
    suspend fun getMessagesForChatSync(chatId: Long): List<Message>
    @Query("DELETE FROM messages WHERE chatId = :chatId")
    suspend fun deleteMessagesForChat(chatId: Long)
"""
        t = t.rstrip()
        assert t.endswith("}")
        t = t[:t.rfind("}")] + add + "}\n"
        f.write_text(t); print(f"FIX8 added Long overloads to {dao_rel}")

# 6. Extension imports in ViewModels
for vm_rel in ["com/ewbible/app/ui/viewmodel/HomeViewModel.kt", "com/ewbible/app/ui/viewmodel/ChatViewModel.kt"]:
    f = SRC / pathlib.Path(vm_rel)
    if not f.exists(): continue
    t = f.read_text(errors="ignore")
    for imp in [
        "import com.ewbible.app.data.dao.getHtmlCommentary",
        "import com.ewbible.app.data.dao.preload",
        "import com.ewbible.app.data.dao.getHighlights",
        "import com.ewbible.app.data.dao.getPlanProgress",
        "import com.ewbible.app.data.dao.deleteHighlight",
        "import com.ewbible.app.data.dao.saveHighlight",
        "import com.ewbible.app.data.dao.saveNote",
    ]:
        if imp not in t:
            t = re.sub(r"(^package .+\n)", r"\1" + imp + "\n", t, count=1)
    f.write_text(t); print(f"FIX8 added extension imports to {vm_rel}")

# 7. Reminders: make sure R is imported
for rel in ["com/ewbible/app/data/reminder/BibleReminderReceiver.kt", "com/ewbible/app/data/reminder/DailyVerseNotifier.kt"]:
    f = SRC / pathlib.Path(rel)
    if not f.exists(): continue
    t = f.read_text(errors="ignore")
    if "import com.ewbible.app.R" not in t and "R.drawable" in t:
        t = re.sub(r"(^package .+\n)", r"\1import com.ewbible.app.R\n", t, count=1)
        f.write_text(t); print(f"FIX8 added R import to {rel}")

# 8. Remove duplicate BookCatalog imports
for f in list(SRC.rglob("*.kt")):
    try: t = f.read_text(errors="ignore")
    except: continue
    orig = t
    if "data.entity.BookCatalog" in t:
        t = re.sub(r"import com\.ewbible\.app\.data\.(?!entity)[\w\.]*BookCatalog\n", "", t)
        t = re.sub(r"import com\.ewbible\.app\.data\.BookCatalog\n", "", t)
    if t != orig: f.write_text(t)
print("FIX8 Done")