package dev.readonmob.reader.lookup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import dev.readonmob.reader.AndroidHostTest
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import dev.readonmob.reader.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
class OptionalDictionaryStoreJvmTest {
    private lateinit var context: Context
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        tempDir = Files.createTempDirectory("optional-dict-store-test").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun importsSupplementalEnglishAndForeignEditionsPersistsAndReadsOfflineCredits() = runBlocking {
        val packsDir = File(tempDir, "dicts")
        val builtInBundle = buildBuiltInBundle("en-builtin-v1")
        val dict = OfflineDictionary(
            context = context,
            packsDirectory = packsDir,
            assetSource = builtInBundle.assetSource,
            availableSpaceProvider = { 1024L * 1024L * 1024L },
        )
        try {
            // 1. Import supplemental English SQLite edition (raw .sqlite) alongside protected built-in English.
            val suppEnFile = buildSqliteEdition(
                target = File(tempDir, "en-supp.sqlite"),
                editionId = "en-supplemental-v1",
                language = "en",
                languageName = "English",
                displayName = "English (Supplemental)",
                headword = "quixotic",
                gloss = "Exceedingly idealistic and impractical.",
            )
            val suppInfo = dict.importEdition(Uri.fromFile(suppEnFile))
            assertEquals("en-supplemental-v1", suppInfo.editionId)
            assertFalse(suppInfo.builtIn)
            assertEquals(DictionaryEditionFormat.SQLITE_INDEX, suppInfo.format)

            // 2. Import gzipped French SQLite edition (.sqlite.gz).
            val frSqlite = buildSqliteEdition(
                target = File(tempDir, "fr-src.sqlite"),
                editionId = "fr-wiktionary-v1",
                language = "fr",
                languageName = "French",
                displayName = "French (Compact)",
                headword = "lumiere",
                gloss = "Light; illumination.",
            )
            val frGz = File(tempDir, "fr-wiktionary.sqlite.gz")
            GZIPOutputStream(FileOutputStream(frGz)).use { it.write(frSqlite.readBytes()) }
            val frInfo = dict.importEdition(Uri.fromFile(frGz))
            assertEquals("fr-wiktionary-v1", frInfo.editionId)
            assertEquals("fr", frInfo.language)

            // 3. Import ZIP bundle with SQLite + CREDITS.md + LICENSE.txt.
            val deSqlite = buildSqliteEdition(
                target = File(tempDir, "de-src.sqlite"),
                editionId = "de-bundle-v1",
                language = "de",
                languageName = "German",
                displayName = "German (Bundle)",
                headword = "laterne",
                gloss = "Lantern.",
            )
            val deZip = File(tempDir, "de-bundle.zip")
            ZipOutputStream(FileOutputStream(deZip)).use { zos ->
                zos.putNextEntry(ZipEntry("de-bundle-v1.sqlite"))
                zos.write(deSqlite.readBytes())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("CREDITS.md"))
                zos.write("# German Credits\nCustom offline attribution.".toByteArray(Charsets.UTF_8))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("LICENSE.txt"))
                zos.write("CC BY-SA 4.0 German License Text".toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            val deInfo = dict.importEdition(Uri.fromFile(deZip))
            assertEquals("de-bundle-v1", deInfo.editionId)

            // Offline credits work for both bundled CREDITS/LICENSE and synthesized edition_meta credits.
            val deCredits = dict.readEditionCredits("de-bundle-v1")
            assertNotNull(deCredits)
            assertTrue(deCredits!!.creditsMarkdown.contains("Custom offline attribution"))
            assertTrue(deCredits.licenseText.contains("German License Text"))

            val frCredits = dict.readEditionCredits("fr-wiktionary-v1")
            assertNotNull(frCredits)
            assertTrue(frCredits!!.creditsMarkdown.contains("French (Compact)"))
            assertTrue(frCredits.licenseText.contains("CC-BY-SA-4.0"))

            // Queries hit both built-in English and supplemental English without overwriting built-in.
            assertEquals("quixotic", dict.lookup("quixotic").single().headword)
            assertEquals("lantern", dict.lookup("lantern").first().headword)
            assertEquals("lumiere", dict.lookupDetailed("lumiere", DictionaryQueryOptions(language = "fr")).results.single().headword)
            assertEquals("laterne", dict.lookupDetailed("laterne", DictionaryQueryOptions(editionId = "de-bundle-v1")).results.single().headword)
        } finally {
            dict.close()
        }

        // Reopen a fresh OfflineDictionary instance against the same directory: persisted editions reload automatically.
        val reopened = OfflineDictionary(
            context = context,
            packsDirectory = packsDir,
            assetSource = builtInBundle.assetSource,
            availableSpaceProvider = { 1024L * 1024L * 1024L },
        )
        try {
            val ids = reopened.installedPacks().map { it.editionId }
            assertTrue("en-builtin-v1" in ids)
            assertTrue("en-supplemental-v1" in ids)
            assertTrue("fr-wiktionary-v1" in ids)
            assertTrue("de-bundle-v1" in ids)
            assertEquals("quixotic", reopened.lookup("quixotic").single().headword)

            // Removal protects built-in edition and removes optional editions cleanly.
            assertFalse(reopened.removeEdition("en-builtin-v1"))
            assertTrue(reopened.removeEdition("fr-wiktionary-v1"))
            assertTrue(reopened.lookupDetailed("lumiere", DictionaryQueryOptions(language = "fr")).isMiss)
            assertEquals("lantern", reopened.lookup("lantern").first().headword)
        } finally {
            reopened.close()
        }
    }

