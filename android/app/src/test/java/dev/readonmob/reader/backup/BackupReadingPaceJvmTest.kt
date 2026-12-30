package dev.readonmob.reader.backup

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.text.ReadingPace
import dev.readonmob.reader.text.TextReaderState
import dev.readonmob.reader.text.TextReaderViewModel
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class BackupReadingPaceJvmTest {
    private class SimulatedCrash : Error("Simulated crash")

    private lateinit var app: Application
    private lateinit var rootDir: File
    private lateinit var sourceDb: ReaderDatabase
    private lateinit var targetDb: ReaderDatabase
    private lateinit var sourcePrefs: SharedPreferences
    private lateinit var targetPrefs: SharedPreferences

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Default)
        app = RuntimeEnvironment.getApplication()
        rootDir = File(app.cacheDir, "backup-pace-${UUID.randomUUID()}").apply { check(mkdirs()) }
        sourceDb = Room.inMemoryDatabaseBuilder(app, ReaderDatabase::class.java).allowMainThreadQueries().build()
        targetDb = Room.inMemoryDatabaseBuilder(app, ReaderDatabase::class.java).allowMainThreadQueries().build()
        sourcePrefs = app.getSharedPreferences("pace-src-${UUID.randomUUID()}", Context.MODE_PRIVATE).apply { edit().clear().commit() }
        targetPrefs = app.getSharedPreferences("pace-dst-${UUID.randomUUID()}", Context.MODE_PRIVATE).apply { edit().clear().commit() }
    }

    @After
    fun tearDown() {
        sourceDb.close()
        targetDb.close()
        sourcePrefs.edit().clear().commit()
        targetPrefs.edit().clear().commit()
        rootDir.deleteRecursively()
        Dispatchers.resetMain()
    }

    @Test
    fun exportAndRestoreToEmptyPhoneAndIdempotentRepeatRestore() = runBlocking {
        // Without a learned speed, observed_wpm is not written to the manifest.
        val unlearnedArchive = File(rootDir, "unlearned.zip")
        manager(sourceDb, sourcePrefs, "src-none").exportBackupToFile(unlearnedArchive, includeEpubs = false)
        assertFalse(manifestSettings(unlearnedArchive).has(ReadingPace.KEY))

        // With a learned speed, export writes it and restore applies it to an empty phone without preview clutter.
        sourcePrefs.edit().putFloat(ReadingPace.KEY, 175.5f).commit()
        val archive = File(rootDir, "learned.zip")
        manager(sourceDb, sourcePrefs, "src-learned").exportBackupToFile(archive, includeEpubs = false)
        assertEquals(175.5, manifestSettings(archive).getDouble(ReadingPace.KEY), 0.01)

        val dstMgr = manager(targetDb, targetPrefs, "dst-empty")
        val preview = dstMgr.previewBackupFromFile(archive)
        assertTrue(preview.summary.settingsChanges.none { it.contains("speed", ignoreCase = true) || it.contains("175") })
        dstMgr.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING)
        assertTrue(targetPrefs.contains(ReadingPace.KEY))
        assertEquals(175.5, ReadingPace.saved(targetPrefs), 0.01)

        // Restoring a second time leaves the speed unchanged.
        dstMgr.applyRestore(dstMgr.previewBackupFromFile(archive), RestoreConflictChoice.USE_BACKUP)
        assertEquals(175.5, ReadingPace.saved(targetPrefs), 0.01)
    }

    @Test
    fun phoneWithOwnSpeedKeepsItUnderBothConflictChoices() = runBlocking {
        sourcePrefs.edit().putFloat(ReadingPace.KEY, 160f).commit()
        val archive = File(rootDir, "pace-160.zip")
        manager(sourceDb, sourcePrefs, "src-160").exportBackupToFile(archive, includeEpubs = false)

        targetPrefs.edit().putFloat(ReadingPace.KEY, 310f).commit()
        val dstMgr = manager(targetDb, targetPrefs, "dst-310")
        for (choice in RestoreConflictChoice.entries) {
            dstMgr.applyRestore(dstMgr.previewBackupFromFile(archive), choice)
            assertEquals(310.0, ReadingPace.saved(targetPrefs), 0.01)
        }
    }

    @Test
    fun oldBackupWithoutKeyAndBadValuesRestoreCleanlyWithoutSettingSpeed() = runBlocking {
        val dstMgr = manager(targetDb, targetPrefs, "dst-bad")
        val oldArchive = writeSettingsArchive("old.zip", """{"dark": false}""")
        dstMgr.applyRestore(dstMgr.previewBackupFromFile(oldArchive), RestoreConflictChoice.USE_BACKUP)
        assertFalse(targetPrefs.contains(ReadingPace.KEY))

        val badValues = listOf("\"fast\"", "null", "0", "99.9", "500.1", "9999", "true")
        badValues.forEachIndexed { index, raw ->
            val bad = writeSettingsArchive("bad-$index.zip", """{"observed_wpm": $raw}""")
            dstMgr.applyRestore(dstMgr.previewBackupFromFile(bad), RestoreConflictChoice.USE_BACKUP)
            assertFalse("Bad value $raw must be ignored", targetPrefs.contains(ReadingPace.KEY))
        }
        assertNull(BackupSettingsCodec.fromJson(JSONObject(mapOf(ReadingPace.KEY to Double.NaN))).observedWpm)
        assertNull(BackupSettingsCodec.fromJson(JSONObject(mapOf(ReadingPace.KEY to Double.POSITIVE_INFINITY))).observedWpm)
    }

    @Test
    fun interruptedRestoreFinishedAtNextStartBringsSpeed() = runBlocking {
        sourcePrefs.edit().putFloat(ReadingPace.KEY, 185f).commit()
        val archive = File(rootDir, "interrupted.zip")
        manager(sourceDb, sourcePrefs, "src-int").exportBackupToFile(archive, includeEpubs = false)

        val crashHooks = object : RestoreTestHooks {
            override suspend fun afterFilePublishBeforeSettingsApply(txDir: File) {
                throw SimulatedCrash()
            }
        }
        val crashedMgr = manager(targetDb, targetPrefs, "dst-int", hooks = crashHooks)
        assertTrue(runCatching { crashedMgr.applyRestore(crashedMgr.previewBackupFromFile(archive), RestoreConflictChoice.USE_BACKUP) }.exceptionOrNull() is SimulatedCrash)
        assertFalse(targetPrefs.contains(ReadingPace.KEY))

        val nextStartMgr = manager(targetDb, targetPrefs, "dst-int")
        nextStartMgr.recoverInterruptedRestores()
        assertTrue(targetPrefs.contains(ReadingPace.KEY))
        assertEquals(185.0, ReadingPace.saved(targetPrefs), 0.01)
    }

    @Test
    fun openAppUsesRestoredSpeedOnNextOpenedBookWithoutStartingFromDefault() = runBlocking {
        // Create TextReaderViewModel BEFORE the restore while targetPrefs has no learned speed (starts at 240).
        var now = 1_000L
        val book = seedIndexedBook(targetDb, sentenceCount = 4, wordsPerSentence = 20)
        targetPrefs.edit().putInt("word_limit", 40).commit()
        val reader = TextReaderViewModel.createForTest(
            application = app,
            savedState = SavedStateHandle(),
            dao = targetDb.readerDao(),
            indexDirectoryFor = { id -> File(rootDir, "idx/$id") },
            preferences = targetPrefs,
            clock = { now },
        )

        // Restore a backup carrying a learned speed of 140 WPM into the same running app.
        sourcePrefs.edit().putFloat(ReadingPace.KEY, 140f).commit()
        val archive = File(rootDir, "pace-140.zip")
        manager(sourceDb, sourcePrefs, "src-140").exportBackupToFile(archive, includeEpubs = false)
        val dstMgr = manager(targetDb, targetPrefs, "dst-live")
        dstMgr.applyRestore(dstMgr.previewBackupFromFile(archive), RestoreConflictChoice.USE_BACKUP)
        assertEquals(140.0, ReadingPace.saved(targetPrefs), 0.01)

        // Open a book and read 40 words in 20 s (120 WPM). Starting from 140 stays near 139, never near 222..234.
        reader.open(book.id)
        withTimeout(5_000) { reader.state.first { it is TextReaderState.Ready } }
        now += 20_000L
        reader.next()
        withTimeout(5_000) { reader.state.first { it is TextReaderState.Ready && it.current.startWord == 40 } }
        val updated = ReadingPace.saved(targetPrefs)
        assertTrue("Expected pace updated from 140 (< 145), got $updated", updated < 145.0)
        assertTrue("Expected pace updated toward 120 (> 120), got $updated", updated > 120.0)
        reader.close()
    }

    private fun manager(
        db: ReaderDatabase,
        prefs: SharedPreferences,
        libName: String,
        hooks: RestoreTestHooks = RestoreTestHooks.None,
    ) = LocalBackupManager(
        context = app,
        database = db,
        preferences = prefs,
        libraryDirectory = File(rootDir, libName),
        hooks = hooks,
        noteRead = AtomicBoolean(),
    )

    private fun manifestSettings(archive: File): JSONObject = ZipFile(archive).use { zip ->
        val text = zip.getInputStream(zip.getEntry("manifest.json")).bufferedReader().readText()
        JSONObject(text).getJSONObject("settings")
    }

    private fun writeSettingsArchive(name: String, settingsJson: String): File = File(rootDir, name).also { file ->
        val manifest = """
            {
              "format": "readonmob.local-backup",
              "version": 1,
              "books": [], "readingRuns": [], "readWordRanges": [], "notes": [], "includedEpubs": [],
              "settings": $settingsJson
            }
        """.trimIndent()
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifest.toByteArray())
            zip.closeEntry()
        }
    }

    private suspend fun seedIndexedBook(db: ReaderDatabase, sentenceCount: Int, wordsPerSentence: Int): BookEntity {
        val bookId = UUID.randomUUID().toString().replace("-", "").repeat(2)
        val totalWords = sentenceCount * wordsPerSentence
        val bookDir = File(rootDir, "idx/$bookId").apply { check(mkdirs()) }
        val text = StringBuilder()
        val wordOffsets = JSONArray()
        val sentenceEnds = JSONArray()
        for (s in 0 until sentenceCount) {
            if (s > 0) text.append(' ')
            for (w in 0 until wordsPerSentence) {
                if (w > 0) text.append(' ')
                val start = text.length
                text.append(if (w == 0) "Sentence${s + 1}" else "word${w + 1}")
                wordOffsets.put(JSONArray().put(start).put(text.length))
            }
            text.append('.')
            sentenceEnds.put(text.length)
        }
        val block = JSONObject().put("kind", "paragraph").put("text", text.toString()).put("wordStart", 0)
            .put("wordOffsets", wordOffsets).put("sentenceEnds", sentenceEnds)
        File(bookDir, "section-0.json").writeText(JSONArray().put(block).toString())
        val section = JSONObject().put("title", "Chapter 1").put("wordStart", 0).put("wordCount", totalWords).put("blocks", "section-0.json")
        File(bookDir, "index.json").writeText(JSONObject().put("version", 1).put("sections", JSONArray().put(section)).toString())
        return BookEntity(bookId, "Pace Fixture", "Author", totalWords, 1_000L).also { db.readerDao().addBook(it) }
    }
}
