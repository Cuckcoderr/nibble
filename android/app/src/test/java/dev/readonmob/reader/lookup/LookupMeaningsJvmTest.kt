package dev.readonmob.reader.lookup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LookupMeaningsJvmTest {
    private fun entry(vararg senses: DictionarySense, headword: String = "convey", origin: String? = null, label: String? = null) = DictionaryLookupResult(
        headword = headword, language = "en", languageName = "English", pronunciation = "/kənˈveɪ/", meanings = emptyList(),
        partOfSpeech = "verb", etymology = origin, matchLabel = label, senses = senses.toList(),
    )

    @Test
    fun oldMeaningsStandApartAndDatedOnesStay() {
        val answer = lookupAnswer(
            listOf(entry(DictionarySense(1, "To move."), DictionarySense(2, "To take.", listOf("dated")), DictionarySense(3, "To steal.", listOf("obsolete")), DictionarySense(4, "To manage.", listOf("Archaic")))),
            "book", 10,
        )
        assertEquals(listOf("To move.", "To take."), answer.groups.single().meanings.map { it.text })
        assertEquals("Dated", answer.groups.single().meanings[1].usage)
        assertEquals(listOf("To steal.", "To manage."), answer.older.map { it.text })
        assertEquals("To steal.", answer.find("0:3")?.text)
    }

    @Test
    fun aWordWithOnlyOldMeaningsShowsThem() {
        val answer = lookupAnswer(listOf(entry(DictionarySense(1, "To steal.", listOf("obsolete")))), null, null)
        assertEquals(listOf("To steal."), answer.groups.single().meanings.map { it.text })
        assertTrue(answer.older.isEmpty())
    }

    @Test
    fun theSavedMeaningKeepsItsKindAndPlace() {
        val meaning = lookupAnswer(listOf(entry(DictionarySense(1, "To move."))), "book", 10).groups.single().meanings.single()
        assertEquals("verb · To move.", meaning.definition)
        assertEquals("book", meaning.key.bookId)
        assertEquals(10, meaning.key.startWord)
        assertNull(meaning.usage)
    }

    @Test
    fun theOriginAlsoSaysWhichFormStandsInTheBook() {
        val answer = lookupAnswer(listOf(entry(DictionarySense(1, "To move."), origin = "From Latin.", label = "past participle of convey")), null, null)
        assertEquals(listOf("past participle of convey", "From Latin."), answer.origins)
    }

    @Test
    fun aDictionaryWithPlainMeaningsStillWorks() {
        val answer = lookupAnswer(listOf(DictionaryLookupResult("lamp", "en", "English", null, listOf("A light.", "A torch."))), null, null)
        assertEquals(listOf("0:1", "0:2"), answer.groups.single().meanings.map { it.id })
        assertNull(answer.groups.single().kind)
    }
}
