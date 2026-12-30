package dev.readonmob.reader.lookup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import dev.readonmob.reader.AndroidHostTest
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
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

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
class OfflineDictionaryEngineJvmTest {
    private lateinit var context: Context
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        tempDir = Files.createTempDirectory("offline-dict-engine-test").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun streamsChunkedEditionAndReturnsRichTypedResultsOrderedCorrectly() = runBlocking {
        val bundle = buildFixtureAssetBundle(editionId = "en-fixture-v1")
        val dict = OfflineDictionary(
            context = context,
            packsDirectory = File(tempDir, "dicts"),
            assetSource = bundle.assetSource,
            availableSpaceProvider = { 512L * 1024L * 1024L },
        )
        try {
            // Fast inspection reports pending install before unpack without substituting legacy en.json.
            val beforePacks = dict.installedPacks()
            assertEquals(1, beforePacks.size)
            assertEquals("en-fixture-v1", beforePacks.single().editionId)
            assertEquals(DictionaryEditionStatus.PENDING_INSTALL, beforePacks.single().status)

            val install = dict.ensureBuiltInEditionReady()
            assertTrue("Expected Ready install, got $install", install is DictionaryInstallResult.Ready)
            val ready = install as DictionaryInstallResult.Ready
            assertTrue(ready.unpackedNow)
            assertEquals(DictionaryEditionStatus.READY, ready.edition.status)

            // Homographs for "bank" stay separated in deterministic order.
            val bankOutcome = dict.lookupDetailed("Bank")
            assertTrue(bankOutcome.isMatch)
            assertEquals("Bank", bankOutcome.rawQuery)
            assertEquals("bank", bankOutcome.normalizedQuery)
            assertEquals(3, bankOutcome.results.size)
            assertEquals(listOf("noun", "noun", "verb"), bankOutcome.results.map { it.partOfSpeech })
            assertEquals("/ˈbæŋk/", bankOutcome.results[0].pronunciation)
            assertEquals(2, bankOutcome.results[0].pronunciations.size)
            assertEquals(listOf("countable"), bankOutcome.results[0].senses[0].usageTags)
            assertEquals(listOf("depository"), bankOutcome.results[0].senses[0].synonyms)
            assertEquals("wiktionary:en:bank", bankOutcome.results[0].sourceRef)
            assertEquals("From Middle English banke.", bankOutcome.results[0].etymology)
            assertEquals(
                listOf(
                    DictionaryRelation(DictionaryRelationType.SEE_ALSO, "credit union"),
                    DictionaryRelation(DictionaryRelationType.SYNONYM, "financial institution"),
                ),
                bankOutcome.results[0].relations,
            )

            // Irregular inflection "went" resolves to "go" ranked #1 with verified form metadata.
            val went = dict.lookupDetailed("went").results
            assertEquals("go", went.first().headword)
            assertEquals(DictionaryMatchKind.FORM, went.first().matchKind)
            assertEquals("past tense of go", went.first().matchLabel)

            // Apostrophes, diacritics, hyphenated/folded variants, and phrases.
            assertEquals("don't", dict.lookup("don\u2019t").first().headword)
            assertEquals("well-being", dict.lookup("well-being").single().headword)
            val foldedWellBeing = dict.lookup("well being").single()
            assertEquals("well-being", foldedWellBeing.headword)
            assertEquals(DictionaryMatchKind.FOLDED, foldedWellBeing.matchKind)
            assertEquals("naive", dict.lookup("naïve").first().headword)
            assertEquals("in spite of", dict.lookup("in spite of").single().headword)

            // Usage tags (archaic / vulgar) and proper nouns preserved.
            val bloodyTags = dict.lookup("bloody").first().senses.flatMap { it.usageTags }
            assertTrue("UK" in bloodyTags && "vulgar" in bloodyTags)
            assertEquals("proper noun", dict.lookup("London").single().partOfSpeech)

            // Provenance and offline credits/license readable.
            val prov = dict.editionProvenance("en-fixture-v1")
            assertNotNull(prov)
            assertEquals("CC-BY-SA-4.0", prov!!.licenseSpdx)
            val credits = dict.readEditionCredits("en-fixture-v1")
            assertNotNull(credits)
            assertTrue(credits!!.creditsMarkdown.contains("Wiktionary"))
            assertTrue(credits.licenseText.contains("Creative Commons"))

            // Second lookup hits bounded LRU cache and preserves exact ordering.
            val statsBefore = dict.cacheStats()
            val bankAgain = dict.lookupDetailed("bank")
            val statsAfter = dict.cacheStats()
            assertEquals(bankOutcome.results, bankAgain.results)
            assertEquals(statsBefore.hits + 1L, statsAfter.hits)
        } finally {
            dict.close()
        }
    }

