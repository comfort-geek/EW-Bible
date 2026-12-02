package com.ewbible.app.data.util

data class BookInfo(
    val id: Int,
    val key: String,
    val name: String,
    val testament: String, // "OT" or "NT"
    val chapters: Int
)

object BookCatalog {

    val books = listOf(
        BookInfo(1, "genesis", "Genesis", "OT", 50),
        BookInfo(2, "exodus", "Exodus", "OT", 40),
        BookInfo(3, "leviticus", "Leviticus", "OT", 27),
        BookInfo(4, "numbers", "Numbers", "OT", 36),
        BookInfo(5, "deuteronomy", "Deuteronomy", "OT", 34),
        BookInfo(6, "joshua", "Joshua", "OT", 24),
        BookInfo(7, "judges", "Judges", "OT", 21),
        BookInfo(8, "ruth", "Ruth", "OT", 4),
        BookInfo(9, "1-samuel", "1 Samuel", "OT", 31),
        BookInfo(10, "2-samuel", "2 Samuel", "OT", 24),
        BookInfo(11, "1-kings", "1 Kings", "OT", 22),
        BookInfo(12, "2-kings", "2 Kings", "OT", 25),
        BookInfo(13, "1-chronicles", "1 Chronicles", "OT", 29),
        BookInfo(14, "2-chronicles", "2 Chronicles", "OT", 36),
        BookInfo(15, "ezra", "Ezra", "OT", 10),
        BookInfo(16, "nehemiah", "Nehemiah", "OT", 13),
        BookInfo(17, "esther", "Esther", "OT", 10),
        BookInfo(18, "job", "Job", "OT", 42),
        BookInfo(19, "psalms", "Psalms", "OT", 150),
        BookInfo(20, "proverbs", "Proverbs", "OT", 31),
        BookInfo(21, "ecclesiastes", "Ecclesiastes", "OT", 12),
        BookInfo(22, "song-of-solomon", "Song of Solomon", "OT", 8),
        BookInfo(23, "isaiah", "Isaiah", "OT", 66),
        BookInfo(24, "jeremiah", "Jeremiah", "OT", 52),
        BookInfo(25, "lamentations", "Lamentations", "OT", 5),
        BookInfo(26, "ezekiel", "Ezekiel", "OT", 48),
        BookInfo(27, "daniel", "Daniel", "OT", 12),
        BookInfo(28, "hosea", "Hosea", "OT", 14),
        BookInfo(29, "joel", "Joel", "OT", 3),
        BookInfo(30, "amos", "Amos", "OT", 9),
        BookInfo(31, "obadiah", "Obadiah", "OT", 1),
        BookInfo(32, "jonah", "Jonah", "OT", 4),
        BookInfo(33, "micah", "Micah", "OT", 7),
        BookInfo(34, "nahum", "Nahum", "OT", 3),
        BookInfo(35, "habakkuk", "Habakkuk", "OT", 3),
        BookInfo(36, "zephaniah", "Zephaniah", "OT", 3),
        BookInfo(37, "haggai", "Haggai", "OT", 2),
        BookInfo(38, "zechariah", "Zechariah", "OT", 14),
        BookInfo(39, "malachi", "Malachi", "OT", 4),
        BookInfo(40, "matthew", "Matthew", "NT", 28),
        BookInfo(41, "mark", "Mark", "NT", 16),
        BookInfo(42, "luke", "Luke", "NT", 24),
        BookInfo(43, "john", "John", "NT", 21),
        BookInfo(44, "acts", "Acts", "NT", 28),
        BookInfo(45, "romans", "Romans", "NT", 16),
        BookInfo(46, "1-corinthians", "1 Corinthians", "NT", 16),
        BookInfo(47, "2-corinthians", "2 Corinthians", "NT", 13),
        BookInfo(48, "galatians", "Galatians", "NT", 6),
        BookInfo(49, "ephesians", "Ephesians", "NT", 6),
        BookInfo(50, "philippians", "Philippians", "NT", 4),
        BookInfo(51, "colossians", "Colossians", "NT", 4),
        BookInfo(52, "1-thessalonians", "1 Thessalonians", "NT", 5),
        BookInfo(53, "2-thessalonians", "2 Thessalonians", "NT", 3),
        BookInfo(54, "1-timothy", "1 Timothy", "NT", 6),
        BookInfo(55, "2-timothy", "2 Timothy", "NT", 4),
        BookInfo(56, "titus", "Titus", "NT", 3),
        BookInfo(57, "philemon", "Philemon", "NT", 1),
        BookInfo(58, "hebrews", "Hebrews", "NT", 13),
        BookInfo(59, "james", "James", "NT", 5),
        BookInfo(60, "1-peter", "1 Peter", "NT", 5),
        BookInfo(61, "2-peter", "2 Peter", "NT", 3),
        BookInfo(62, "1-john", "1 John", "NT", 5),
        BookInfo(63, "2-john", "2 John", "NT", 1),
        BookInfo(64, "3-john", "3 John", "NT", 1),
        BookInfo(65, "jude", "Jude", "NT", 1),
        BookInfo(66, "revelation", "Revelation", "NT", 22)
    )

