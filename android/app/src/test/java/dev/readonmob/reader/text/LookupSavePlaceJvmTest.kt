package dev.readonmob.reader.text

import dev.readonmob.reader.data.BookName
import dev.readonmob.reader.data.VocabularyEntity
import dev.readonmob.reader.lookup.savedAlsoAt
import dev.readonmob.reader.profile.SavedWord
import dev.readonmob.reader.profile.VocabularySaveKey
import dev.readonmob.reader.profile.openWordBook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LookupSavePlaceJvmTest {
    @Test
    fun aTypedWordIsSavedWhereItStandsInThePassageOrWithoutAPlace() {
        val slide = TextSlide(
            listOf(paragraph("She went home.", block = 0, firstWord = 40), paragraph("Two bags, one bag.", block = 1, firstWord = 43)),
            startWord = 40,
            endWordExclusive = 47,
        )

        assertEquals(41, placeInPassage(slide, "went"))
        assertEquals(44, placeInPassage(slide, "Bag"))
        assertNull(placeInPassage(slide, "lantern"))
        assertNull(placeInPassage(slide, " "))
    }

    @Test
    fun aWordSavedAtTheEarlierPlaceStillCountsAsSaved() {
        fun key(place: Int?) = VocabularySaveKey.of("bag", "en", "noun · A sack.", "book", place)

        val known = savedAlsoAt(setOf(key(40)), "book", earlier = 40, place = 44)

        assertTrue(key(44) in known)
        assertEquals(setOf(key(12)), savedAlsoAt(setOf(key(12)), "book", earlier = 40, place = null))
    }

    @Test
    fun anOpenWordWithoutASentenceShowsTheBookItWasSavedFrom() {
        val book = BookName("book", "Invented", "Nobody", 5000)
        val record = VocabularyEntity(
            id = "1", word = "lantern", language = "en", pronunciation = null, definition = "A light.",
            bookId = "book", startWord = null, createdAtMillis = 1L,
        )
        val word = SavedWord("lantern", "lantern", english = true, records = listOf(record))

        assertEquals(book, openWordBook(null, word, mapOf("book" to book)))
        assertNull(openWordBook(null, word, emptyMap()))
    }

    /** A paragraph whose words are numbered from [firstWord], as the book's index numbers them. */
    private fun paragraph(text: String, block: Int, firstWord: Int): TextParagraph {
        val words = Regex("\\S+").findAll(text).mapIndexed { i, match ->
            SourceWordSpan(firstWord + i, match.range.first, match.range.last + 1)
        }.toList()
        return TextParagraph(text, source = TextParagraphSource(0, block, 0, text.length, words))
    }
}