    @Test
    fun returnsBoundedIndexedSuggestionsAndPhraseWordFallbacksOnMiss() = runBlocking {
        val bundle = buildFixtureAssetBundle(editionId = "en-fixture-suggest")
        val dict = OfflineDictionary(
            context = context,
            packsDirectory = File(tempDir, "dicts-suggest"),
            assetSource = bundle.assetSource,
            availableSpaceProvider = { 512L * 1024L * 1024L },
        )
        try {
            // Unknown proper noun is a clean miss with zero forced matches.
            val properMiss = dict.lookupDetailed("Alderwick")
            assertTrue(properMiss.isMiss)
            assertTrue(properMiss.results.isEmpty())
            assertTrue(properMiss.errors.isEmpty())

            // Typo gets verified indexed spelling suggestion.
            val typoMiss = dict.lookupDetailed("lantrn")
            assertTrue(typoMiss.isMiss)
            assertTrue(typoMiss.suggestions.any { it.headword == "lantern" })

            // Missing hyphenated compound offers verified component words.
            val compoundMiss = dict.lookupDetailed("time-consuming")
            assertTrue(compoundMiss.isMiss)
            assertEquals(listOf("time", "consuming"), compoundMiss.phraseWordSuggestions)

            // Prefix suggestions on miss use the B-tree index cleanly.
            val prefixSuggestions = dict.lookupDetailed("lan", DictionaryQueryOptions(maxSuggestions = 4)).suggestions
            assertTrue(prefixSuggestions.any { it.headword == "lantern" })
            assertTrue(prefixSuggestions.size <= 4)
        } finally {
            dict.close()
        }
    }

    @Test
    fun wordsInDashesOrSingleQuotesAreFound() = runBlocking {
        val bundle = buildFixtureAssetBundle(editionId = "en-fixture-marks")
        val dict = OfflineDictionary(
            context = context,
            packsDirectory = File(tempDir, "dicts-marks"),
            assetSource = bundle.assetSource,
            availableSpaceProvider = { 512L * 1024L * 1024L },
        )
        try {
            for (word in listOf("\u2014lanterned\u2014", "\u2018lanterned\u2019", "\u2013lanterned\u2013")) {
                assertEquals(word, listOf("lantern"), dict.lookupDetailed(word).results.map { it.headword })
            }
            for (typo in listOf("\u2014lantrn\u2014", "\u2018lantrn\u2019")) {
                assertTrue(typo, dict.lookupDetailed(typo).suggestions.any { it.headword == "lantern" })
            }
        } finally {
            dict.close()
        }
    }

    @Test
    fun rejectsChecksumAndSchemaFailuresWithoutFallingBackToLegacySample() = runBlocking {
        val valid = buildFixtureAssetBundle(editionId = "en-bad-checks")

        // 1. Corrupted chunk byte -> ChecksumMismatch.
        val badChunkAssets = valid.files.toMutableMap().apply {
            val part0 = getValue("en-bad-checks.sqlite.gz.part00").copyOf()
            part0[part0.size / 2] = (part0[part0.size / 2].toInt() xor 0xFF).toByte()
            put("en-bad-checks.sqlite.gz.part00", part0)
        }
        val dictBadChunk = OfflineDictionary(
            context = context,
            packsDirectory = File(tempDir, "dicts-bad-chunk"),
            assetSource = MapAssetSource(badChunkAssets),
            availableSpaceProvider = { 512L * 1024L * 1024L },
        )
        try {
            val res = dictBadChunk.ensureBuiltInEditionReady()
            assertTrue("Expected Failed on bad chunk, got $res", res is DictionaryInstallResult.Failed)
            assertTrue((res as DictionaryInstallResult.Failed).error is DictionaryError.ChecksumMismatch)
            val outcome = dictBadChunk.lookupDetailed("lantern")
            assertTrue("Must never fall back to legacy sample en.json", outcome.results.isEmpty())
            assertTrue(outcome.isFatalError)
        } finally {
            dictBadChunk.close()
        }

        // 2. Wrong uncompressed SHA-256 in manifest -> ChecksumMismatch.
        val badUncompressedManifest = valid.files.toMutableMap().apply {
            val manifest = String(getValue("manifest.json"), Charsets.UTF_8)
                .replace(valid.uncompressedSha256, "0".repeat(64))
            put("manifest.json", manifest.toByteArray(Charsets.UTF_8))
        }
        val dictBadHash = OfflineDictionary(
            context = context,
            packsDirectory = File(tempDir, "dicts-bad-hash"),
            assetSource = MapAssetSource(badUncompressedManifest),
            availableSpaceProvider = { 512L * 1024L * 1024L },
        )
        try {
            val res = dictBadHash.ensureBuiltInEditionReady() as DictionaryInstallResult.Failed
            assertTrue(res.error is DictionaryError.ChecksumMismatch)
        } finally {
            dictBadHash.close()
        }

        // 3. Unsupported SQLite PRAGMA user_version = 99 -> UnsupportedSchema.
        val badSchemaBundle = buildFixtureAssetBundle(editionId = "en-bad-schema", userVersion = 99)
        val dictBadSchema = OfflineDictionary(
            context = context,
            packsDirectory = File(tempDir, "dicts-bad-schema"),
            assetSource = badSchemaBundle.assetSource,
            availableSpaceProvider = { 512L * 1024L * 1024L },
        )
        try {
            val res = dictBadSchema.ensureBuiltInEditionReady() as DictionaryInstallResult.Failed
            assertTrue("Expected UnsupportedSchema, got ${res.error}", res.error is DictionaryError.UnsupportedSchema)
        } finally {
            dictBadSchema.close()
        }
    }

