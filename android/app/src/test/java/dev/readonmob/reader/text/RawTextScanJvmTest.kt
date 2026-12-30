package dev.readonmob.reader.text

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RawTextScanJvmTest {
    @get:Rule val folder = TemporaryFolder()

    private val prefix = """[{"kind":"paragraph","text":""" + '"'

    private fun holds(text: String, query: String): Boolean {
        val file = File(folder.root, "section-0.json").apply { writeText("""$prefix$text","wordStart":0}]""") }
        return checkNotNull(RawTextScan.of(query)).mayHold(file)
    }

    @Test
    fun findsWordsInAnyLetterCase() {
        assertEquals(true, holds("James has waited YEARS for one day.", " years "))
        assertEquals(true, holds("James has waited years for one day.", "YEARS FOR"))
        assertEquals(false, holds("James has waited years for one day.", "harbour"))
    }

    @Test
    fun neverMissesALetterThatOnlyLooksLikeAnother() {
        assertEquals(true, holds("a \u212Ai\u017F\u017F", "kiss"))
        assertEquals(true, holds("D\u0130\u0131", "ii"))
        assertEquals(true, holds("wi\u017Fdom", "wisdom"))
        assertEquals(false, holds("a hug", "kiss"))
    }

    @Test
    fun aNuktaWrittenSeparatelyCanFindTheSingleCharacterInTheBook() {
        val scan = RawTextScan.of("\u0915\u093c") ?: return
        assertEquals(true, scan.mayHold(folder.newFile().apply { writeText("\u0958") }))
    }

    @Test
    fun aComposedKoreanSyllableDoesNotExcludeItsSeparateLetters() {
        val scan = RawTextScan.of("\uac00") ?: return
        assertEquals(true, scan.mayHold(folder.newFile().apply { writeText("\u1100\u1161") }))
    }

    @Test
    fun usesTheLettersThatStayTheSameInEveryCase() {
        assertEquals(true, holds("CAF\u00c9", "cafe\u0301"))
        assertEquals(true, holds("the CAFÉ on the corner", "café on"))
        assertEquals(true, holds("यह एक किताब है", "किताब"))
        assertEquals(false, holds("यह एक घर है", "किताब"))
        assertNull(RawTextScan.of("ÉÀ"))
        assertNull(RawTextScan.of("\"\\\""))
    }

    @Test(timeout = 30_000)
    fun endsForWordsLongerThanItsBuffer() {
        assertEquals(true, holds("a".repeat(70_000), "a".repeat(70_000)))
        assertEquals(false, holds("x".repeat(70_000), "a".repeat(70_000)))
    }

    @Test
    fun findsWordsAcrossTheEdgeOfTwoReads() {
        val query = "lighthouse"
        val edge = 64 * 1024 - prefix.length
        // Put the read boundary at each split of the word, including both ends.
        for (split in 0..query.length) {
            assertEquals("split $split", true, holds("x".repeat(edge - split) + query, query))
        }
        assertEquals(false, holds("x".repeat(200_000), "lighthouse"))
    }
}
