package dev.readonmob.reader.profile

import dev.readonmob.reader.CoverLook
import dev.readonmob.reader.data.FinishedRunRow
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.VocabularyEntity
import dev.readonmob.reader.library.BookShape
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FinishedBookFactsJvmTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(text: String) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()
    private fun day(text: String) = LocalDate.parse(text).toEpochDay()
    private fun finish(id: String, book: String, from: String, to: String, millis: Long) =
        ClassifiedFinish(FinishedRunRow(id, book, at(from), at(to), millis, book, null, 100), true)

    @Test fun theNewestReadingGivesTheDatesAndTheTime() {
        val finishes = listOf(finish("1", "a", "2024-01-02T10:00", "2024-02-03T10:00", 5), finish("2", "a", "2026-05-05T10:00", "2026-06-22T00:10", 9), finish("3", "b", "2026-07-01T10:00", "2026-07-02T10:00", 7))
        assertEquals(LastReading(day("2026-05-05"), day("2026-06-22"), 9, 2), FinishedBookFacts.lastReading(finishes, "a", zone))
    }

    @Test fun aReadingOfOneDayShowsOneDate() =
        assertEquals(LastReading(null, day("2026-05-05"), 9, 1), FinishedBookFacts.lastReading(listOf(finish("1", "a", "2026-05-05T00:10", "2026-05-05T23:50", 9)), "a", zone))

    @Test fun anOldReadingWithoutTimeHasNoTime() =
        assertNull(FinishedBookFacts.lastReading(listOf(finish("1", "a", "2020-05-05T10:00", "2020-05-06T10:00", 0)), "a", zone)?.millis)

    @Test fun aBookThatWasNeverFinishedHasNoReading() = assertNull(FinishedBookFacts.lastReading(emptyList(), "a", zone))

    @Test fun aFinishedBookKeepsItsColorsWhileItIsReadAgain() {
        assertEquals(CoverLook(90_000, 1f), finishedLook(CoverLook(90_000, 0f), 80_000))
        assertEquals(CoverLook(90_000, 1f), finishedLook(CoverLook(90_000, 0.4f), 80_000))
        assertEquals("A book that is not in Library", CoverLook(80_000, 1f), finishedLook(null, 80_000))
    }

    @Test fun rowsOfThreeAndFourTakeTurnsAndFillTheRoom() {
        val rows = FinishedBookFacts.shelves(List(8) { BookShape(40_000 + it * 30_000) }, 325f)
        assertEquals(listOf(0..2, 3..6, 7..7), rows.map { it.indices })
        rows.take(2).forEach { row -> assertEquals(325f, row.books.map { it.span }.sum() + FinishedBookFacts.GAP * (row.books.size - 1), 0.1f) }
        assertTrue("one book does not fill its row", rows[2].books[0].span < 130f)
    }

    @Test fun wordsOfABookStandInItsOrderWithOnlyItsMeanings() {
        fun word(id: String, word: String, book: String?, at: Int?, meaning: String = "m") = VocabularyEntity(id, word, "en", null, meaning, book, at, 1)
        val saved = listOf(word("1", "ardent", "a", 90), word("2", "vex", "a", 10), word("3", "Vex", "b", 5, "other"), word("4", "languid", "a", null), word("5", "convey", null, null))
        val words = FinishedBookFacts.words(saved, "a")
        assertEquals(listOf("vex", "ardent", "languid"), words.map { it.spelling })
        assertEquals(listOf("m"), words[0].records.map { it.definition })
    }

    @Test fun aMarkWithoutACategoryKeepsItsOwnColor() {
        assertEquals(HighlightMarker.ROSE, FinishedBookFacts.color("rose", "mint", marked = true))
        assertEquals(HighlightMarker.STONE, FinishedBookFacts.color("unknown", null, marked = true))
        assertEquals(HighlightMarker.SAGE, FinishedBookFacts.color(null, "mint", marked = false))
        assertEquals(HighlightMarker.HONEY, FinishedBookFacts.color(null, null, marked = false))
    }
}