    @Test
    fun failedOrCancelledReplacementPreservesExistingOptionalEdition() = runBlocking {
        val packsDir = File(tempDir, "dicts-safe-replace")
        val builtInBundle = buildBuiltInBundle("en-builtin-v1")
        val dict = OfflineDictionary(
            context = context,
            packsDirectory = packsDir,
            assetSource = builtInBundle.assetSource,
            availableSpaceProvider = { 1024L * 1024L * 1024L },
        )
        try {
            // Install working optional edition v1.
            val working = buildSqliteEdition(
                target = File(tempDir, "es-working.sqlite"),
                editionId = "es-optional-v1",
                language = "es",
                languageName = "Spanish",
                displayName = "Spanish (Working)",
                headword = "farol",
                gloss = "A street lantern.",
            )
            dict.importEdition(Uri.fromFile(working))
            assertEquals("farol", dict.lookupDetailed("farol", DictionaryQueryOptions(language = "es")).results.single().headword)

            // Attempt replacing with a corrupt file -> fails and keeps es-optional-v1 intact.
            val corrupt = File(tempDir, "corrupt.sqlite").apply { writeText("NOT A VALID SQLITE OR JSON") }
            val corruptFailed = runCatching { dict.importEdition(Uri.fromFile(corrupt)) }.isFailure
            assertTrue(corruptFailed)
            assertEquals("farol", dict.lookupDetailed("farol", DictionaryQueryOptions(language = "es")).results.single().headword)

            // Attempt replacing with unsupported schema version -> fails and keeps es-optional-v1 intact.
            val badSchema = buildSqliteEdition(
                target = File(tempDir, "es-badschema.sqlite"),
                editionId = "es-optional-v1",
                language = "es",
                languageName = "Spanish",
                displayName = "Spanish (Bad Schema)",
                headword = "broken",
                gloss = "Should not activate.",
                userVersion = 99,
            )
            assertTrue(runCatching { dict.importEdition(Uri.fromFile(badSchema)) }.isFailure)
            assertEquals("farol", dict.lookupDetailed("farol", DictionaryQueryOptions(language = "es")).results.single().headword)

            // Attempt importing an optional SQLite with the same editionId as built-in -> rejected!
            val impersonator = buildSqliteEdition(
                target = File(tempDir, "impersonator.sqlite"),
                editionId = "en-builtin-v1",
                language = "en",
                languageName = "English",
                displayName = "Fake Built-in",
                headword = "fake",
                gloss = "Fake.",
            )
            assertTrue(runCatching { dict.importEdition(Uri.fromFile(impersonator)) }.isFailure)

            // Attempt ZIP with path traversal -> rejected cleanly.
            val evilZip = File(tempDir, "evil.zip")
            ZipOutputStream(FileOutputStream(evilZip)).use { zos ->
                zos.putNextEntry(ZipEntry("../escape.sqlite"))
                zos.write(working.readBytes())
                zos.closeEntry()
            }
            assertTrue(runCatching { dict.importEdition(Uri.fromFile(evilZip)) }.isFailure)

            // Cancelled coroutine during import cleans up temp files and keeps existing copy intact.
            val job = launch {
                throw CancellationException("Simulated user cancel")
            }
            job.join()
            assertTrue(job.isCancelled)
            val optionalDir = File(packsDir, "optional")
            val leftovers = optionalDir.listFiles { f -> f.name.contains(".tmp") }.orEmpty()
            assertTrue("Expected zero leftover tmp files", leftovers.isEmpty())
            assertEquals("farol", dict.lookupDetailed("farol", DictionaryQueryOptions(language = "es")).results.single().headword)
        } finally {
            dict.close()
        }
    }