    // Alias for old code that used BookCatalog.all
    val all: List<BookInfo> = books

    // For old code that used names list
    val names: List<String> = books.map { it.name }

    fun get(bookId: Int): BookInfo? = books.firstOrNull { it.id == bookId }

    fun chapters(bookId: Int): Int = get(bookId)?.chapters ?: 0

    fun name(bookId: Int): String = get(bookId)?.name ?: ""

    fun key(bookId: Int): String = get(bookId)?.key ?: ""

    fun testament(bookId: Int): String = get(bookId)?.testament ?: ""

    fun isValid(bookId: Int, chapter: Int): Boolean {
        val b = get(bookId) ?: return false
        return chapter in 1..b.chapters
    }

    fun oldTestament(): List<BookInfo> = books.filter { it.testament == "OT" }

    fun newTestament(): List<BookInfo> = books.filter { it.testament == "NT" }

    fun totalBooks(): Int = 66

    // ✅ ADDED: used by AppPreferences.saveReadingPosition() / getLastReading()
    // "Genesis" -> 1, "genesis" -> 1, "1 Samuel" -> 9, "Psalm" -> 19
    fun id(name: String): Int {
        val normalized = name.trim().lowercase()
            .replace("_", " ")
            .replace("-", " ")
            .replace("  ", " ")
        // Exact name or key match first
        books.firstOrNull { it.name.lowercase() == normalized || it.key == normalized }
            ?.let { return it.id }
        // "Psalm" -> "Psalms", "Song of Songs" -> "Song of Solomon"
        if (normalized == "psalm") return 19
        if (normalized == "song of songs" || normalized == "song of solomon" || normalized == "canticles") return 22
        if (normalized == "revelations") return 66
        if (normalized == "judges") return 7
        // Prefix match as fallback, e.g. "gen" -> Genesis
        books.firstOrNull { it.name.lowercase().startsWith(normalized) }
            ?.let { return it.id }
        throw IllegalArgumentException("Unknown book name: $name")
    }

    // --- Single source for verse refs ---
    // "Matt" -> Matthew, "1 Cor" -> 1 Corinthians, etc.
    // This is the ONLY place abbreviations live now.
    val abbreviations: Map<String, String> = mapOf(
        "gen" to "Genesis", "exod" to "Exodus", "ex" to "Exodus",
        "lev" to "Leviticus", "num" to "Numbers", "deut" to "Deuteronomy",
        "josh" to "Joshua", "judg" to "Judges",
        "1 sam" to "1 Samuel", "2 sam" to "2 Samuel",
        "1 kings" to "1 Kings", "2 kings" to "2 Kings",
        "1 chr" to "1 Chronicles", "2 chr" to "2 Chronicles",
        "neh" to "Nehemiah", "esth" to "Esther", "ps" to "Psalms",
        "prov" to "Proverbs", "eccl" to "Ecclesiastes", "song" to "Song of Solomon",
        "isa" to "Isaiah", "jer" to "Jeremiah", "lam" to "Lamentations",
        "ezek" to "Ezekiel", "dan" to "Daniel", "hos" to "Hosea",
        "joel" to "Joel", "amos" to "Amos", "obad" to "Obadiah",
        "mic" to "Micah", "nah" to "Nahum", "hab" to "Habakkuk",
        "zeph" to "Zephaniah", "hag" to "Haggai", "zech" to "Zechariah",
        "mal" to "Malachi", "matt" to "Matthew", "rom" to "Romans",
        "1 cor" to "1 Corinthians", "2 cor" to "2 Corinthians",
        "gal" to "Galatians", "eph" to "Ephesians", "phil" to "Philippians",
        "col" to "Colossians", "1 thess" to "1 Thessalonians",
        "2 thess" to "2 Thessalonians", "1 tim" to "1 Timothy",
        "2 tim" to "2 Timothy", "philem" to "Philemon", "heb" to "Hebrews",
        "1 pet" to "1 Peter", "2 pet" to "2 Peter",
        "1 john" to "1 John", "2 john" to "2 John", "3 john" to "3 John",
        "rev" to "Revelation"
    )

    // Same as id() but returns null instead of throwing
    // Used by OpenEWViewModel.resolveBookId()
    fun idOrNull(name: String): Int? {
        return try {
            id(name)
        } catch (e: Exception) {
            null
        } ?: abbreviations[name.trim().lowercase()]?.let { idOrNull(it) }
    }

    // All full names + abbreviations, for the verse regex in OpenEWTab
    fun allNamesForRegex(): List<String> {
        return (books.map { it.name } + abbreviations.keys).distinct()
    }
}