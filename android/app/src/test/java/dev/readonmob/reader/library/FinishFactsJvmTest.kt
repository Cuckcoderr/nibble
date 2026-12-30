package dev.readonmob.reader.library

import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.ReadingRunEntity
import dev.readonmob.reader.data.VocabularyEntity
import dev.readonmob.reader.text.TextChapter
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FinishFactsJvmTest {
    private fun at(year: Int, month: Int, day: Int) = LocalDate.of(year, month, day).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private val start = at(2026, 3, 1)
    private val end = at(2026, 3, 8)
    private val hour = 3_600_000L

    private fun run(id: String, book: String, from: Long, to: Long?, active: Long = 0) = ReadingRunEntity(id, book, from, to, null, active)
    private fun mark(id: String, word: Int, made: Long = start + 1, whole: String = id) =
        HighlightEntity(id, whole, "a", word, word + 3, 0, 0, 0, 0, 0, 9, "sky", null, made, made)

    private val chapters = listOf(TextChapter(0, "One", 0, 100, "0"), TextChapter(1, "Two", 100, 100, "1"))

    private fun facts(runs: List<ReadingRunEntity>, credited: Int = 48_000, records: BookRecords = BookRecords()) =
        FinishFacts.of("a", runs, credited, records, chapters, ZoneOffset.UTC)

    @Test
    fun tellsTheDaysTheTimeAndThePace() {
        val facts = facts(listOf(run("r", "a", start, end, 4 * hour)))!!
        assertEquals(8L, facts.days)
        assertEquals(4 * hour, facts.millis)
        assertEquals(200, facts.wordsPerMinute)
        assertEquals(1, facts.time)
        assertEquals(1, facts.booksThisYear)
    }

    @Test
    fun aBookThatIsNotFinishedHasNoPage() {
        assertNull(facts(listOf(run("r", "a", start, null))))
        assertNull(facts(listOf(run("r", "b", start, end))))
    }

    @Test
    fun leavesOutAPaceNobodyReadsAt() {
        assertNull(facts(listOf(run("r", "a", start, end, 30_000)))!!.wordsPerMinute)
        assertNull(facts(listOf(run("r", "a", start, end, 60_000)))!!.wordsPerMinute)
        assertNull(facts(listOf(run("r", "a", start, end, 4 * hour)), credited = 0)!!.wordsPerMinute)
    }

    @Test
    fun countsOnlyWhatBelongsToThisReading() {
        val runs = listOf(run("old", "a", at(2025, 1, 1), at(2025, 2, 1)), run("r", "a", start, end), run("b", "b", start, end), run("b2", "b", start, end + 1))
        val records = BookRecords(
            notes = listOf(NoteEntity("n", "a", 1, 2, null, "words", start + 1, 1), NoteEntity("empty", "a", 1, 2, null, " ", start + 1, 1), NoteEntity("before", "a", 1, 2, null, "x", start - 1, 1)),
            highlights = listOf(mark("1", 5), mark("2", 9, whole = "1"), mark("before", 20, made = start - 1)),
            words = listOf(VocabularyEntity("w", "wuther", "en", null, "", "a", 1, start + 1), VocabularyEntity("later", "x", "en", null, "", "a", 1, end + 1)),
            journal = listOf(JournalEntryEntity("e", "s", null, "a", 1, null, "", 0, end, end)),
        )
        val facts = facts(runs, records = records)!!
        assertEquals("A mark in two colors is one mark", 1, facts.marks)
        assertEquals(1, facts.notes)
        assertEquals(1, facts.words)
        assertEquals(1, facts.journalPages)
        assertEquals(2, facts.time)
        assertEquals("Each book counts once, and only this year", 2, facts.booksThisYear)
    }

    @Test
    fun namesTheChapterWithTheMostMarksOnlyWhenItIsClear() {
        fun most(vararg words: Int) = facts(listOf(run("r", "a", start, end)), records = BookRecords(highlights = words.map { mark("$it", it) }))!!.mostMarked
        assertEquals(MarkedChapter(2, "Two"), most(1, 110, 120, 130))
        assertNull("Two marks say little", most(110, 120))
        assertNull("A tie", most(1, 2, 3, 110, 120, 130))
    }

    @Test
    fun aClockThatWentBackStillGivesOneDay() {
        assertEquals(1L, facts(listOf(run("r", "a", end, start)))!!.days)
    }
}
