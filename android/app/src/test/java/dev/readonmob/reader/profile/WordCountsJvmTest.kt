package dev.readonmob.reader.profile

import dev.readonmob.reader.data.VocabularyEntity
import dev.readonmob.reader.text.WordRange
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun word(text: String, book: String? = null, at: Int? = null, created: Long = 0, language: String = "en", meaning: String = "noun · Meaning of $text") =
    VocabularyEntity("$text-$book-$at-$created", text, language, null, meaning, book, at, created)

class WordCountsJvmTest {
    private fun one(vararg records: VocabularyEntity) = WordCounts.entries(records.toList()).single()
    private fun found(text: String, vararg words: VocabularyEntity) =
        WordFinder(WordCounts.entries(words.toList())).find(text).map { text.substring(it.start, it.end) }

    @Test fun regularEnglishFormsAreTheSameWord() {
        fun same(word: String, vararg forms: String) = forms.forEach { assertTrue("$word, $it", it in WordForms.forms(word, true)) }
        same("wander", "wander", "wander's", "wanders", "wandered", "wandering", "wanders'")
        same("vex", "vexes", "vexed", "vexing")
        same("grieve", "grieves", "grieved", "grieving")
        same("pity", "pities", "pitied", "pitying")
        same("play", "plays", "played", "playing")
        same("stop", "stops", "stopped", "stopping")
        same("admit", "admitted", "admitting")
        same("visit", "visited", "visiting")
        same("church", "churches")
        same("lie", "lies", "lied", "lying")
        same("see", "sees", "seeing")
    }

    @Test fun otherWordsStayOut() {
        fun other(word: String, vararg forms: String) = forms.forEach { assertFalse("$word, $it", it in WordForms.forms(word, true)) }
        other("hop", "hoped", "hoping")
        other("news", "new")
        other("evening", "even", "evens")
        other("sanguine", "sanguinely")
        other("be", "bed", "bing")
        assertEquals(setOf("lampe"), WordForms.forms("lampe", false))
    }

    @Test fun theFinderReadsWholeWords() {
        assertEquals(listOf("Vexed", "vex", "VEX's"), found("Vexed, unvexed; “vex”? VEX's", word("vex")))
        assertEquals(emptyList<String>(), found("unvexed convexity", word("vex")))
        assertEquals(listOf("father’s"), found("my father’s house", word("father")))
        assertEquals(listOf("Élan"), found("Élan and elan", word("élan", language = "fr")))
        assertEquals(listOf("tea"), found("a tea-cup", word("tea")))
    }

    @Test fun aHindiWordIsFoundWithItsVowelSigns() {
        val book = "\u0915\u093f\u0924\u093e\u092c" // किताब
        // यह किताब अच्छी है।
        assertEquals(listOf(book), found("\u092f\u0939 $book \u0905\u091a\u094d\u091b\u0940 \u0939\u0948\u0964", word(book, language = "hi")))
    }

    @Test fun aBengaliWordIsFoundWithItsVowelSigns() {
        val bangla = "\u09ac\u09be\u0982\u09b2\u09be" // বাংলা
        assertEquals(listOf(bangla), found("\u0986\u09ae\u09bf $bangla\u0964", word(bangla, language = "bn"))) // আমি বাংলা।
    }

    @Test fun aJoinerInsideAWordMakesNoDifference() {
        for (joiner in listOf("\u200c", "\u200d")) {
            val joined = "\u0915\u094d$joiner\u0937" // क्ष
            val plain = "\u0915\u094d\u0937"
            assertEquals(listOf(joined), found(joined, word(plain, language = "hi")))
            assertEquals(listOf(plain), found(plain, word(joined, language = "hi")))
        }
    }

    @Test fun aFoundWordEndsBeforeTheDandaAndALooseJoiner() {
        val book = "\u0915\u093f\u0924\u093e\u092c" // किताब
        assertEquals(listOf(book), found("\u200d$book\u200c\u0964", word(book, language = "hi")))
        assertEquals("A vowel sign alone starts no word", listOf("vex"), found("\u093evex", word("vex")))
    }

