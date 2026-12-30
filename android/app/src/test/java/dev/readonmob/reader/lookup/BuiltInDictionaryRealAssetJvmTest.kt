package dev.readonmob.reader.lookup

import dev.readonmob.reader.AndroidHostTest
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * End-to-end verification against the actual packaged 42.48 MiB / 172,049-entry
 * built-in English Wiktionary Compact asset chunks.
 */
@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
class BuiltInDictionaryRealAssetJvmTest {
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("real-asset-dict-test").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun unpacksAndQueriesRealPackagedEnglishCompactEdition() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val dictionary = OfflineDictionary(context, File(tempDir, "dicts"))
        try {
            val initialPacks = dictionary.installedPacks()
            assertEquals(1, initialPacks.size)
            val enPack = initialPacks.single()
            assertEquals("en", enPack.language)
            assertEquals("en-wiktionary-compact-2026-10-01", enPack.editionId)
            assertEquals(172_049, enPack.entryCount)
            assertEquals(366_671, enPack.senseCount)
            assertTrue(enPack.builtIn)

            val installed = dictionary.ensureBuiltInEditionReady()
            assertTrue("Expected real asset install Ready, got $installed", installed is DictionaryInstallResult.Ready)
            val ready = installed as DictionaryInstallResult.Ready
            assertTrue(ready.unpackedNow)
            assertEquals(172_049, ready.edition.entryCount)

            // Re-running ensureBuiltInEditionReady reuses verified installed SQLite without re-unpacking.
            val secondEnsure = dictionary.ensureBuiltInEditionReady() as DictionaryInstallResult.Ready
            assertFalse(secondEnsure.unpackedNow)

            // Separate homographs for "bank".
            val bank = dictionary.lookupDetailed("bank")
            assertTrue(bank.isMatch)
            assertTrue("Expected >= 4 homographs for bank, got ${bank.results.size}", bank.results.size >= 4)
            assertTrue(bank.results.any { it.partOfSpeech == "noun" && it.senses.any { s -> s.gloss.contains("money", ignoreCase = true) } })
            assertTrue(bank.results.any { it.partOfSpeech == "noun" && it.senses.any { s -> s.gloss.contains("river", ignoreCase = true) } })
            assertTrue(bank.results.any { it.partOfSpeech == "verb" })

            // Irregular inflection "went" resolves to "go" ranked #1.
            val went = dictionary.lookupDetailed("went")
            assertTrue(went.isMatch)
            assertEquals("go", went.results.first().headword)
            assertEquals(DictionaryMatchKind.FORM, went.results.first().matchKind)
            assertEquals("past tense of go", went.results.first().matchLabel)

            // Verified punctuation, inflections, compounds, apostrophes, diacritics, phrases, tags, proper nouns.
            val lantern = dictionary.lookupDetailed("Lantern,")
            assertTrue(lantern.isMatch)
            assertEquals("lantern", lantern.results.first().headword)
            assertNotNull(lantern.results.first().pronunciation)
            assertTrue(lantern.results.first().senses.isNotEmpty())

            val lanterns = dictionary.lookupDetailed("lanterns")
            assertEquals("lantern", lanterns.results.first().headword)
            assertEquals(DictionaryMatchKind.FORM, lanterns.results.first().matchKind)

            assertEquals("well-being", dictionary.lookup("well-being").first().headword)
            assertEquals("well-being", dictionary.lookup("well being").first().headword)
            assertEquals("don't", dictionary.lookup("don\u2019t").first().headword)
            assertEquals("naive", dictionary.lookup("naïve").first().headword)
            assertEquals("in spite of", dictionary.lookup("in spite of").first().headword)
            assertEquals("forsooth", dictionary.lookup("forsooth").first().headword)

            val bloodyTags = dictionary.lookup("bloody").flatMap { r -> r.senses.flatMap { it.usageTags } }
            assertTrue("Expected UK/vulgar/informal usage tags on bloody, got $bloodyTags", "UK" in bloodyTags || "vulgar" in bloodyTags)
            assertEquals("London", dictionary.lookup("London").first().headword)

            // Unknown proper noun is a clean miss; missing compound suggests verified component words.
            val properMiss = dictionary.lookupDetailed("Alderwick")
            assertTrue(properMiss.isMiss)
            assertTrue(properMiss.results.isEmpty())

            val compoundMiss = dictionary.lookupDetailed("time-consuming")
            assertTrue(compoundMiss.isMiss)
            assertEquals(listOf("time", "consuming"), compoundMiss.phraseWordSuggestions)

            // Bounded indexed prefix suggestions through the live miss path.
            val suggestions = dictionary.lookupDetailed("lante", DictionaryQueryOptions(maxSuggestions = 8)).suggestions
            assertTrue(suggestions.isNotEmpty())
            assertTrue(suggestions.size <= 8)
            assertTrue(suggestions.any { it.headword == "lantern" })

            // Offline provenance, credits, and license available.
            val credits = dictionary.readEditionCredits("en-wiktionary-compact-2026-10-01")
            assertNotNull(credits)
            assertTrue(credits!!.creditsMarkdown.contains("en-wiktionary-compact-2026-10-01"))
            assertTrue(credits.licenseText.contains("Creative Commons Attribution-ShareAlike 4.0"))

            // Repeated lookup hits bounded LRU cache with exact preserved order.
            val beforeCache = dictionary.cacheStats()
            val bankCached = dictionary.lookupDetailed("bank")
            val afterCache = dictionary.cacheStats()
            assertEquals(bank.results, bankCached.results)
            assertEquals(beforeCache.hits + 1L, afterCache.hits)
        } finally {
            dictionary.close()
        }
    }
}
