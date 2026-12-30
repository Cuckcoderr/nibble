package dev.readonmob.reader.lookup

import dev.readonmob.reader.data.VocabularyEntity
import dev.readonmob.reader.profile.VocabularySaveKey
import dev.readonmob.reader.profile.hasDuplicateVocabulary
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DefineQueryAndVocabularyJvmTest {
    @Test
    fun definesShortWordsAndPhrasesInSearchWithoutTriggeringOnLongQueries() {
        assertTrue(isDefineEligibleQuery("lantern"))
        assertTrue(isDefineEligibleQuery("well-being"))
        assertTrue(isDefineEligibleQuery("in spite of"))
        assertFalse(isDefineEligibleQuery(""))
        assertFalse(isDefineEligibleQuery("   "))
        assertFalse(isDefineEligibleQuery("12345"))
        assertFalse(isDefineEligibleQuery("this query has far too many words for a single dictionary entry"))
    }

    @Test
    fun vocabularySaveKeyDeduplicatesSameSenseAndSourceWhilePermittingDifferentSensesOrPassages() {
        val existing = listOf(
            VocabularyEntity(
                id = "v1",
                word = "bank",
                language = "en",
                pronunciation = "/ˈbæŋk/",
                definition = "noun · An institution where one can place and borrow money.",
                bookId = "book-1",
                startWord = 42,
                createdAtMillis = 1_000L,
            ),
        )

        // Same word, same sense, same source -> duplicate!
        assertTrue(
            hasDuplicateVocabulary(
                existing = existing,
                candidate = VocabularySaveKey.of(
                    word = "  Bank ",
                    language = "EN",
                    definition = "noun · An institution where one can place and borrow money. ",
                    bookId = "book-1",
                    startWord = 42,
                ),
            ),
        )

        // Different sense of "bank" at the same passage -> allowed!
        assertFalse(
            hasDuplicateVocabulary(
                existing = existing,
                candidate = VocabularySaveKey.of(
                    word = "bank",
                    language = "en",
                    definition = "noun · An edge of a river or lake.",
                    bookId = "book-1",
                    startWord = 42,
                ),
            ),
        )

        // Same sense at a different passage -> allowed!
        assertFalse(
            hasDuplicateVocabulary(
                existing = existing,
                candidate = VocabularySaveKey.of(
                    word = "bank",
                    language = "en",
                    definition = "noun · An institution where one can place and borrow money.",
                    bookId = "book-1",
                    startWord = 128,
                ),
            ),
        )

        // Same sense saved from Global Search (no book source) -> allowed!
        assertFalse(
            hasDuplicateVocabulary(
                existing = existing,
                candidate = VocabularySaveKey.of(
                    word = "bank",
                    language = "en",
                    definition = "noun · An institution where one can place and borrow money.",
                    bookId = null,
                    startWord = null,
                ),
            ),
        )
    }
}
