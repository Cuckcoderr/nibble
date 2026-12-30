package dev.readonmob.reader.profile

import dev.readonmob.reader.StressTest
import dev.readonmob.reader.data.VocabularyEntity
import dev.readonmob.reader.text.TextChapter
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.rules.TemporaryFolder

class WordPlacesJvmTest {
    @get:Rule val folder = TemporaryFolder()

    private val books get() = File(folder.root, "books")
    private val cache get() = File(folder.root, "cache")
    private val places get() = WordPlaces(cache) { File(books, it) }

    /** Writes sections the way EpubIndexer does. */
    private fun book(id: String, vararg sections: List<String>) {
        var word = 0
        sections.forEachIndexed { i, paragraphs ->
            val json = paragraphs.joinToString(",", "[", "]") { text ->
                val spans = Regex("[\\p{L}\\p{N}\u2019']+").findAll(text).map { "[${it.range.first},${it.range.last + 1}]" }.toList()
                val ends = (Regex("[.!?] ").findAll(text).map { it.range.last + 1 } + text.length).joinToString(",")
                val escaped = text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
                """{"kind":"paragraph","text":"$escaped","wordStart":$word,"wordOffsets":[${spans.joinToString(",")}],"sentenceEnds":[$ends]}"""
                    .also { word += spans.size }
            }
            File(books, id).mkdirs()
            File(File(books, id), "section-$i.json").writeText(json)
        }
    }

    private fun words(vararg text: String) = WordCounts.entries(text.map { word(it) })
    private fun find(book: String, vararg text: String) = runBlocking { places.find(book, words(*text)) }

    @Test fun placesAreWordNumbersOfTheWholeBook() {
        book("a", listOf("He was vexed. \"Vex\" me not, he said.", "Nothing here."), listOf("A \\ odd \"text\":\" line\nwith vexing in vain."))
        val found = find("a", "vex", "in vain", "absent")!!
        assertArrayEquals(intArrayOf(2, 3, 15), found["vex"])
        assertArrayEquals(intArrayOf(16), found["in vain"])
        assertArrayEquals(intArrayOf(), found["absent"])
    }

    @Test fun aBookIsSearchedOnceForAWord() {
        book("a", listOf("One vex and one languid day."))
        find("a", "vex")
        File(books, "a").deleteRecursively()
        assertArrayEquals("The known word needs no text", intArrayOf(1), find("a", "vex")!!["vex"])
        assertNull("A new word does", find("a", "vex", "languid"))
        book("a", listOf("One vex and one languid day."))
        assertEquals(setOf("vex", "languid"), find("a", "vex", "languid")!!.keys)
        assertEquals("A deleted word leaves with the next search", setOf("languid", "day"), find("a", "languid", "day")!!.keys)
    }

    @Test fun anotherRuleOrACutFileMeansANewSearch() {
        book("a", listOf("One vex."))
        find("a", "vex")
        val file = File(cache, "a.txt")
        val good = file.readText()
        file.writeText(good.dropLast(3))
        assertTrue(places.saved("a", words("vex")).isEmpty())
        assertArrayEquals(intArrayOf(1), find("a", "vex")!!["vex"])
        file.writeText("0" + good)
        assertTrue(places.saved("a", words("vex")).isEmpty())
        cache.deleteRecursively()
        assertArrayEquals(intArrayOf(1), find("a", "vex")!!["vex"])
    }

    @Test fun aWordSavedLaterFromEnglishIsSearchedInItsEnglishForms() {
        book("a", listOf("One vex, then vexed."))
        val german = word("vex", language = "de")
        fun find(vararg records: VocabularyEntity) = runBlocking { places.find("a", WordCounts.entries(records.toList())) }!!.getValue("vex")
        assertArrayEquals(intArrayOf(1), find(german))
        assertArrayEquals(intArrayOf(1, 3), find(german, word("vex", created = 1)))
        assertArrayEquals("Without the English record only the word itself counts", intArrayOf(1), find(german))
    }

    @Test fun aFileFromTheOldRuleIsNotUsed() {
        book("a", listOf("One vex."))
        cache.mkdirs()
        File(cache, "a.txt").writeText("1\nvex\t9\nend\n")
        assertArrayEquals(intArrayOf(1), find("a", "vex")!!["vex"])
    }

