package dev.readonmob.reader.lookup

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The dictionary in the installed app, unpacked and searched with Android's own files and database. */
@RunWith(AndroidJUnit4::class)
class BuiltInDictionaryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "built-in-dictionary")

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun englishAndRepair() = runBlocking {
        val packsDir = File(dir, "real-dicts")
        val dictionary = OfflineDictionary(context, packsDir)
        try {
            val install = dictionary.ensureBuiltInEditionReady()
            assertTrue("Expected Ready install, got $install", install is DictionaryInstallResult.Ready)
            assertTrue((install as DictionaryInstallResult.Ready).unpackedNow)

            // Homographs, irregular inflections, phrases, apostrophes, diacritics, and miss handling.
            val bank = dictionary.lookupDetailed("bank")
            assertTrue(bank.isMatch && bank.results.size >= 4)
            val went = dictionary.lookupDetailed("went")
            assertEquals("go", went.results.first().headword)
            assertEquals("past tense of go", went.results.first().matchLabel)
            assertEquals("in spite of", dictionary.lookup("in spite of").first().headword)
            assertEquals("well-being", dictionary.lookup("well being").first().headword)
            assertEquals("don't", dictionary.lookup("don\u2019t").first().headword)
            assertEquals("naive", dictionary.lookup("naïve").first().headword)

            val properMiss = dictionary.lookupDetailed("Alderwick")
            assertTrue(properMiss.isMiss && properMiss.results.isEmpty())
            val compoundMiss = dictionary.lookupDetailed("time-consuming")
            assertTrue(compoundMiss.isMiss)
            assertEquals(listOf("time", "consuming"), compoundMiss.phraseWordSuggestions)

            val credits = dictionary.readEditionCredits("en-wiktionary-compact-2026-10-01")
            assertNotNull(credits)
            assertTrue(credits!!.licenseText.contains("Creative Commons Attribution-ShareAlike 4.0"))

            // Repeated lookup uses bounded LRU cache and preserves order.
            val beforeHits = dictionary.cacheStats().hits
            val bankAgain = dictionary.lookupDetailed("bank")
            assertEquals(bank.results, bankAgain.results)
            assertEquals(beforeHits + 1L, dictionary.cacheStats().hits)
        } finally {
            dictionary.close()
        }

        // Corrupt installed SQLite file and verify automatic self-repair from packaged chunks.
        val sqliteFile = File(packsDir, "editions/en-wiktionary-compact-2026-10-01.sqlite")
        assertTrue(sqliteFile.isFile)
        sqliteFile.writeBytes("CORRUPTED".toByteArray())

        val repairedDict = OfflineDictionary(context, packsDir)
        try {
            val recovered = repairedDict.lookupDetailed("lantern")
            assertTrue("Expected automatic repair on real asset edition", recovered.isMatch)
            assertEquals("lantern", recovered.results.first().headword)
        } finally {
            repairedDict.close()
        }
    }
}