    @Test
    fun preservesPriorWorkingEditionOnLowSpaceAndInterruptedUpgrade() = runBlocking {
        val packsDir = File(tempDir, "dicts-preserve")
        val v1 = buildFixtureAssetBundle(editionId = "en-fixture-v1")
        val dictV1 = OfflineDictionary(
            context = context,
            packsDirectory = packsDir,
            assetSource = v1.assetSource,
            availableSpaceProvider = { 512L * 1024L * 1024L },
        )
        try {
            val init = dictV1.ensureBuiltInEditionReady()
            assertTrue(init is DictionaryInstallResult.Ready)
            assertEquals("lantern", dictV1.lookup("lantern").first().headword)
        } finally {
            dictV1.close()
        }

        // Upgrade to v2 fails due to low storage -> v1 stays intact and queryable!
        val v2 = buildFixtureAssetBundle(editionId = "en-fixture-v2")
        val dictLowSpace = OfflineDictionary(
            context = context,
            packsDirectory = packsDir,
            assetSource = v2.assetSource,
            availableSpaceProvider = { 1024L }, // way too small
        )
        try {
            val failed = dictLowSpace.ensureBuiltInEditionReady() as DictionaryInstallResult.Failed
            assertTrue(failed.error is DictionaryError.InsufficientStorage)
            assertEquals("en-fixture-v1", failed.preservedPriorEdition?.editionId)

            val fallbackOutcome = dictLowSpace.lookupDetailed("lantern")
            assertTrue("Prior working v1 edition must still serve lookups", fallbackOutcome.isMatch)
            assertEquals("en-fixture-v1", fallbackOutcome.results.first().editionId)
        } finally {
            dictLowSpace.close()
        }

        // Upgrade to v2 interrupted by cancellation mid-stream -> temp cleaned up & v1 stays intact!
        val cancelSource = object : DictionaryAssetSource {
            override fun open(relativePath: String): InputStream {
                val base = v2.assetSource.open(relativePath)
                if (!relativePath.endsWith(".part01")) return base
                return object : InputStream() {
                    override fun read(): Int = throw CancellationException("Simulated interruption mid-chunk")
                    override fun read(b: ByteArray, off: Int, len: Int): Int =
                        throw CancellationException("Simulated interruption mid-chunk")
                }
            }
        }
        val dictCancelled = OfflineDictionary(
            context = context,
            packsDirectory = packsDir,
            assetSource = cancelSource,
            availableSpaceProvider = { 512L * 1024L * 1024L },
        )
        try {
            val job = launch { dictCancelled.ensureBuiltInEditionReady() }
            job.join()
            assertTrue(job.isCancelled)

            // No leftover .tmp files and v1 is still healthy.
            val editionsDir = File(packsDir, "editions")
            val leftoverTmps = editionsDir.listFiles { f -> f.name.contains(".tmp") }.orEmpty()
            assertTrue("Expected zero leftover tmp files, found ${leftoverTmps.map { it.name }}", leftoverTmps.isEmpty())
            assertEquals("en-fixture-v1", dictCancelled.installedPacks().first().editionId)
        } finally {
            dictCancelled.close()
        }

        // Re-verify lookup with a clean reader still serves v1 seamlessly.
        val dictVerifyV1 = OfflineDictionary(
            context = context,
            packsDirectory = packsDir,
            assetSource = v1.assetSource,
            availableSpaceProvider = { 512L * 1024L * 1024L },
        )
        try {
            assertEquals("lantern", dictVerifyV1.lookup("lantern").first().headword)
        } finally {
            dictVerifyV1.close()
        }
    }

    @Test
    fun detectsRuntimeCorruptionAndAutomaticallyRepairsEdition() = runBlocking {
        val packsDir = File(tempDir, "dicts-repair")
        val bundle = buildFixtureAssetBundle(editionId = "en-fixture-repair")
        val dict = OfflineDictionary(
            context = context,
            packsDirectory = packsDir,
            assetSource = bundle.assetSource,
            availableSpaceProvider = { 512L * 1024L * 1024L },
        )
        try {
            assertTrue(dict.ensureBuiltInEditionReady() is DictionaryInstallResult.Ready)
            assertEquals("lantern", dict.lookup("lantern").first().headword)
        } finally {
            dict.close()
        }

        // Corrupt the installed SQLite file on disk with garbage bytes.
        val sqliteFile = File(packsDir, "editions/en-fixture-repair.sqlite")
        assertTrue(sqliteFile.isFile)
        sqliteFile.writeBytes("CORRUPTED_NOT_SQLITE_BYTES".toByteArray())

        // Reopen and query: must detect damage, auto-repair from packaged chunks, and succeed!
        val dictAfterDamage = OfflineDictionary(
            context = context,
            packsDirectory = packsDir,
            assetSource = bundle.assetSource,
            availableSpaceProvider = { 512L * 1024L * 1024L },
        )
        try {
            assertEquals(DictionaryEditionStatus.NEEDS_REPAIR, dictAfterDamage.installedPacks().first().status)
            val repairedOutcome = dictAfterDamage.lookupDetailed("bank")
            assertTrue("Expected automatic repair to succeed, got $repairedOutcome", repairedOutcome.isMatch)
            assertEquals(3, repairedOutcome.results.size)
            assertEquals(DictionaryEditionStatus.READY, dictAfterDamage.installedPacks().first().status)

            // Explicit repair also succeeds cleanly.
            val explicit = dictAfterDamage.repairBuiltInEdition()
            assertTrue(explicit is DictionaryInstallResult.Ready)
            assertTrue((explicit as DictionaryInstallResult.Ready).unpackedNow)
        } finally {
            dictAfterDamage.close()
        }
    }