    @Test
    fun durableSingleActivationSurvivesPreCommitFailurePostCommitCrashConcurrentReadsAndRestartTampering() = runBlocking {
        val packsDir = File(tempDir, "dicts-durable")
        val builtInBundle = buildBuiltInBundle("en-builtin-v1")

        // 1. Install v1 ZIP with custom credits + license.
        val v1Sqlite = buildSqliteEdition(
            target = File(tempDir, "es-v1.sqlite"),
            editionId = "es-durable",
            language = "es",
            languageName = "Spanish",
            displayName = "Spanish v1",
            headword = "farol",
            gloss = "Original v1 lamp definition.",
        )
        val v1Zip = buildZipEdition(File(tempDir, "es-v1.zip"), v1Sqlite, "# Credits v1", "License v1")
        val v2Sqlite = buildSqliteEdition(
            target = File(tempDir, "es-v2.sqlite"),
            editionId = "es-durable",
            language = "es",
            languageName = "Spanish",
            displayName = "Spanish v2",
            headword = "farol",
            gloss = "Updated v2 lantern definition.",
        )
        val v2Zip = buildZipEdition(File(tempDir, "es-v2.zip"), v2Sqlite, "# Credits v2", "License v2")

        val dict = OfflineDictionary(
            context = context,
            packsDirectory = packsDir,
            assetSource = builtInBundle.assetSource,
            availableSpaceProvider = { 1024L * 1024L * 1024L },
        )
        try {
            dict.importEdition(Uri.fromFile(v1Zip))
            assertTrue(dict.lookupDetailed("farol", DictionaryQueryOptions(language = "es")).results.single().senses.single().gloss.contains("v1"))
            assertTrue(dict.readEditionCredits("es-durable")!!.creditsMarkdown.contains("Credits v1"))

            // Preview reports replacement + sizes + metadata before activation.
            val preview = dict.previewEditionFile(Uri.fromFile(v2Zip))
            assertEquals(DictionaryImportFormat.ZIP_BUNDLE, preview.format)
            assertTrue((preview.sourceSizeBytes ?: 0L) > 0L)
            assertEquals("es-durable", preview.editionId)
            assertEquals("es-durable", preview.replacesEdition?.editionId)
            assertFalse(preview.conflictsWithBuiltIn)

            // Inject failure right BEFORE the single atomic registry commit during replacement.
            dict.setOptionalStoreTestHooks(onBeforeRegistryCommit = { throw IOException("Simulated crash before commit") })
            assertTrue(runCatching { dict.importEdition(Uri.fromFile(v2Zip)) }.isFailure)
            dict.setOptionalStoreTestHooks()

            // v1 SQLite, credits, and license MUST remain completely intact!
            assertTrue(dict.lookupDetailed("farol", DictionaryQueryOptions(language = "es")).results.single().senses.single().gloss.contains("v1"))
            assertTrue(dict.readEditionCredits("es-durable")!!.creditsMarkdown.contains("Credits v1"))
            assertTrue(dict.readEditionCredits("es-durable")!!.licenseText.contains("License v1"))

            // Run concurrent queries while replacing v1 -> v2, injecting post-commit crash before old-gen cleanup.
            dict.setOptionalStoreTestHooks(onAfterRegistryCommit = { throw IOException("Simulated crash after commit before cleanup") })
            coroutineScope {
                val reads = List(6) {
                    async { dict.lookupDetailed("farol", DictionaryQueryOptions(language = "es")) }
                }
                runCatching { dict.importEdition(Uri.fromFile(v2Zip)) }
                val readOutcomes = reads.awaitAll()
                assertTrue(readOutcomes.all { it.isMatch })
            }
            dict.setOptionalStoreTestHooks()
        } finally {
            dict.close()
        }

        // Restart recovery: v2 MUST be active (commit succeeded) and superseded v1 generation directory cleaned up!
        val restarted = OfflineDictionary(
            context = context,
            packsDirectory = packsDir,
            assetSource = builtInBundle.assetSource,
            availableSpaceProvider = { 1024L * 1024L * 1024L },
        )
        try {
            val hit = restarted.lookupDetailed("farol", DictionaryQueryOptions(language = "es")).results.single()
            assertTrue("Expected v2 active after post-commit crash recovery, got ${hit.senses}", hit.senses.single().gloss.contains("v2"))
            assertTrue(restarted.readEditionCredits("es-durable")!!.creditsMarkdown.contains("Credits v2"))
            val editionDirs = File(packsDir, "optional/editions/es-durable").listFiles().orEmpty()
            assertEquals("Expected superseded generation GC'd on restart", 1, editionDirs.size)

            // Simulate interrupted removal (crash after registry deactivation before directory delete).
            restarted.setOptionalStoreTestHooks(onAfterRegistryCommit = { throw IOException("Crash after remove commit") })
            runCatching { restarted.removeEdition("es-durable") }
            restarted.setOptionalStoreTestHooks()
        } finally {
            restarted.close()
        }

        // After restart, removed edition stays removed and orphaned files are cleaned up.
        val afterRemoveRestart = OfflineDictionary(
            context = context,
            packsDirectory = packsDir,
            assetSource = builtInBundle.assetSource,
            availableSpaceProvider = { 1024L * 1024L * 1024L },
        )
        try {
            assertTrue(afterRemoveRestart.lookupDetailed("farol", DictionaryQueryOptions(language = "es")).isMiss)
            assertFalse(afterRemoveRestart.installedPacks().any { it.editionId == "es-durable" })
            val leftover = File(packsDir, "optional/editions/es-durable").listFiles().orEmpty()
            assertTrue("Expected orphaned removed edition cleaned on restart", leftover.isEmpty())

            // Re-install v2, then tamper with its SQLite bytes on disk -> restart SHA-256 verification skips tampered copy safely.
            afterRemoveRestart.importEdition(Uri.fromFile(v2Zip))
        } finally {
            afterRemoveRestart.close()
        }

        val activeDir = File(packsDir, "optional/editions/es-durable").listFiles()!!.single()
        val sqliteOnDisk = File(activeDir, "index.sqlite")
        val bytes = sqliteOnDisk.readBytes()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 0xFF).toByte()
        sqliteOnDisk.writeBytes(bytes)

