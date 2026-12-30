package dev.readonmob.reader.notes

import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.formatJournalCoverTitle
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JournalBookRowsTest {
    @Test
    fun fiveApprovedBooksFitInsideRowWidthWithEvenGaps() {
        val books = listOf(
            JournalBookCard("1", "Days", "navy", totalEntries = 42, sizeWeight = 1.0f, thicknessWords = 120_000),
            JournalBookCard("2", "For Maya", "chestnut", totalEntries = 12, sizeWeight = 0.60f, thicknessWords = 34_000),
            JournalBookCard("3", "Lines I keep", "sand", totalEntries = 21, sizeWeight = 0.78f, thicknessWords = 60_000),
            JournalBookCard("4", "Why I read", "forest", totalEntries = 9, sizeWeight = 0.62f, thicknessWords = 26_000),
            JournalBookCard("5", "Trips", "oxblood", totalEntries = 5, sizeWeight = 0.50f, thicknessWords = 16_000),
        )
        val rows = JournalBookRows.layout(books, screenWidth = 390f)
        assertEquals(2, rows.size)
        assertEquals(0..1, rows[0].indices)
        assertEquals(2..4, rows[1].indices)
        val row0Width = rows[0].fits.sumOf { it.span.toDouble() } + JournalBookRows.GAP
        val row1Width = rows[1].fits.sumOf { it.span.toDouble() } + 2 * JournalBookRows.GAP
        assertEquals(330.0, row0Width, 0.5)
        assertEquals(330.0, row1Width, 0.5)
        assertTrue("First book leads larger than second", rows[0].fits[0].width > rows[0].fits[1].width)
    }

    @Test
    fun singleBookCapsWidthAndDoesNotExplode() {
        val rows = JournalBookRows.layout(listOf(JournalBookCard("1", "Days")), screenWidth = 600f)
        assertEquals(1, rows.size)
        assertTrue(rows[0].fits[0].width <= JournalBookRows.MAX_SINGLE_WIDTH + 0.1f)
    }

    @Test
    fun emptyAndLargeShelfLayoutCleanly() {
        assertTrue(JournalBookRows.layout(emptyList(), 390f).isEmpty())
        val many = (1..100).map { i -> JournalBookCard("s$i", "Book $i", totalEntries = i) }
        val rows = JournalBookRows.layout(many, 360f)
        assertEquals(100, rows.sumOf { it.fits.size })
        rows.forEach { row ->
            val total = row.fits.sumOf { it.span.toDouble() } + JournalBookRows.GAP * (row.fits.size - 1)
            assertTrue("Row fits in 360 dp phone (was $total)", total <= 300.5)
        }
    }

    @Test
    fun paleClothGetsDarkFoilAndDarkClothGetsGoldFoil() {
        val sand = JournalBookAppearance.coverFace("sand")
        val navy = JournalBookAppearance.coverFace("navy")
        assertEquals(ReaderTokens.JournalCloth.DARK_INK, sand.inkArgb)
        assertEquals(ReaderTokens.JournalCloth.GOLD_INK, navy.inkArgb)
    }

    @Test
    fun entryHeadlineAndDateFormattingMatchApprovedWords() {
        val entry = JournalEntryCard(
            id = "e1",
            sectionId = "s1",
            reflection = "Walked home the long way\nSecond line of thought",
            createdAtMillis = LocalDate.of(2026, 12, 19).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        assertEquals("Walked home the long way", entry.headline)
        assertEquals("19 December 2026", JournalDates.coverDate(entry.createdAtMillis, short = false, zone = ZoneOffset.UTC))
        assertEquals("19 Dec 2026", JournalDates.coverDate(entry.createdAtMillis, short = true, zone = ZoneOffset.UTC))
        assertEquals("19 December", JournalDates.entryListDate(entry.createdAtMillis, nowYear = 2026, zone = ZoneOffset.UTC))
        assertEquals("19 December 2026", JournalDates.entryListDate(entry.createdAtMillis, nowYear = 2027, zone = ZoneOffset.UTC))
        val writeMillis = LocalDate.of(2026, 12, 22).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        assertEquals("Tuesday 22 December", JournalDates.writeHeaderDate(writeMillis, nowYear = 2026, zone = ZoneOffset.UTC))
    }

    @Test
    fun wordCountsFromSeedProduceApprovedShelfProportions() {
        val books = listOf(
            JournalBookCard("1", "Days", totalEntries = 42, totalWords = 6000),
            JournalBookCard("2", "For Maya", totalEntries = 9, totalWords = 1425),
            JournalBookCard("3", "Lines I keep", totalEntries = 24, totalWords = 3093),
            JournalBookCard("4", "Why I read", totalEntries = 11, totalWords = 1579),
            JournalBookCard("5", "Trips", totalEntries = 5, totalWords = 773),
        )
        val rows = JournalBookRows.layout(books, screenWidth = 390f)
        assertEquals(2, rows.size)
        // Row 0 ratio: 0.60 / 1.00 = 0.60
        assertEquals(0.60, rows[0].fits[1].width.toDouble() / rows[0].fits[0].width.toDouble(), 0.01)
        // Row 1 ratios: 0.62 / 0.78 = 0.795, 0.50 / 0.78 = 0.641
        assertEquals(0.62 / 0.78, rows[1].fits[1].width.toDouble() / rows[1].fits[0].width.toDouble(), 0.01)
        assertEquals(0.50 / 0.78, rows[1].fits[2].width.toDouble() / rows[1].fits[0].width.toDouble(), 0.01)
    }

    @Test
    fun shortMultiWordCoverTitlesBreakIntoBalancedTwoLines() {
        assertEquals("Days", formatJournalCoverTitle("Days"))
        assertEquals("For Maya", formatJournalCoverTitle("For Maya"))
        assertEquals("Lines\nI keep", formatJournalCoverTitle("Lines I keep"))
        assertEquals("Why\nI read", formatJournalCoverTitle("Why I read"))
        assertEquals("Notes\non travel", formatJournalCoverTitle("Notes on travel"))
        assertEquals("A to Z", formatJournalCoverTitle("A to Z"))
        val longTitle = "Notes on Long Winter Walks Along the Northern Coastline"
        assertEquals(longTitle, formatJournalCoverTitle(longTitle))
    }
}