    @Test
    fun handlesConcurrentColdStartLookupsAndMultiLanguageIsolation() = runBlocking {
        val packsDir = File(tempDir, "dicts-concurrent")
        val enBundle = buildFixtureAssetBundle(editionId = "en-fixture-conc")
        val dict = OfflineDictionary(
            context = context,
            packsDirectory = packsDir,
            assetSource = enBundle.assetSource,
            availableSpaceProvider = { 512L * 1024L * 1024L },
        )
        try {
            val queries = listOf("bank", "went", "lantern", "well-being", "in spite of", "don't", "naive", "London")
            val outcomes = coroutineScope {
                (queries + queries).map { q ->
                    async { dict.lookupDetailed(q) }
                }.awaitAll()
            }
            assertEquals(16, outcomes.size)
            assertTrue(outcomes.all { it.isMatch })

            // Legacy JSON Spanish import works and does not apply English suffix rules.
            val spanishFile = File(tempDir, "es.json").apply {
                writeText(
                    """{"language":"es","name":"Spanish","entries":{"río":{"pronunciation":"/ˈri.o/","meanings":["n. River."]},"hablar":{"meanings":["v. To speak."]}}}""",
                )
            }
            val esPack = dict.importPack(Uri.fromFile(spanishFile))
            assertEquals("es", esPack.language)
            assertEquals(2, esPack.entryCount)
            assertEquals(listOf("en", "es"), dict.installedPacks().map { it.language })
            assertEquals("río", dict.lookupDetailed("rio", DictionaryQueryOptions(language = "es")).results.single().headword)
            // English suffix "-s" / "-ing" must NOT match Spanish "hablar".
            assertTrue(dict.lookupDetailed("hablaring", DictionaryQueryOptions(language = "es")).isMiss)

            // Registering an optional French SQLite edition works with full edition identity & no English stemming.
            val frSqlite = buildFixtureSqliteFile(
                target = File(tempDir, "fr-optional.sqlite"),
                editionId = "fr-optional-v1",
                language = "fr",
                languageName = "French",
                displayName = "French (Optional Fixture)",
                userVersion = 1,
                frenchOnly = true,
            )
            val frInfo = dict.registerSqliteEdition(frSqlite)
            assertEquals("fr-optional-v1", frInfo.editionId)
            assertEquals("fr", frInfo.language)
            assertEquals("parler", dict.lookupDetailed("parler", DictionaryQueryOptions(editionId = "fr-optional-v1")).results.single().headword)
            assertTrue(dict.lookupDetailed("parling", DictionaryQueryOptions(editionId = "fr-optional-v1")).isMiss)

            assertTrue(dict.unregisterSqliteEdition("fr-optional-v1"))
            assertFalse(dict.unregisterSqliteEdition("en-fixture-conc"))
            assertTrue(dict.removePack("es"))
            assertFalse(dict.removePack("en"))
        } finally {
            dict.close()
        }
    }

    @Test
    fun theListOfDictionariesSurvivesALetGoInTheMiddle() = runBlocking {
        val dict = OfflineDictionary(
            context = context,
            packsDirectory = File(tempDir, "dicts-let-go"),
            assetSource = buildFixtureAssetBundle(editionId = "en-fixture-let-go").assetSource,
            availableSpaceProvider = { 512L * 1024L * 1024L },
        )
        var hook: (() -> Unit)? = null
        fun optionalEdition(editionId: String) = buildFixtureSqliteFile(
            target = File(tempDir, "$editionId.sqlite"),
            editionId = editionId,
            language = "fr",
            languageName = "French",
            displayName = editionId,
            userVersion = 1,
            frenchOnly = true,
        )
        try {
            // The list asks each handle for the size of its file, so this file can act in the middle.
            val first = object : File(optionalEdition("fr-first").path) {
                override fun length(): Long {
                    hook?.also { hook = null }?.invoke()
                    return super.length()
                }
            }
            dict.registerSqliteEdition(first)
            dict.registerSqliteEdition(optionalEdition("fr-second"))
            hook = { dict.close() }

            val listed = dict.installedPacks().map { it.editionId }

            assertTrue(hook == null)
            assertTrue(listed.containsAll(listOf("fr-first", "fr-second")))
        } finally {
            dict.close()
        }
    }

