package dev.readonmob.reader.profile

import org.junit.Assert.assertEquals
import org.junit.Test

class WordWallJvmTest {
    @Test fun aLineTakesWordsWhileTheyFit() {
        assertEquals(emptyList<IntRange>(), WordWall.lines(emptyList(), 100f))
        assertEquals(listOf(0..1, 2..2, 3..3), WordWall.lines(listOf(40f, 48f, 90f, 200f), 100f))
        assertEquals("A gap that does not fit starts a line", listOf(0..0, 1..1), WordWall.lines(listOf(50f, 40f), 100f))
    }

    @Test fun baselinesStandWhereThePictureHasThem() {
        // approbation 40.1, "ardent convey" 44.8 and countenance 48.
        val sizes = listOf(26, 52, 85).map(WordCounts::size)
        var top = 120f
        val baselines = sizes.map { size -> (top + WordWall.above(62f, size)).also { top = it + WordWall.below(62f) } }
        listOf(168.3f, 242f, 317.5f).zip(baselines).forEach { (drawn, here) -> assertEquals(drawn, here, 1.5f) }
    }

    @Test fun largeWordsTakeTheFinerCut() {
        assertEquals("sagacity 23, reticule 27.6 and approbation 40.1", listOf(false, true, true), listOf(2, 4, 26).map { WordWall.large(WordCounts.size(it)) })
    }
}
