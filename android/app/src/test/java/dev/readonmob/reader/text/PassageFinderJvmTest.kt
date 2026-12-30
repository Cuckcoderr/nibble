package dev.readonmob.reader.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PassageFinderJvmTest {
    @Test
    fun accentedMatchesKeepTheOriginalOffsetsAndSpelling() {
        val text = "cafe\u0301 CAF\u00c9 cafe"
        assertEquals(listOf(0..4, 6..9), findMatchRanges(text, "caf\u00e9"))
        assertEquals(listOf(0..4, 6..9), findMatchRanges(text, "cafe\u0301"))
        assertEquals(listOf(0, 6), PassageFinder.parts(text, "caf\u00e9").single().hits)
    }

    @Test
    fun anAccentThatExpandsDuringNormalizationStillHasARealSourceRange() {
        assertEquals(listOf(0..0), findMatchRanges("\u0344", "\u0308"))
    }

    @Test
    fun matchesThatShareASourceCharacterHaveOneUnderline() {
        assertEquals(listOf(0..2), findMatchRanges("\u0344\u0344\u0344", "\u0301\u0308"))
    }

    private fun parts(text: String, query: String = "years") = PassageFinder.parts(text, query).map { it.text }

    @Test
    fun theApprovedPictureShowsThesePassages() {
        assertEquals(
            listOf("for years and years it seemed"),
            parts("The wonder to which he had looked forward, for years and years it seemed, was, after a night's darkness, within touch."),
        )
        assertEquals(
            listOf("had lived nearly twenty-one years in the world with very little to distress or vex her"),
            parts("Emma Woodhouse, handsome, clever, and rich, had lived nearly twenty-one years in the world with very little to distress or vex her."),
        )
        assertEquals(
            listOf("Call me Ishmael. Some years ago"),
            parts("Call me Ishmael. Some years ago—never mind how long precisely—having little or no money in my purse, I thought I would sail about."),
        )
        assertEquals(
            listOf("that the experience of three-and-twenty years had been insufficient to make his wife understand his character"),
            parts("Mr. Bennet was so odd a mixture of quick parts, reserve, and caprice, that the experience of three-and-twenty years had been insufficient to make his wife understand his character. Her mind was less difficult."),
        )
    }

    @Test
    fun matchesInOnePartMakeOneResultAndOtherPartsHaveTheirOwn() {
        val text = "After many long years of waiting by the harbour, she came home, and the years that followed were kind to her."
        val parts = PassageFinder.parts(text, "years")
        assertEquals(listOf("After many long years of waiting by the harbour", "and the years that followed were kind to her"), parts.map { it.text })
        assertEquals(listOf(listOf(text.indexOf("years")), listOf(text.lastIndexOf("years"))), parts.map { it.hits })
    }

    @Test
    fun aPartWithoutANearMarkIsCutBetweenWords() {
        val text = "word ".repeat(40) + "years " + "tail ".repeat(40)
        val only = parts(text).single()
        assertTrue(only, only.startsWith("…word ") && only.endsWith(" tail…"))
        assertTrue(only, only.length < 145)
    }

    @Test
    fun aMarkInsideANumberOrAShortNameIsNotAnEnd() {
        assertEquals(
            listOf("Mr. Hale had saved 12,000 pounds in ten years"),
            parts("It was said that, Mr. Hale had saved 12,000 pounds in ten years. Nobody asked."),
        )
    }

    @Test
    fun aQuestionKeepsItsMarkAndAQuoteThatNeverClosesGoes() {
        assertEquals(listOf("Have you really waited all these years?"), parts("“Have you really waited all these years?” asked James."))
        assertEquals(listOf("the “lost years” of his early life"), parts("He spoke of them, the “lost years” of his early life, once."))
    }

    @Test
    fun aShortPartAtTheStartTakesTheNextOne() {
        assertEquals(listOf("Years passed, and the house stood empty"), parts("Years passed, and the house stood empty. It rained."))
        assertEquals(listOf("years"), parts("years"))
        assertEquals("A full stop at the end goes from a short one too", listOf("Ten years"), parts("Ten years."))
    }

    @Test
    fun wordsThatCrossAMarkStayWhole() {
        assertEquals(listOf("Call me Ishmael. Some years ago"), parts("Call me Ishmael. Some years ago—never mind.", "ishmael. some"))
    }

    @Test
    fun everyMatchIsInExactlyOnePartAndItsTextHoldsIt() {
        val text = "Sea, sea—sea. The sea; a sea of seas, " + "sea ".repeat(60) + "(sea) “sea” 1,000 sea? Sea!"
        val parts = PassageFinder.parts(text, "sea")
        assertEquals(findMatchRanges(text, "sea").map { it.first }, parts.flatMap { it.hits })
        parts.forEach { assertEquals(it.text, it.hits.size, findMatchRanges(it.text, "sea").size) }
    }

    @Test
    fun textWithoutSpacesIsCutToo() {
        val only = parts("水".repeat(200) + "年" + "火".repeat(200), "年").single()
        assertTrue(only, "年" in only && only.length < 140)
    }
}