    @Test
    fun aWordIsFoundWhileItsDictionaryIsReplaced() = runBlocking {
        withFrenchEdition { dict, _ ->
            val replacement = frenchEdition("fr-replacement.sqlite")
            dict.onOptionalHandlesTaken = {
                dict.onOptionalHandlesTaken = null
                dict.registerSqliteEdition(replacement)
            }

            val outcome = dict.lookupDetailed("parler", DictionaryQueryOptions(language = "fr"))

            assertEquals(listOf("parler"), outcome.results.map { it.headword })
            assertTrue(outcome.errors.isEmpty())
        }
    }

    @Test
    fun anAnswerOfAReplacedDictionaryIsNotKeptForTheNewOne() = runBlocking {
        withFrenchEdition { dict, _ ->
            val replacement = frenchEdition("fr-newer.sqlite")
            SQLiteDatabase.openDatabase(replacement.path, null, SQLiteDatabase.OPEN_READWRITE).use {
                it.execSQL("UPDATE senses SET gloss = 'To chatter.'")
            }
            val french = DictionaryQueryOptions(language = "fr")
            dict.onLookedUp = {
                dict.onLookedUp = null
                dict.registerSqliteEdition(replacement)
            }
            dict.lookupDetailed("parler", french)

            val after = dict.lookupDetailed("parler", french)

            assertEquals(listOf("To chatter."), after.results.single().senses.map { it.gloss })
        }
    }

    @Test
    fun aDictionaryThatIsRemovedDuringALookupIsNoError() = runBlocking {
        withFrenchEdition { dict, _ ->
            dict.onOptionalHandlesTaken = {
                dict.onOptionalHandlesTaken = null
                assertTrue(dict.unregisterSqliteEdition("fr-swap-v1"))
            }

            val outcome = dict.lookupDetailed("parler", DictionaryQueryOptions(language = "fr"))

            assertTrue(outcome.results.isEmpty())
            assertTrue(outcome.errors.isEmpty())
        }
    }

    @Test
    fun aDamagedDictionaryIsStillReported() = runBlocking {
        withFrenchEdition { dict, file ->
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use {
                it.execSQL("DROP TABLE senses")
            }

            val outcome = dict.lookupDetailed("parler", DictionaryQueryOptions(language = "fr"))

            assertTrue(outcome.errors["fr-swap-v1"] is DictionaryError.CorruptedEdition)
        }
    }

    @Test
    fun aVeryLongPassageIsLookedUpByItsFirst200Letters() = runBlocking {
        withFrenchEdition { dict, _ ->
            val passage = "a".repeat(600)

            val outcome = dict.lookupDetailed(passage)

            assertEquals("a".repeat(200), outcome.normalizedQuery)
            assertEquals(passage, outcome.rawQuery)
        }
    }

    /** Runs [block] with a dictionary that has one optional French edition, read from the given file. */
    private suspend fun withFrenchEdition(block: suspend (OfflineDictionary, File) -> Unit) {
        val dict = OfflineDictionary(
            context = context,
            packsDirectory = File(tempDir, "dicts-swap"),
            assetSource = buildFixtureAssetBundle(editionId = "en-fixture-swap").assetSource,
            availableSpaceProvider = { 512L * 1024L * 1024L },
        )
        try {
            val file = frenchEdition("fr-first.sqlite")
            dict.registerSqliteEdition(file)
            block(dict, file)
        } finally {
            dict.close()
        }
    }

    private fun frenchEdition(fileName: String): File = buildFixtureSqliteFile(
        target = File(tempDir, fileName),
        editionId = "fr-swap-v1",
        language = "fr",
        languageName = "French",
        displayName = "French (Swap Fixture)",
        userVersion = 1,
        frenchOnly = true,
    )

    private data class FixtureBundle(
        val files: Map<String, ByteArray>,
        val assetSource: DictionaryAssetSource,
        val uncompressedSha256: String,
    )

    private class MapAssetSource(private val files: Map<String, ByteArray>) : DictionaryAssetSource {
        override fun open(relativePath: String): InputStream {
            val bytes = files[relativePath] ?: throw java.io.FileNotFoundException("Missing test asset: $relativePath")
            return ByteArrayInputStream(bytes)
        }
    }