    @Test fun aDamagedSectionIsLeftOut() {
        book("a", listOf("One vex."), listOf("Two vex."), listOf("Three vex."))
        val middle = File(File(books, "a"), "section-1.json")
        middle.writeText(middle.readText().substringBefore("\"wordOffsets\":[") + "\"wordOffsets\":[[0,3],[4,")
        val found = find("a", "vex", "absent")!!
        assertArrayEquals(intArrayOf(1, 5), found["vex"])
        assertArrayEquals(intArrayOf(), found["absent"])
        assertTrue(places.saved("a", words("vex")).isEmpty())
    }

    @Test fun aSectionThatFailsHalfWayGivesNoPlaces() {
        book("a", listOf("One vex.", "Two vex."), listOf("Three vex."))
        val first = File(File(books, "a"), "section-0.json")
        first.writeText(first.readText().replace("\"wordStart\":2", "\"wordStarx\":2"))
        assertArrayEquals(intArrayOf(5), find("a", "vex")!!["vex"])
        assertTrue(places.saved("a", words("vex")).isEmpty())
    }

    // The timeout stops a search that loops, which no coroutine can.
    @Category(StressTest::class)
    @Test(timeout = 30_000) fun aSectionCutAnywhereNeverStopsTheSearch() {
        book("a", listOf("One vex, \"vex\" \\ me.\nVex.", "Then vex again."))
        val file = File(File(books, "a"), "section-0.json")
        val whole = file.readText()
        val all = find("a", "vex")!!.getValue("vex").toSet()
        for (length in 0 until whole.length) {
            cache.deleteRecursively()
            file.writeText(whole.take(length))
            val found = find("a", "vex")!!.getValue("vex")
            assertTrue("Cut at $length", found.all { it in all })
            assertTrue("Cut at $length", places.saved("a", words("vex")).isEmpty())
        }
    }

    @Test fun aStoppedSearchLeavesNoFile() {
        book("a", listOf("One vex."), listOf("Two vex."))
        var stopped = false
        runBlocking {
            try {
                coroutineScope { cancel(); places.find("a", words("vex")) }
            } catch (_: CancellationException) {
                stopped = true
            }
        }
        assertTrue(stopped)
        assertTrue(places.saved("a", words("vex")).isEmpty())
    }

    @Test fun aSwipeHoldsTheSearchAtTheNextParagraph() {
        book("a", listOf("One vex.", "Two vex.", "Three vex."))
        var asked = 0
        val stopped = runBlocking { withTimeoutOrNull(200) { places.find("a", words("vex")) { if (++asked == 3) awaitCancellation() } } }
        assertNull("The search stood still inside the section", stopped)
        assertEquals(3, asked)
    }

    @Test fun theSentenceIsWholeOrACutBetweenCommas() {
        val long = "I know that had I been a sanguine, brilliant, careless, exacting, handsome, romping child\u2014though equally dependent and friendless\u2014Mrs. Reed would have endured my presence more complacently."
        book("a", listOf("Short one. His sanguine temper operated very differently on her. The end."), listOf(long))
        val chapters = listOf(TextChapter(0, null, 0, 12, "section-0.json"), TextChapter(1, null, 12, 40, "section-1.json"))
        fun sentence(word: Int): String {
            val found = places.sentence(WordPlace("a", word), chapters)!!
            assertEquals("sanguine", found.text.substring(found.start, found.end))
            return found.text
        }
        assertEquals("His sanguine temper operated very differently on her.", sentence(3))
        assertEquals("I know that had I been a sanguine, brilliant, careless, exacting, handsome, romping child", sentence(12 + 7))
    }

    @Test fun aLongSentenceWithoutCommasIsCutAtSpaces() {
        val text = (1..30).joinToString(" ") { "before" } + " sanguine " + (1..30).joinToString(" ") { "after" } + "."
        book("a", listOf(text))
        val cut = places.sentence(WordPlace("a", 30), listOf(TextChapter(0, null, 0, 61, "section-0.json")))!!
        assertEquals("sanguine", cut.text.substring(cut.start, cut.end))
        assertTrue(cut.text, cut.text.length <= 114 && cut.text.startsWith("\u2026before") && cut.text.endsWith("after\u2026"))
    }
}