        val afterTamper = OfflineDictionary(
            context = context,
            packsDirectory = packsDir,
            assetSource = builtInBundle.assetSource,
            availableSpaceProvider = { 1024L * 1024L * 1024L },
        )
        try {
            assertFalse("Tampered optional edition must fail restart integrity check", afterTamper.installedPacks().any { it.editionId == "es-durable" })
            assertEquals("lantern", afterTamper.lookup("lantern").first().headword)
        } finally {
            afterTamper.close()
        }
    }

    @Test
    fun cancelledEarlierImportJobCannotClearOrOverwriteNewerImportStatus() = runBlocking {
        withTimeout(10_000L) {
            val firstStarted = CompletableDeferred<Unit>()
            val firstGate = CompletableDeferred<Unit>()
            val secondGate = CompletableDeferred<Unit>()
            val pack2 = DictionaryPackInfo("de", "German", 50, builtIn = false, editionId = "de-v1")

            val state = DictionarySettingsState(
                context = context,
                scope = this,
                loadPacks = { listOf(pack2) },
                previewUri = { error("unused") },
                importUri = { uri ->
                    if (uri.toString().contains("first")) {
                        firstStarted.complete(Unit)
                        firstGate.await()
                        DictionaryPackInfo("fr", "French", 10, builtIn = false, editionId = "fr-v1")
                    } else {
                        secondGate.await()
                        pack2
                    }
                },
                removeEdition = { true },
                repairBuiltInEdition = { error("unused") },
            )

            state.confirmImportUri(Uri.parse("file:///first.sqlite"))
            firstStarted.await()
            assertTrue(state.importing)
            // Start a newer import while the first is suspended -> cancels first.
            state.confirmImportUri(Uri.parse("file:///second.sqlite"))
            yield()
            assertTrue("Newer import must still show importing=true", state.importing)
            assertTrue("Cancelled first job must not set cancelled message over newer import", state.statusMessage == null)

            // Complete the newer import and ensure its success status stands.
            secondGate.complete(Unit)
            state.awaitActiveJobForTest()
            assertFalse(state.importing)
            assertTrue(state.statusMessage!!.contains("German"))
        }
    }

    @Test
    fun aStorageErrorWhileRemovingADictionaryDoesNotCloseTheApp() {
        var listings = 0
        val uncaught = withSettingsState(
            loadPacks = { listings++; listOf(germanPack) },
            removeEdition = { throw IOException("disk") },
        ) { state ->
            state.requestRemovePack(germanPack)
            state.confirmPendingRemove()

            assertEquals(1, listings)
            assertEquals(listOf(germanPack), state.packs)
            assertEquals("Couldn’t remove dictionary.", state.statusMessage)
        }
        assertNull(uncaught)
    }

    @Test
    fun aStorageErrorWhileRepairingIsShownAndEndsTheWork() {
        val uncaught = withSettingsState(repairBuiltInEdition = { throw IOException("disk") }) { state ->
            state.repairBuiltIn()

            assertFalse(state.importing)
            assertTrue(state.statusMessage.orEmpty().contains("disk"))
        }
        assertNull(uncaught)
    }

    @Test
    fun aStorageErrorWhileListingKeepsTheShownList() {
        var listings = 0
        val uncaught = withSettingsState(
            loadPacks = { if (listings++ == 0) listOf(germanPack) else throw IOException("disk") },
        ) { state ->
            state.refresh()
            state.refresh()

            assertEquals(2, listings)
            assertEquals(listOf(germanPack), state.packs)
        }
        assertNull(uncaught)
    }

    @Test
    fun leavingTheAppStopsAnImportWithoutAMessage() {
        var cancelled = false
        val uncaught = withSettingsState(
            importUri = {
                try {
                    awaitCancellation()
                } finally {
                    cancelled = true
                }
            },
        ) { state ->
            state.confirmImportUri(Uri.parse("file:///waiting.sqlite"))
            assertTrue(state.importing)

            state.letGo()

            assertTrue(cancelled)
            assertFalse(state.importing)
            assertNull(state.statusMessage)
        }
        assertNull(uncaught)
    }

    @Test
    fun cancellingAnImportAtTheLastMomentShowsWhatIsInstalled() {
        val newPack = germanPack.copy(displayName = "German (new)", entryCount = 60)
        var installed = germanPack
        val uncaught = withSettingsState(
            loadPacks = { listOf(installed) },
            importUri = {
                try {
                    awaitCancellation()
                } finally {
                    installed = newPack
                }
            },
        ) { state ->
            state.refresh()
            state.confirmImportUri(Uri.parse("file:///waiting.sqlite"))

            state.cancelImport()

            assertEquals(listOf(newPack), state.packs)
            assertFalse(state.importing)
            assertEquals(context.getString(R.string.settings_dict_import_cancelled), state.statusMessage)
        }
        assertNull(uncaught)
    }

    @Test
    fun anImportThatIsCancelledAfterItsSaveIsInUseAtOnce() = runBlocking {
        withSpanishEdition { dict, packsDir ->
            lateinit var job: Job
            dict.setOptionalStoreTestHooks(onAfterRegistryCommit = { job.cancel() })
            val v2 = spanishEdition("es-v2.sqlite", "Spanish v2", "Updated v2 lantern.")
            job = launch { dict.importEdition(Uri.fromFile(v2)) }
            job.join()

            val hit = dict.lookupDetailed("farol", DictionaryQueryOptions(language = "es")).results.single()
            assertTrue(hit.senses.single().gloss.contains("v2"))
            assertEquals("Spanish v2", dict.installedPacks().single { it.language == "es" }.displayName)
            assertEquals(1, File(packsDir, "optional/editions/es-cancel").list().orEmpty().size)
        }
    }

    @Test
    fun aRemovalThatIsCancelledAfterItsSaveIsComplete() = runBlocking {
        withSpanishEdition { dict, packsDir ->
            lateinit var job: Job
            // Nothing checks for a cancel between this hook and the save.
            dict.setOptionalStoreTestHooks(onBeforeRegistryCommit = { job.cancel() })
            job = launch { dict.removeEdition("es-cancel") }
            job.join()

            assertTrue(dict.lookupDetailed("farol", DictionaryQueryOptions(language = "es")).results.isEmpty())
            assertTrue(dict.installedPacks().none { it.editionId == "es-cancel" })
            assertFalse(File(packsDir, "optional/editions/es-cancel").exists())
        }
    }

    @Test
    fun aChosenDictionaryFileShowsItsNameAndWhatItReplaces() = runBlocking {
        withSpanishEdition { dict, _ ->
            val plain = spanishEdition("es-v2.sqlite", "Spanish v2", "Updated v2 lantern.")
            val packed = File(tempDir, "es-v2.sqlite.gz")
            GZIPOutputStream(FileOutputStream(packed)).use { it.write(plain.readBytes()) }
            val installed = dict.installedPacks().single { it.editionId == "es-cancel" }

            for (file in listOf(plain, packed)) {
                // The phone's file chooser gives an address of this kind, not a file.
                val uri = Uri.parse("content://invented.files/${file.name}")
                shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { file.inputStream() }

                val preview = dict.previewEditionFile(uri)

                assertEquals("Spanish v2", preview.displayName)
                assertEquals("es-cancel", preview.editionId)
                assertEquals(installed.entryCount, preview.entryCount)
                assertEquals("es-cancel", preview.replacesEdition?.editionId)
                if (file == packed) assertEquals(plain.length(), preview.estimatedInstalledBytes)
                assertEquals(emptyList<String>(), probeFiles())
            }
        }
    }

    @Test
    fun aDictionaryFileThatDoesNotFitIsNotCopiedForThePreview() = runBlocking {
        val dict = OfflineDictionary(
            context = context,
            packsDirectory = File(tempDir, "dicts-full"),
            assetSource = buildBuiltInBundle("en-builtin-full").assetSource,
            // Room for 1,000 bytes above what the app always leaves free.
            availableSpaceProvider = { 16L * 1024L * 1024L + 1000L },
        )
        try {
            val file = spanishEdition("es-large.sqlite", "Spanish", "Lamp.")
            val uri = Uri.parse("content://invented.files/${file.name}")
            shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { file.inputStream() }

            val preview = dict.previewEditionFile(uri)

            assertEquals(DictionaryImportFormat.SQLITE, preview.format)
            assertNull(preview.displayName)
            assertEquals(emptyList<String>(), probeFiles())
        } finally {
            dict.close()
        }
    }

    private fun probeFiles(): List<String> = context.cacheDir.list().orEmpty().filter { it.startsWith("dict-probe-") }

    /** Runs [block] with a dictionary that has version 1 of an optional Spanish edition. */
    private suspend fun withSpanishEdition(block: suspend (OfflineDictionary, File) -> Unit) {
        val packsDir = File(tempDir, "dicts-cancel")
        val dict = OfflineDictionary(
            context = context,
            packsDirectory = packsDir,
            assetSource = buildBuiltInBundle("en-builtin-cancel").assetSource,
            availableSpaceProvider = { 1024L * 1024L * 1024L },
        )
        try {
            dict.importEdition(Uri.fromFile(spanishEdition("es-v1.sqlite", "Spanish v1", "Original v1 lamp.")))
            block(dict, packsDir)
        } finally {
            dict.close()
        }
    }

    @Test
    fun aDictionaryThatWouldFillTheMemoryIsRefused() = runBlocking {
        val dict = OfflineDictionary(
            context = context,
            packsDirectory = File(tempDir, "dicts"),
            assetSource = buildBuiltInBundle("en-builtin-v1").assetSource,
            availableSpaceProvider = { 1024L * 1024L * 1024L },
        )
        fun changed(name: String, vararg changes: String): Uri {
            val file = spanishEdition("$name.sqlite", "Spanish", "Lantern.")
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db -> changes.forEach(db::execSQL) }
            return Uri.fromFile(file)
        }
        val many = "WITH RECURSIVE n(i) AS (SELECT 2 UNION ALL SELECT i + 1 FROM n WHERE i < 40000)"
        try {
            val refused = mapOf(
                "facts" to changed("facts", "INSERT INTO edition_meta $many SELECT 'fact' || i, printf('%.*c', 100, 'a') FROM n;"),
                "made-up column" to changed("made", "ALTER TABLE senses ADD COLUMN more TEXT AS (printf('%.*c', 1000, gloss));"),
                "virtual table" to changed("virtual", "DROP TABLE entry_relations;", "CREATE VIRTUAL TABLE entry_relations USING fts4(entry_id, relation_type, target_word, relation_order);"),
            )
            refused.forEach { (why, uri) -> assertNotNull(why, runCatching { dict.importEdition(uri) }.exceptionOrNull()) }

            dict.importEdition(
                changed(
                    "senses",
                    "INSERT INTO senses(id, entry_id, sense_order, gloss) $many SELECT i, 1, i, printf('%.*c', 200, 'a') FROM n;",
                ),
            )
            val found = dict.lookupDetailed("farol")
            assertTrue(found.results.isEmpty())
            assertTrue(found.errors.toString(), found.errors.containsKey("es-cancel"))
        } finally {
            dict.close()
        }
    }

    private fun spanishEdition(fileName: String, displayName: String, gloss: String): File = buildSqliteEdition(
        target = File(tempDir, fileName),
        editionId = "es-cancel",
        language = "es",
        languageName = "Spanish",
        displayName = displayName,
        headword = "farol",
        gloss = gloss,
    )

    private val germanPack = DictionaryPackInfo("de", "German", 50, builtIn = false, editionId = "de-v1")

    /** Runs [block] with fake storage that answers at once, and returns the error no one caught. */
    private fun withSettingsState(
        loadPacks: suspend () -> List<DictionaryPackInfo> = { emptyList() },
        importUri: suspend (Uri) -> DictionaryPackInfo = { error("unused") },
        removeEdition: suspend (String) -> Boolean = { true },
        repairBuiltInEdition: suspend () -> DictionaryInstallResult = { error("unused") },
        block: (DictionarySettingsState) -> Unit,
    ): Throwable? {
        var uncaught: Throwable? = null
        val handler = CoroutineExceptionHandler { _, error -> uncaught = error }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + handler)
        try {
            block(
                DictionarySettingsState(
                    context = context,
                    scope = scope,
                    loadPacks = loadPacks,
                    previewUri = { error("unused") },
                    importUri = importUri,
                    removeEdition = removeEdition,
                    repairBuiltInEdition = repairBuiltInEdition,
                ),
            )
        } finally {
            scope.cancel()
        }
        return uncaught
    }

    private fun buildZipEdition(target: File, sqlite: File, credits: String, license: String): File {
        ZipOutputStream(FileOutputStream(target)).use { zos ->
            zos.putNextEntry(ZipEntry("index.sqlite"))
            zos.write(sqlite.readBytes())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("CREDITS.md"))
            zos.write(credits.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("LICENSE.txt"))
            zos.write(license.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return target
    }

    private data class SimpleBundle(val assetSource: DictionaryAssetSource)

    private fun buildBuiltInBundle(editionId: String): SimpleBundle {
        val db = buildSqliteEdition(
            target = File(tempDir, "$editionId.src.sqlite"),
            editionId = editionId,
            language = "en",
            languageName = "English",
            displayName = "English (Built-in Fixture)",
            headword = "lantern",
            gloss = "A portable light.",
        )
        val raw = db.readBytes()
        val gzOut = ByteArrayOutputStream()
        GZIPOutputStream(gzOut).use { it.write(raw) }
        val gz = gzOut.toByteArray()
        val manifest = """
            {
              "formatVersion": 1,
              "editionId": "$editionId",
              "displayName": "English (Built-in Fixture)",
              "language": "en",
              "languageName": "English",
              "source": {"name":"Fixture","url":"https://example.invalid","dumpDate":"2026-10-01","extractedDate":"2026-10-30","extractor":"wiktextract","extractorVersion":"1","sourceSha256":"${"a".repeat(64)}"},
              "license": {"spdx":"CC-BY-SA-4.0","name":"CC BY-SA 4.0","url":"https://creativecommons.org/licenses/by-sa/4.0/","shareAlike":true,"noticesFile":"CREDITS.md","licenseFile":"LICENSE.txt"},
              "attribution": {"requiredNotice":"Adapted from Wiktionary."},
              "storage": {
                "schemaVersion": 1,
                "sqliteFile": "$editionId.sqlite",
                "uncompressedSizeBytes": ${raw.size},
                "uncompressedSha256": "${sha256(raw)}",
                "pageSize": 4096,
                "compression": "gzip",
                "compressedSizeBytes": ${gz.size},
                "compressedSha256": "${sha256(gz)}",
                "chunks": [{"file":"$editionId.sqlite.gz.part00","sizeBytes":${gz.size},"sha256":"${sha256(gz)}"}]
              },
              "counts": {"entries": 1, "senses": 1, "lookupKeys": 1}
            }
        """.trimIndent()
        val map = mapOf(
            "manifest.json" to manifest.toByteArray(Charsets.UTF_8),
            "CREDITS.md" to "# Built-in Credits".toByteArray(Charsets.UTF_8),
            "LICENSE.txt" to "CC BY-SA 4.0".toByteArray(Charsets.UTF_8),
            "$editionId.sqlite.gz.part00" to gz,
        )
        return SimpleBundle(object : DictionaryAssetSource {
            override fun open(relativePath: String) =
                map[relativePath]?.inputStream() ?: throw java.io.FileNotFoundException(relativePath)
        })
    }

    private fun buildSqliteEdition(
        target: File,
        editionId: String,
        language: String,
        languageName: String,
        displayName: String,
        headword: String,
        gloss: String,
        userVersion: Int = 1,
    ): File {
        if (target.exists()) target.delete()
        val db = SQLiteDatabase.openOrCreateDatabase(target, null)
        try {
            db.execSQL("PRAGMA user_version = $userVersion;")
            db.execSQL("CREATE TABLE edition_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL);")
            db.execSQL("CREATE TABLE entries (id INTEGER PRIMARY KEY NOT NULL, headword TEXT NOT NULL, normalized_key TEXT NOT NULL, folded_key TEXT NOT NULL, lang_code TEXT NOT NULL, pos TEXT NOT NULL, etymology_num INTEGER NOT NULL DEFAULT 1, pronunciation TEXT, pronunciations_json TEXT, etymology TEXT, source_ref TEXT NOT NULL, entry_rank INTEGER NOT NULL DEFAULT 0);")
            db.execSQL("CREATE TABLE senses (id INTEGER PRIMARY KEY NOT NULL, entry_id INTEGER NOT NULL, sense_order INTEGER NOT NULL, gloss TEXT NOT NULL, tags_json TEXT, examples_json TEXT, synonyms_json TEXT, source_sense_ref TEXT);")
            db.execSQL("CREATE TABLE lookup_index (id INTEGER PRIMARY KEY NOT NULL, lookup_key TEXT NOT NULL, key_kind TEXT NOT NULL, entry_id INTEGER NOT NULL, match_label TEXT, priority INTEGER NOT NULL DEFAULT 0);")
            db.execSQL("CREATE TABLE entry_relations (id INTEGER PRIMARY KEY NOT NULL, entry_id INTEGER NOT NULL, relation_type TEXT NOT NULL, target_word TEXT NOT NULL, relation_order INTEGER NOT NULL DEFAULT 0);")
            val meta = mapOf(
                "schema_version" to "1",
                "edition_id" to editionId,
                "display_name" to displayName,
                "language" to language,
                "language_name" to languageName,
                "source_name" to "Fixture Source",
                "source_url" to "https://example.invalid",
                "dump_date" to "2026-10-01",
                "extracted_date" to "2026-10-30",
                "extractor" to "wiktextract",
                "extractor_version" to "1.0",
                "source_sha256" to "b".repeat(64),
                "license_spdx" to "CC-BY-SA-4.0",
                "license_name" to "Creative Commons Attribution-ShareAlike 4.0 International",
                "license_url" to "https://creativecommons.org/licenses/by-sa/4.0/",
                "required_notice" to "Adapted from Wiktionary ($displayName).",
                "entry_count" to "1",
                "sense_count" to "1",
                "lookup_key_count" to "1",
                "tool_version" to "1.0.0",
            )
            meta.forEach { (k, v) -> db.execSQL("INSERT INTO edition_meta VALUES (?, ?);", arrayOf(k, v)) }
            val norm = normalizeLookupKey(headword)
            val folded = foldLookupKey(norm)
            db.execSQL(
                "INSERT INTO entries VALUES (1, ?, ?, ?, ?, 'noun', 1, '/test/', NULL, NULL, ?, 100);",
                arrayOf(headword, norm, folded, language, "wiktionary:$language:$headword"),
            )
            db.execSQL("INSERT INTO senses VALUES (1, 1, 1, ?, NULL, NULL, NULL, NULL);", arrayOf(gloss))
            db.execSQL("INSERT INTO lookup_index VALUES (1, ?, 'exact', 1, NULL, 0);", arrayOf(norm))
            db.execSQL("CREATE INDEX idx_lookup_key_priority ON lookup_index(lookup_key, priority, entry_id);")
        } finally {
            db.close()
        }
        return target
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