    private fun buildFixtureAssetBundle(
        editionId: String,
        userVersion: Int = 1,
    ): FixtureBundle {
        val dbFile = buildFixtureSqliteFile(
            target = File(tempDir, "$editionId.src.sqlite"),
            editionId = editionId,
            language = "en",
            languageName = "English",
            displayName = "English (Fixture)",
            userVersion = userVersion,
            frenchOnly = false,
        )
        val rawDbBytes = dbFile.readBytes()
        val uncompressedSha = sha256Hex(rawDbBytes)

        val gzOut = ByteArrayOutputStream()
        GZIPOutputStream(gzOut).use { it.write(rawDbBytes) }
        val gzBytes = gzOut.toByteArray()
        val compressedSha = sha256Hex(gzBytes)

        // Split into 3 chunks mirroring the production 3-chunk layout.
        val c0End = gzBytes.size / 3
        val c1End = (gzBytes.size * 2) / 3
        val chunks = listOf(
            "$editionId.sqlite.gz.part00" to gzBytes.copyOfRange(0, c0End),
            "$editionId.sqlite.gz.part01" to gzBytes.copyOfRange(c0End, c1End),
            "$editionId.sqlite.gz.part02" to gzBytes.copyOfRange(c1End, gzBytes.size),
        )
        val chunksJson = chunks.joinToString(",") { (name, data) ->
            """{"file":"$name","sizeBytes":${data.size},"sha256":"${sha256Hex(data)}"}"""
        }
        val manifestJson = """
            {
              "formatVersion": 1,
              "editionId": "$editionId",
              "displayName": "English (Fixture)",
              "language": "en",
              "languageName": "English",
              "source": {
                "name": "Fixture Wiktionary Extract",
                "url": "https://kaikki.org/dictionary/English/fixture.jsonl.gz",
                "dumpDate": "2026-10-01",
                "extractedDate": "2026-10-30",
                "extractor": "wiktextract",
                "extractorVersion": "fixture@1",
                "sourceSha256": "${"a".repeat(64)}",
                "sourceSizeBytes": 12345,
                "filteringRules": ["Filter to lang_code == 'en'."]
              },
              "license": {
                "spdx": "CC-BY-SA-4.0",
                "name": "Creative Commons Attribution-ShareAlike 4.0 International",
                "url": "https://creativecommons.org/licenses/by-sa/4.0/",
                "shareAlike": true,
                "noticesFile": "CREDITS.md",
                "licenseFile": "LICENSE.txt",
                "summary": "Fixture CC BY-SA 4.0 notice."
              },
              "attribution": {
                "requiredNotice": "Adapted from English Wiktionary (CC BY-SA 4.0).",
                "contributors": "English Wiktionary contributors",
                "extractorCredit": "Kaikki.org / Wiktextract",
                "citation": "Tatu Ylonen (2022)."
              },
              "storage": {
                "schemaVersion": 1,
                "sqliteFile": "$editionId.sqlite",
                "uncompressedSizeBytes": ${rawDbBytes.size},
                "uncompressedSha256": "$uncompressedSha",
                "pageSize": 4096,
                "compression": "gzip",
                "compressedSizeBytes": ${gzBytes.size},
                "compressedSha256": "$compressedSha",
                "chunks": [$chunksJson]
              },
              "counts": {
                "entries": 12,
                "senses": 16,
                "lookupKeys": 18
              }
            }
        """.trimIndent()

        val files = buildMap {
            put("manifest.json", manifestJson.toByteArray(Charsets.UTF_8))
            put("CREDITS.md", "# Credits\nAdapted from English Wiktionary.".toByteArray(Charsets.UTF_8))
            put("LICENSE.txt", "Creative Commons Attribution-ShareAlike 4.0 International".toByteArray(Charsets.UTF_8))
            chunks.forEach { (name, data) -> put(name, data) }
        }
        return FixtureBundle(files, MapAssetSource(files), uncompressedSha)
    }

