package com.ewbible.app.data.readingplan

import com.ewbible.app.data.database.BookCatalog

data class PlanDay(
    val day: Int,
    val title: String, // e.g. "Genesis 1-3"
    val bookId: Int,
    val chapter: Int, // first chapter to open
)

data class ReadingPlan(
    val id: String,
    val title: String,
    val subtitle: String,
    val totalDays: Int,
    val days: List<PlanDay>
)

fun getAllPlans(): List<ReadingPlan> {
    return listOf(
        buildPlan(
            id = "bible_1yr",
            title = "Bible in 1 Year",
            subtitle = "365 days • ~3 chapters a day",
            totalDays = 365
        ),
        buildPlan(
            id = "bible_6mo",
            title = "Bible in 6 Months",
            subtitle = "182 days • ~6 chapters a day",
            totalDays = 182
        )
    )
}

private fun buildPlan(id: String, title: String, subtitle: String, totalDays: Int): ReadingPlan {
    // All chapters in order: Genesis 1 ... Revelation 22 = 1189 chapters
    val allChapters = mutableListOf<Pair<Int, Int>>()
    for (book in BookCatalog.all) {
        for (ch in 1..book.chapters) {
            allChapters.add(book.id to ch)
        }
    }

    // Distribute evenly: e.g. 1189 / 365 = 3 rem 94
    // -> first 94 days get 4 chapters, rest get 3
    val base = allChapters.size / totalDays
    val extra = allChapters.size % totalDays

    val days = mutableListOf<PlanDay>()
    var index = 0
    for (dayNum in 1..totalDays) {
        val count = base + if (dayNum <= extra) 1 else 0
        val chunk = allChapters.subList(index, minOf(index + count, allChapters.size))
        if (chunk.isEmpty()) break
        val first = chunk.first()
        val last = chunk.last()
        val titleText = if (first.first == last.first) {
            if (first.second == last.second) "${BookCatalog.name(first.first)} ${first.second}"
            else "${BookCatalog.name(first.first)} ${first.second}-${last.second}"
        } else {
            "${BookCatalog.name(first.first)} ${first.second} - ${BookCatalog.name(last.first)} ${last.second}"
        }
        days.add(PlanDay(dayNum, titleText, first.first, first.second))
        index += count
    }
    return ReadingPlan(id, title, subtitle, days.size, days)
}