    @Test fun aWordIsFoundWhenTheBookStoresItsAccentsApart() {
        fun same(vararg spellings: String) = spellings.forEach { saved ->
            spellings.forEach { assertEquals("$saved in $it", listOf(it), found(it, word(saved, language = "fr"))) }
        }
        same("caf\u00e9", "cafe\u0301") // café
        same("\u00e9t\u00e9", "e\u0301te\u0301", "e\u0301t\u00e9", "\u00e9te\u0301") // été
        same("\u1ebf", "e\u0302\u0301", "\u00ea\u0301") // ế
        same("\u00e0 propos", "a\u0300 propos") // à propos
        same("bien s\u00fbr", "bien su\u0302r") // bien sûr
        val endings = listOf("cafe\u0301s", "cafe\u0301's")
        assertEquals(endings, found(endings.joinToString(" "), word("caf\u00e9")))
    }

    @Test fun aPhraseMatchesTheSameWordsInOrder() {
        val phrase = word("in  vain")
        assertEquals(listOf("In vain"), found("In vain have I struggled in, vain in veins", phrase))
        assertEquals(listOf("vain", "in vain"), found("he was in vain", word("vain"), phrase).sortedBy { it.length })
        assertEquals("One word that starts the phrase again", listOf("in vain"), found("in in vain", phrase))
    }

    @Test fun theSameWordFromTwoBooksIsOneEntry() {
        val words = WordCounts.entries(listOf(word("vex", "b", 5, 9), word("Élan"), word("Vex", "a", 7, 2), word("zeal"), word("ember")))
        assertEquals(listOf("élan", "ember", "vex", "zeal"), words.map { it.key })
        assertEquals("The first saved spelling stays", "Vex", words[2].spelling)
        assertEquals(listOf("a", "b"), words[2].records.map { it.bookId })
    }

    @Test fun meaningsAndFind() {
        assertEquals(Meaning("adjective", "Cheerful and hopeful"), WordCounts.meaning("adjective · Cheerful and hopeful"))
        assertEquals(Meaning(null, "A sign · a mark"), WordCounts.meaning("A sign · a mark"))
        assertEquals(Meaning(null, "Cheerful"), WordCounts.meaning("Cheerful"))
        val words = WordCounts.entries(listOf(word("sanguine", meaning = "adjective · Cheerful"), word("élan"), word("vex")))
        assertEquals(listOf("sanguine"), WordCounts.matching(words, " CHEER ").map { it.key })
        assertEquals(listOf("élan"), WordCounts.matching(words, "elan").map { it.key })
        assertEquals(emptyList<SavedWord>(), WordCounts.matching(words, "adjective"))
        assertEquals(words, WordCounts.matching(words, "  "))
    }

    @Test fun theSizeIsFixedAtBothEnds() {
        assertEquals(23f, WordCounts.size(0), 0f)
        assertEquals(23f, WordCounts.size(2), 0f)
        assertEquals(48f, WordCounts.size(85), 0.01f)
        assertEquals(48f, WordCounts.size(9_000), 0f)
        assertEquals(33.03f, WordCounts.size(9), 0.02f)
    }

    @Test fun onlyCreditedPlacesAndTheSavedPlaceCount() {
        val saved = one(word("vex", "a", 300))
        val places = mapOf("a" to intArrayOf(10, 50, 300, 900), "b" to intArrayOf(4, 8), "c" to intArrayOf(1))
        val credit = mapOf("a" to listOf(WordRange(0, 20), WordRange(40, 51)), "b" to listOf(WordRange(8, 9)))
        val count = WordCounts.count(saved, places, credit, null)
        assertEquals(Met.Times(4, 2), count.met)
        assertEquals(4, count.weight)
        assertEquals("The saved sentence first, then one for each other book", listOf(WordPlace("a", 300), WordPlace("b", 8)), count.sentences)
        assertNull(count.ahead)
    }

