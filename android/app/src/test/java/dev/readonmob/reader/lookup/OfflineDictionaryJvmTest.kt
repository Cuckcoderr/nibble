package dev.readonmob.reader.lookup

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineDictionaryJvmTest {
    @Test
    fun normalizesTokensExtractsUniqueWordsAndGeneratesStems() {
        assertEquals("lantern", OfflineDictionary.normalizeToken("  “Lantern,” "))
        assertEquals(
            listOf("lantern", "glowed", "over", "harbor"),
            OfflineDictionary.extractWords("A lantern glowed, Lantern! over a harbor."),
        )
        assertTrue("story" in OfflineDictionary.stemCandidates("stories"))
        assertTrue("lantern" in OfflineDictionary.stemCandidates("lanterns"))
        assertTrue("glare" in OfflineDictionary.stemCandidates("glaring"))
        assertTrue("carry" in OfflineDictionary.stemCandidates("carried"))
        assertTrue("quiet" in OfflineDictionary.stemCandidates("quietly"))
    }

    @Test
    fun normalizeAndFoldLookupKeyMirrorBuildPipelineContract() {
        assertEquals("don't", OfflineDictionary.normalizeLookupKey("  “Don’t,”  "))
        assertEquals("well-being", OfflineDictionary.normalizeLookupKey("Well\u2013being"))
        assertEquals("well-being", OfflineDictionary.normalizeLookupKey("Well\u2014being"))
        assertEquals("in spite of", OfflineDictionary.normalizeLookupKey("  In\u00a0  spite\tof! "))
        assertEquals("'tis", OfflineDictionary.normalizeLookupKey("‘Tis"))
        assertEquals("naïve", OfflineDictionary.normalizeLookupKey("Na\u0069\u0308ve"))
        assertEquals("café", OfflineDictionary.normalizeLookupKey("Cafe\u0301"))

        assertEquals("well being", OfflineDictionary.foldLookupKey("well-being"))
        assertEquals("naive", OfflineDictionary.foldLookupKey("naïve"))
        assertEquals("cafe", OfflineDictionary.foldLookupKey("café"))
        assertEquals("tis", OfflineDictionary.foldLookupKey("'tis"))
        assertEquals("", OfflineDictionary.normalizeLookupKey("   “”()!?   "))
        assertEquals("", OfflineDictionary.foldLookupKey("---"))
    }

    @Test
    fun englishFallbackStemsMatchConservativeInflectionRules() {
        assertTrue(englishFallbackStems("harbor's").any { it.stem == "harbor" && it.label == "possessive form" })
        assertTrue(englishFallbackStems("wolves").any { it.stem == "wolf" })
        assertTrue(englishFallbackStems("knives").any { it.stem == "knife" })
        assertTrue(englishFallbackStems("stopped").any { it.stem == "stop" })
        assertTrue(englishFallbackStems("running").any { it.stem == "run" })
        assertTrue(englishFallbackStems("happier").any { it.stem == "happy" })
        assertTrue(englishFallbackStems("happiest").any { it.stem == "happy" })
        // Double-s endings like "glass" must not strip to "glas".
        assertFalse(englishFallbackStems("glass").any { it.stem == "glas" })
    }

    @Test
    fun extractsPhraseWordCandidatesAndComputesSafePrefixBoundsAndEditDistance() {
        assertEquals(listOf("time", "consuming"), extractPhraseWordCandidates("time-consuming"))
        assertEquals(listOf("in", "spite", "of"), extractPhraseWordCandidates("in spite of"))
        assertEquals(listOf("well", "being"), extractPhraseWordCandidates("well-being well"))

        assertEquals("lanu", prefixUpperBound("lant"))
        assertNull(prefixUpperBound(""))
        assertNull(prefixUpperBound("\uFFFF"))

        assertEquals(0, damerauLevenshteinBounded("lantern", "lantern", 2))
        assertEquals(1, damerauLevenshteinBounded("lantrn", "lantern", 2))
        assertEquals(1, damerauLevenshteinBounded("lanetrn", "lantern", 2))
        assertTrue(damerauLevenshteinBounded("alderwick", "alder", 2) > 2)
    }

    @Test
    fun boundedLruCacheEvictsLeastRecentlyUsedAndSupportsEditionInvalidation() {
        val cache = BoundedDictionaryLruCache<DictionaryCacheKey, List<DictionaryLookupResult>>(maxEntries = 2)
        val k1 = DictionaryCacheKey("ed1", "en", "bank", 12, true)
        val k2 = DictionaryCacheKey("ed1", "en", "went", 12, true)
        val k3 = DictionaryCacheKey("ed2", "es", "rio", 12, true)

        assertNull(cache.get(k1))
        cache.put(k1, emptyList())
        cache.put(k2, emptyList())
        // Touch k1 so k2 becomes least recently used.
        assertEquals(emptyList<DictionaryLookupResult>(), cache.get(k1))
        cache.put(k3, emptyList())

        assertEquals(2, cache.size())
        assertEquals(emptyList<DictionaryLookupResult>(), cache.get(k1))
        assertNull(cache.get(k2))
        assertEquals(emptyList<DictionaryLookupResult>(), cache.get(k3))

        val stats = cache.stats()
        assertEquals(3L, stats.hits)
        assertEquals(2L, stats.misses)
        assertEquals(1L, stats.evictions)

        cache.evictWhere { it.editionId == "ed1" }
        assertNull(cache.get(k1))
        assertEquals(emptyList<DictionaryLookupResult>(), cache.get(k3))
    }

    @Test
    fun lookupControllerCancelsSupersededQueryAndDiscardsLateStaleResponse() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val firstGate = CompletableDeferred<DictionaryLookupOutcome>()
        val secondGate = CompletableDeferred<DictionaryLookupOutcome>()
        var firstCancelled = false

        val controller = DictionaryLookupController(
            scope = this,
            lookupDispatcher = dispatcher,
            currentEditionIds = { listOf("en-test") },
            executeLookup = { rawQuery, _ ->
                when (rawQuery) {
                    "lan" -> try {
                        firstGate.await()
                    } finally {
                        if (!firstGate.isCompleted) firstCancelled = true
                    }
                    "lantern" -> secondGate.await()
                    else -> DictionaryLookupOutcome(
                        rawQuery = rawQuery,
                        normalizedQuery = OfflineDictionary.normalizeLookupKey(rawQuery),
                        editionIds = listOf("en-test"),
                    )
                }
            },
        )

        controller.submitQuery("lan")
        val loading1 = controller.state.value as DictionaryQueryState.Loading
        assertEquals("lan", loading1.rawQuery)
        testScheduler.runCurrent()

        controller.submitQuery("lantern")
        val loading2 = controller.state.value as DictionaryQueryState.Loading
        assertEquals("lantern", loading2.rawQuery)
        assertTrue(loading2.queryId > loading1.queryId)

        val lanternResult = DictionaryLookupResult(
            headword = "lantern",
            language = "en",
            languageName = "English",
            pronunciation = "/ˈlæntən/",
            meanings = listOf("n. A case to protect a flame."),
            editionId = "en-test",
            partOfSpeech = "noun",
            senses = listOf(DictionarySense(order = 1, gloss = "A case to protect a flame.")),
        )
        secondGate.complete(
            DictionaryLookupOutcome(
                rawQuery = "lantern",
                normalizedQuery = "lantern",
                editionIds = listOf("en-test"),
                results = listOf(lanternResult),
            ),
        )
        advanceUntilIdle()

        assertTrue(firstCancelled)
        val matched = controller.state.value as DictionaryQueryState.Match
        assertEquals("lantern", matched.rawQuery)
        assertEquals(loading2.queryId, matched.queryId)
        assertEquals(listOf(lanternResult), matched.results)

        // Completing the stale deferred afterwards must never replace the current match.
        firstGate.complete(
            DictionaryLookupOutcome(
                rawQuery = "lan",
                normalizedQuery = "lan",
                editionIds = listOf("en-test"),
                results = listOf(lanternResult.copy(headword = "stale")),
            ),
        )
        advanceUntilIdle()
        val stillMatched = controller.state.value as DictionaryQueryState.Match
        assertEquals("lantern", stillMatched.rawQuery)
        assertEquals("lantern", stillMatched.results.single().headword)
    }

    @Test
    fun lookupControllerDistinguishesMissErrorRetryAndIdleOnClear() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var mode = "error"
        val controller = DictionaryLookupController(
            scope = this,
            lookupDispatcher = dispatcher,
            currentEditionIds = { listOf("en-test") },
            executeLookup = { rawQuery, _ ->
                when (mode) {
                    "error" -> DictionaryLookupOutcome(
                        rawQuery = rawQuery,
                        normalizedQuery = OfflineDictionary.normalizeLookupKey(rawQuery),
                        editionIds = listOf("en-test"),
                        errors = mapOf("en-test" to DictionaryError.InsufficientStorage(120_000_000L, 10_000_000L)),
                    )
                    "miss" -> DictionaryLookupOutcome(
                        rawQuery = rawQuery,
                        normalizedQuery = OfflineDictionary.normalizeLookupKey(rawQuery),
                        editionIds = listOf("en-test"),
                        suggestions = listOf(
                            DictionarySuggestion("lantern", "en", "en-test", DictionarySuggestionKind.SPELLING),
                        ),
                    )
                    else -> DictionaryLookupOutcome(
                        rawQuery = rawQuery,
                        normalizedQuery = OfflineDictionary.normalizeLookupKey(rawQuery),
                        editionIds = listOf("en-test"),
                        results = listOf(
                            DictionaryLookupResult("lantern", "en", "English", "/ˈlæntən/", listOf("n. A lamp."), editionId = "en-test"),
                        ),
                    )
                }
            },
        )

        controller.submitQuery("lantern")
        advanceUntilIdle()
        val err = controller.state.value as DictionaryQueryState.Error
        assertTrue(err.error is DictionaryError.InsufficientStorage)

        mode = "miss"
        controller.retry()
        advanceUntilIdle()
        val miss = controller.state.value as DictionaryQueryState.Miss
        assertEquals(listOf("lantern"), miss.suggestions.map { it.headword })

        mode = "match"
        controller.invalidateForEditionChange(reRunActiveQuery = true)
        advanceUntilIdle()
        val match = controller.state.value as DictionaryQueryState.Match
        assertEquals("lantern", match.results.single().headword)

        controller.submitQuery("   ")
        advanceUntilIdle()
        assertEquals(DictionaryQueryState.Idle, controller.state.value)
    }
}