    private fun buildFixtureSqliteFile(
        target: File,
        editionId: String,
        language: String,
        languageName: String,
        displayName: String,
        userVersion: Int,
        frenchOnly: Boolean,
    ): File {
        if (target.exists()) target.delete()
        val db = SQLiteDatabase.openOrCreateDatabase(target, null)
        try {
            db.execSQL("PRAGMA user_version = $userVersion;")
            db.execSQL(
                """
                CREATE TABLE edition_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL);
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE entries (
                    id INTEGER PRIMARY KEY NOT NULL,
                    headword TEXT NOT NULL,
                    normalized_key TEXT NOT NULL,
                    folded_key TEXT NOT NULL,
                    lang_code TEXT NOT NULL,
                    pos TEXT NOT NULL,
                    etymology_num INTEGER NOT NULL DEFAULT 1,
                    pronunciation TEXT,
                    pronunciations_json TEXT,
                    etymology TEXT,
                    source_ref TEXT NOT NULL,
                    entry_rank INTEGER NOT NULL DEFAULT 0
                );
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE senses (
                    id INTEGER PRIMARY KEY NOT NULL,
                    entry_id INTEGER NOT NULL REFERENCES entries(id) ON DELETE CASCADE,
                    sense_order INTEGER NOT NULL,
                    gloss TEXT NOT NULL,
                    tags_json TEXT,
                    examples_json TEXT,
                    synonyms_json TEXT,
                    source_sense_ref TEXT
                );
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE lookup_index (
                    id INTEGER PRIMARY KEY NOT NULL,
                    lookup_key TEXT NOT NULL,
                    key_kind TEXT NOT NULL,
                    entry_id INTEGER NOT NULL REFERENCES entries(id) ON DELETE CASCADE,
                    match_label TEXT,
                    priority INTEGER NOT NULL DEFAULT 0
                );
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE entry_relations (
                    id INTEGER PRIMARY KEY NOT NULL,
                    entry_id INTEGER NOT NULL REFERENCES entries(id) ON DELETE CASCADE,
                    relation_type TEXT NOT NULL,
                    target_word TEXT NOT NULL,
                    relation_order INTEGER NOT NULL DEFAULT 0
                );
                """.trimIndent(),
            )

            val meta = mapOf(
                "schema_version" to "1",
                "edition_id" to editionId,
                "display_name" to displayName,
                "language" to language,
                "language_name" to languageName,
                "source_name" to "Fixture Source",
                "source_url" to "https://example.invalid/source",
                "dump_date" to "2026-10-01",
                "extracted_date" to "2026-10-30",
                "extractor" to "wiktextract",
                "extractor_version" to "fixture@1",
                "source_sha256" to "a".repeat(64),
                "license_spdx" to "CC-BY-SA-4.0",
                "license_name" to "Creative Commons Attribution-ShareAlike 4.0 International",
                "license_url" to "https://creativecommons.org/licenses/by-sa/4.0/",
                "required_notice" to "Adapted from Wiktionary (CC BY-SA 4.0).",
                "entry_count" to if (frenchOnly) "1" else "12",
                "sense_count" to if (frenchOnly) "1" else "16",
                "lookup_key_count" to if (frenchOnly) "1" else "18",
                "tool_version" to "1.0.0",
            )
            meta.forEach { (k, v) ->
                db.execSQL("INSERT INTO edition_meta(key, value) VALUES (?, ?);", arrayOf(k, v))
            }

            if (frenchOnly) {
                db.execSQL(
                    "INSERT INTO entries VALUES (1, 'parler', 'parler', 'parler', 'fr', 'verb', 1, '/paʁ.le/', NULL, NULL, 'wiktionary:fr:parler', 200);",
                )
                db.execSQL(
                    "INSERT INTO senses VALUES (1, 1, 1, 'To speak; to talk.', NULL, NULL, NULL, NULL);",
                )
                db.execSQL(
                    "INSERT INTO lookup_index VALUES (1, 'parler', 'exact', 1, NULL, 0);",
                )
            } else {
                // 1-3: bank homographs
                db.execSQL(
                    """INSERT INTO entries VALUES (1, 'bank', 'bank', 'bank', 'en', 'noun', 1, '/ˈbæŋk/', '[{"ipa":"/ˈbæŋk/","tags":["US"]},{"ipa":"/ˈbaŋk/","tags":["Scotland"]}]', 'From Middle English banke.', 'wiktionary:en:bank', 100);""",
                )
                db.execSQL(
                    """INSERT INTO senses VALUES (1, 1, 1, 'An institution where one can place and borrow money.', '["countable"]', '["She visited the bank at noon."]', '["depository"]', NULL);""",
                )
                db.execSQL(
                    """INSERT INTO senses VALUES (2, 1, 2, 'A branch office of such an institution.', '["countable"]', NULL, NULL, NULL);""",
                )
                db.execSQL("""INSERT INTO entry_relations VALUES (1, 1, 'synonym', 'financial institution', 0);""")
                db.execSQL("""INSERT INTO entry_relations VALUES (2, 1, 'see_also', 'credit union', 0);""")

                db.execSQL(
                    """INSERT INTO entries VALUES (2, 'bank', 'bank', 'bank', 'en', 'noun', 2, '/ˈbæŋk/', NULL, NULL, 'wiktionary:en:bank', 101);""",
                )
                db.execSQL("""INSERT INTO senses VALUES (3, 2, 1, 'An edge of a river or lake.', NULL, NULL, NULL, NULL);""")

                db.execSQL(
                    """INSERT INTO entries VALUES (3, 'bank', 'bank', 'bank', 'en', 'verb', 1, '/ˈbæŋk/', NULL, NULL, 'wiktionary:en:bank', 200);""",
                )
                db.execSQL("""INSERT INTO senses VALUES (4, 3, 1, 'To roll or incline laterally.', '["intransitive"]', NULL, NULL, NULL);""")

                // 4: go (with "went" inflection)
                db.execSQL(
                    """INSERT INTO entries VALUES (4, 'go', 'go', 'go', 'en', 'verb', 1, '/ɡoʊ/', NULL, NULL, 'wiktionary:en:go', 201);""",
                )
                db.execSQL("""INSERT INTO senses VALUES (5, 4, 1, 'To move through space.', '["intransitive"]', NULL, NULL, NULL);""")

                // 5: lantern
                db.execSQL(
                    """INSERT INTO entries VALUES (5, 'lantern', 'lantern', 'lantern', 'en', 'noun', 1, '/ˈlæntən/', NULL, NULL, 'wiktionary:en:lantern', 105);""",
                )
                db.execSQL("""INSERT INTO senses VALUES (6, 5, 1, 'A case of translucent material made to protect a flame.', NULL, NULL, NULL, NULL);""")

                // 6: well-being
                db.execSQL(
                    """INSERT INTO entries VALUES (6, 'well-being', 'well-being', 'well being', 'en', 'noun', 1, '/wɛlˈbiː.ɪŋ/', NULL, NULL, 'wiktionary:en:well-being', 106);""",
                )
                db.execSQL("""INSERT INTO senses VALUES (7, 6, 1, 'A state of health, happiness or prosperity.', '["uncountable"]', NULL, NULL, NULL);""")

                // 7: don't
                db.execSQL(
                    """INSERT INTO entries VALUES (7, 'don''t', 'don''t', 'don''t', 'en', 'verb', 1, '/dəʊnt/', NULL, NULL, 'wiktionary:en:don''t', 205);""",
                )
                db.execSQL("""INSERT INTO senses VALUES (8, 7, 1, 'Do not (negative auxiliary).', NULL, NULL, NULL, NULL);""")

                // 8: naive
                db.execSQL(
                    """INSERT INTO entries VALUES (8, 'naive', 'naive', 'naive', 'en', 'adjective', 1, '/naɪˈiːv/', NULL, NULL, 'wiktionary:en:naive', 300);""",
                )
                db.execSQL("""INSERT INTO senses VALUES (9, 8, 1, 'Lacking worldly experience or wisdom.', NULL, NULL, NULL, NULL);""")

                // 9: in spite of
                db.execSQL(
                    """INSERT INTO entries VALUES (9, 'in spite of', 'in spite of', 'in spite of', 'en', 'preposition', 1, NULL, NULL, NULL, 'wiktionary:en:in spite of', 600);""",
                )
                db.execSQL("""INSERT INTO senses VALUES (10, 9, 1, 'Despite, irrespective of, notwithstanding.', '["idiomatic"]', NULL, NULL, NULL);""")

                // 10: bloody
                db.execSQL(
                    """INSERT INTO entries VALUES (10, 'bloody', 'bloody', 'bloody', 'en', 'adjective', 1, '/ˈblʌdi/', NULL, NULL, 'wiktionary:en:bloody', 305);""",
                )
                db.execSQL("""INSERT INTO senses VALUES (11, 10, 1, 'Used as an intensifier.', '["UK","vulgar","informal"]', NULL, NULL, NULL);""")

                // 11: London
                db.execSQL(
                    """INSERT INTO entries VALUES (11, 'London', 'london', 'london', 'en', 'proper noun', 1, '/ˈlʌn.dən/', NULL, NULL, 'wiktionary:en:London', 1200);""",
                )
                db.execSQL("""INSERT INTO senses VALUES (12, 11, 1, 'The capital city of the United Kingdom.', NULL, NULL, NULL, NULL);""")

                // 12-13: time & consuming (for compound miss fallback)
                db.execSQL(
                    """INSERT INTO entries VALUES (12, 'time', 'time', 'time', 'en', 'noun', 1, '/taɪm/', NULL, NULL, 'wiktionary:en:time', 107);""",
                )
                db.execSQL("""INSERT INTO senses VALUES (13, 12, 1, 'The inevitable progression into the future.', NULL, NULL, NULL, NULL);""")
                db.execSQL(
                    """INSERT INTO entries VALUES (13, 'consuming', 'consuming', 'consuming', 'en', 'adjective', 1, '/kənˈsjuːmɪŋ/', NULL, NULL, 'wiktionary:en:consuming', 308);""",
                )
                db.execSQL("""INSERT INTO senses VALUES (14, 13, 1, 'Engrossing; taking up all attention.', NULL, NULL, NULL, NULL);""")

                val idxRows = listOf(
                    "(1, 'bank', 'exact', 1, NULL, 0)",
                    "(2, 'bank', 'exact', 2, NULL, 0)",
                    "(3, 'bank', 'exact', 3, NULL, 0)",
                    "(4, 'go', 'exact', 4, NULL, 0)",
                    "(5, 'went', 'form', 4, 'past tense of go', 2)",
                    "(6, 'lantern', 'exact', 5, NULL, 0)",
                    "(7, 'lanterns', 'form', 5, 'plural of lantern', 2)",
                    "(8, 'well-being', 'exact', 6, NULL, 0)",
                    "(9, 'well being', 'folded', 6, 'spelling of well-being', 1)",
                    "(10, 'don''t', 'exact', 7, NULL, 0)",
                    "(11, 'naive', 'exact', 8, NULL, 0)",
                    "(12, 'in spite of', 'exact', 9, NULL, 0)",
                    "(13, 'bloody', 'exact', 10, NULL, 0)",
                    "(14, 'london', 'exact', 11, NULL, 0)",
                    "(15, 'time', 'exact', 12, NULL, 0)",
                    "(16, 'consuming', 'exact', 13, NULL, 0)",
                )
                idxRows.forEach { row -> db.execSQL("INSERT INTO lookup_index VALUES $row;") }
            }

            db.execSQL("CREATE INDEX idx_lookup_key_priority ON lookup_index(lookup_key, priority, entry_id);")
            db.execSQL("CREATE INDEX idx_entries_normalized_key ON entries(normalized_key);")
            db.execSQL("CREATE INDEX idx_senses_entry_order ON senses(entry_id, sense_order);")
            db.execSQL("CREATE INDEX idx_relations_entry_type ON entry_relations(entry_id, relation_type, relation_order);")
        } finally {
            db.close()
        }
        return target
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