    @Test fun aSavedPlaceAtTheStartOfItsPassageFindsTheWord() {
        val count = WordCounts.count(one(word("vex", "a", 200)), mapOf("a" to intArrayOf(10, 230, 900)), emptyMap(), null)
        assertEquals(1, count.weight)
        assertEquals(listOf(WordPlace("a", 230)), count.sentences)
        val irregular = WordCounts.count(one(word("see", "a", 200)), mapOf("a" to intArrayOf(900)), emptyMap(), null)
        assertEquals("The place still counts when the word has another form there", 1, irregular.weight)
        assertEquals(listOf(WordPlace("a", 200)), irregular.sentences)
    }

    @Test fun oneBookNeverGivesANumber() {
        val saved = one(word("vex", "a", 10))
        val places = mapOf("a" to intArrayOf(10, 20, 30, 40), "b" to intArrayOf(5))
        assertEquals(Met.InOneBook("a"), WordCounts.count(saved, places, mapOf("a" to listOf(WordRange(0, 100))), null).met)
        assertEquals(Met.InOneBook("a"), WordCounts.count(saved, places, emptyMap(), null).met)
        assertEquals(Met.Nowhere, WordCounts.count(one(word("vex")), places, emptyMap(), null).met)
    }

    @Test fun stillAheadUsesTheSavedPlaceOnly() {
        val saved = one(word("vex", "b", 5))
        val places = mapOf("a" to intArrayOf(10, 500, 950), "b" to intArrayOf(5, 900))
        fun ahead(at: Int, credited: Int = 0) =
            WordCounts.count(saved, places, mapOf("a" to listOf(WordRange(0, credited + 1))), CurrentPlace("a", at, 1_000)).ahead
        assertEquals(Ahead("a", 2, false), ahead(11))
        assertEquals("Credit changes nothing", ahead(11), ahead(11, credited = 999))
        assertEquals(Ahead("a", 1, true), ahead(501))
        assertEquals(Ahead("a", 1, false), WordCounts.count(saved, mapOf("a" to intArrayOf(899)), emptyMap(), CurrentPlace("a", 1, 1_000)).ahead)
        assertNull(ahead(951))
        val savedAhead = one(word("vex", "a", 500))
        assertEquals("The place it was saved at is not ahead", 1, WordCounts.count(savedAhead, places, emptyMap(), CurrentPlace("a", 400, 1_000)).ahead!!.places)
    }

    @Test fun theCacheFileKeepsWordsThatWereNotFound() {
        val places = mapOf("vex" to intArrayOf(3, 70_000), "in vain" to intArrayOf())
        val read = WordPlaceFile.decode(WordPlaceFile.encode(places))!!
        assertEquals(places.keys, read.keys)
        assertArrayEquals(places["vex"], read["vex"])
        assertEquals(0, read["in vain"]!!.size)
        assertNull("Another rule", WordPlaceFile.decode(WordPlaceFile.encode(places).replaceFirst("${WordForms.RULE}", "${WordForms.RULE + 1}")))
        assertNull(WordPlaceFile.decode(""))
        assertNull("Cut off while it was written", WordPlaceFile.decode(WordPlaceFile.encode(places).dropLast(2)))
    }

    @Test fun theBookBeingReadComesLast() {
        val places = mapOf("now" to intArrayOf(5), "a" to intArrayOf(5), "b" to intArrayOf(5))
        val credit = places.mapValues { listOf(WordRange(0, 9)) }
        fun order(savedIn: String) = WordCounts.count(one(word("vex", savedIn, 5)), places, credit, CurrentPlace("now", 7, 100)).sentences.map { it.bookId }
        assertEquals(listOf("b", "a", "now"), order("b"))
        assertEquals("The saved sentence is first all the same", listOf("now", "a", "b"), order("now"))
    }

    @Test fun profileCurrentBookMatchesReadingFirst() {
        val open = listOf(
            OpenReading("a", "Book A", null, 1_000, startedAtMillis = 1_000L, activeMillis = 5_000L, place = 500),
            OpenReading("b", "Book B", null, 1_000, startedAtMillis = 2_000L, activeMillis = 0L, place = null),
        )
        assertEquals(CurrentPlace("a", 500, 1_000), SavedWordsViewModel.currentPlace(open, lastOpenedId = null))
        assertEquals(CurrentPlace("b", 0, 1_000), SavedWordsViewModel.currentPlace(open, lastOpenedId = "b"))
    }
}
