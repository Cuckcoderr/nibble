package dev.readonmob.reader.notes

import dev.readonmob.reader.text.findMatchRanges
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchHighlightingJvmTest {

    @Test
    fun findsCaseInsensitiveMultipleMatchesWithoutRegexIssues() {
        val ranges = findMatchRanges(
            text = "A Lantern glowed beside another lantern in the harbor.",
            rawQuery = "  lantern ",
        )
        assertEquals(listOf(2..8, 32..38), ranges)
    }

    @Test
    fun treatsRegexMetacharactersAsPlainText() {
        val ranges = findMatchRanges(
            text = "See note [1] (draft+2)? for details.",
            rawQuery = "[1] (draft+2)?",
        )
        assertEquals(listOf(9..22), ranges)
    }

    @Test
    fun returnsEmptyListForBlankQueryOrNoMatches() {
        assertTrue(findMatchRanges("Harbor lantern", "   ").isEmpty())
        assertTrue(findMatchRanges("Harbor lantern", "mountain").isEmpty())
        assertTrue(findMatchRanges("", "lantern").isEmpty())
    }
}
