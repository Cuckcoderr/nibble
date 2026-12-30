package dev.readonmob.reader.profile

import dev.readonmob.reader.data.FinishedRunRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeptFactsJvmTest {
    private val today = 20_000L
    private fun mark(id: String, book: String = "a", word: Int = 10, madeOn: Long = today - 9) = KeptMark(id, book, word, madeOn)

    @Test fun everyMarkGetsItsDay() {
        val marks = List(5) { mark("m$it") }
        val shown = (0L until 5).map { KeptFacts.passage(marks, emptyMap(), today + it)!!.id }
        assertEquals(marks.map { it.id }.toSet(), shown.toSet())
        assertEquals("The order of the records does not matter", shown[0], KeptFacts.passage(marks.reversed(), emptyMap(), today)!!.id)
    }

    @Test fun aMarkMadeTodayWaitsForTomorrow() {
        val marks = List(5) { mark("m$it") }
        val before = KeptFacts.passage(marks, emptyMap(), today)
        assertEquals(before, KeptFacts.passage(marks + mark("a new one", madeOn = today), emptyMap(), today))
        assertEquals("The first mark ever has nothing to wait for", "only", KeptFacts.passage(listOf(mark("only", madeOn = today)), emptyMap(), today)!!.id)
        assertNull(KeptFacts.passage(emptyList(), emptyMap(), today))
    }

    @Test fun aMarkAfterTheSavedPlaceIsNeverShown() {
        val marks = listOf(mark("read", word = 99), mark("ahead", word = 101), mark("other", "b", 5_000))
        repeat(9) { assert(KeptFacts.passage(marks, mapOf("a" to 100), today + it)!!.id != "ahead") }
        assertNull("The book has no saved place yet", KeptFacts.passage(listOf(mark("x")), mapOf("a" to null), today))
        assertEquals("A finished book keeps every mark", "ahead", KeptFacts.passage(listOf(marks[1]), emptyMap(), today)!!.id)
    }

    @Test fun finishedBooksCountBooksAndComeNewestFirst() {
        fun run(id: String, book: String, at: Long) = FinishedRunRow(id, book, 0, at, 0, book, null, 100)
        val books = KeptFacts.finishedBooks(ReadingRecords.classifyFinishes(listOf(run("1", "a", 5), run("2", "b", 6), run("3", "a", 7), run("4", "c", 1))))
        assertEquals(listOf("a", "b", "c"), books.map { it.bookId })
        assertEquals(2, books[0].times)
        assertEquals(7L, books[0].lastFinishedAtMillis)
    }

    @Test fun threeWordsStillToComeNewestSavedFirst() {
        val words = WordCounts.entries(List(5) { word("w$it", created = it.toLong()) })
        val ahead = Ahead("a", 1, false)
        val counts = words.associate { it.key to WordCount(1, Met.Nowhere, ahead.takeIf { _ -> it.key != "w4" }, emptyList()) }
        assertEquals(listOf("w3", "w2", "w1"), KeptFacts.stillToCome(words, counts).map { it.key })
        assertEquals(emptyList<SavedWord>(), KeptFacts.stillToCome(words, emptyMap()))
    }
}
