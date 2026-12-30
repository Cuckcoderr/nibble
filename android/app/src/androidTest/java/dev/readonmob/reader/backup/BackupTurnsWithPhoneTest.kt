package dev.readonmob.reader.backup

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.MainActivity
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.NoteEntity
import java.io.File
import java.security.MessageDigest
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Saves, compares and restores through the real app while the phone turns. Runs only on an emulator without notes. */
@RunWith(AndroidJUnit4::class)
class BackupTurnsWithPhoneTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as ReaderApplication
    private val book = "c".repeat(64)
    private val dir = File(app.cacheDir, "review-${System.nanoTime()}")
    @Volatile private var answer: File? = null
    private val picker = object : Instrumentation.ActivityMonitor() {
        override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? =
            if (intent.action == Intent.ACTION_OPEN_DOCUMENT || intent.action == Intent.ACTION_CREATE_DOCUMENT) {
                Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(Uri.fromFile(checkNotNull(answer))))
            } else null
    }

    /** The books that were here before. Null if the test is skipped, and then [end] must not touch anything. */
    private var booksBefore: Set<String>? = null

    @Before fun start() {
        assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish") && runBlocking { app.database.readerDao().allNotes().isEmpty() })
        booksBefore = runBlocking { app.database.readerDao().bookIds() }.toSet()
        dir.mkdirs(); instrumentation.addMonitor(picker)
        runBlocking { app.database.readerDao().addBook(BookEntity(book, "Invented Book", "Nobody", 5000, 1000L)) }
    }

    @After fun end() {
        val keep = booksBefore ?: return
        instrumentation.removeMonitor(picker)
        val rest = System.currentTimeMillis() + 60_000
        while (app.backupSession.busy && System.currentTimeMillis() < rest) Thread.sleep(50)
        val added = runBlocking { app.database.readerDao().bookIds() } - keep
        app.database.openHelper.writableDatabase.apply {
            execSQL("DELETE FROM notes")
            added.forEach { execSQL("DELETE FROM books WHERE id = ?", arrayOf(it)) }
        }
        dir.deleteRecursively()
    }

    private fun words(): String = ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
        .fetchSemanticsNodes().joinToString(" / ") { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { it.text } }
    private fun seen(text: String) = ui.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun wait(text: String, millis: Long = 15_000) = try { ui.waitUntil(millis) { seen(text) } } catch (e: Throwable) { throw AssertionError("No \"$text\" on: ${words()}", e) }
    private fun tapDescription(text: String) = ui.onAllNodes(SemanticsMatcher("named $text") { n ->
        SemanticsActions.OnClick in n.config && (n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }).any { it.contains(text) }
    }).onLast().performClick()

    private fun openBackup() {
        ui.waitUntil(20_000) { ui.onAllNodes(isRoot()).fetchSemanticsNodes().isNotEmpty() && runCatching { tapDescription("Profile") }.isSuccess }
        ui.waitUntil(15_000) { runCatching { tapDescription("Settings") }.isSuccess }
        wait("Keep a copy of your library")
        tapDescription("Keep a copy of your library")
        wait("Bring back a copy")
    }

    private fun archive(notes: Int): File = File(dir, "copy.zip").also { zip ->
        val dao = app.database.readerDao()
        runBlocking {
            repeat(notes) { i -> dao.addNote(NoteEntity("%08d-0000-4000-8000-000000000000".format(i), book, i % 4000, i % 4000 + 1, "w", "old $i", 1L, 2L)) }
            app.backupManager.exportBackupToFile(zip, false)
        }
        app.database.openHelper.writableDatabase.execSQL("delete from notes")
    }

    @Test
    fun theComparisonAndTheChoiceStayWhenThePhoneTurns() {
        val zip = archive(3); answer = zip
        runBlocking { app.database.readerDao().addNote(NoteEntity("00000000-0000-4000-8000-000000000000", book, 0, 1, "w", "mine", 1L, 9L)) }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openBackup(); tapDescription("Choose a backup file"); wait("One note is different")
            tapDescription("The copy's notes")
            scenario.recreate(); wait("One note is different")
            ui.onNode(SemanticsMatcher("the copy") { n -> n.config.getOrNull(SemanticsProperties.Selected) == true }).assertTextContains("The copy's notes")
            tapDescription("Bring back"); wait("Your copy is back.")
            assertTrue(app.backupSession.status.orEmpty().startsWith("Restored 1 book"))
        }
        assertEquals("old 0", runBlocking { app.database.readerDao().note("00000000-0000-4000-8000-000000000000") }?.body)
    }

    @Test
    fun aSaveOfSeveralBooksIsWholeAndSaysSoAfterThePhoneTurned() {
        val made = (1..10).map { n ->
            val bytes = Random(n).nextBytes(20 shl 20)
            val id = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            File(app.filesDir, "library/books/$id").apply { mkdirs() }.resolve("book.epub").writeBytes(bytes)
            runBlocking { app.database.readerDao().addBook(BookEntity(id, "Invented $n", "Nobody", 5000, 1000L)) }; id
        }
        val target = File(dir, "saved.zip"); answer = target
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                openBackup(); tapDescription("Save"); wait("Saving")
                ui.waitUntil(20_000) { target.length() > 5_000_000 }
                scenario.recreate()
                wait("Backup saved.", 90_000)
                assertEquals("Backup saved (11 books, 10 EPUBs).", app.backupSession.status)
                runBlocking { app.backupManager.previewBackupFromFile(target).also { assertEquals(10, it.stagedEpubs.size) }.discard() }
            }
        } finally { made.forEach { File(app.filesDir, "library/books/$it").deleteRecursively() } }
    }

    @Test
    fun aRestoreGoesOnAndSaysSoAfterThePhoneTurned() {
        answer = archive(4000)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openBackup(); tapDescription("Choose a backup file"); wait("What will happen", 60_000)
            tapDescription("Bring back"); scenario.recreate()
            wait("Your copy is back.", 60_000)
            assertEquals("Restored 1 book (0 EPUBs, 4000 notes).", app.backupSession.status)
            assertEquals(4000, runBlocking { app.database.readerDao().allNotes().size })
        }
    }

    @Test
    fun aRestoreGoesOnAfterTheReaderLeavesTheApp() {
        answer = archive(4000)
        ActivityScenario.launch(MainActivity::class.java).use {
            openBackup(); tapDescription("Choose a backup file"); wait("What will happen", 60_000); tapDescription("Bring back")
        }
        val end = System.currentTimeMillis() + 60_000
        while (app.backupSession.busy && System.currentTimeMillis() < end) Thread.sleep(50)
        assertEquals("Restored 1 book (0 EPUBs, 4000 notes).", app.backupSession.status)
        assertNull(app.backupSession.pendingPreview)
    }

    @Test
    fun aCheckedFileIsNotCalledASave() {
        val good = archive(4000)
        val bad = File(dir, "bad.zip").apply { writeText("not a zip") }
        ActivityScenario.launch(MainActivity::class.java).use {
            openBackup(); answer = bad; tapDescription("Choose a backup file"); wait("This file is not a valid Nibble backup.")
            answer = good; tapDescription("Choose a backup file"); wait("Checking backup file"); assertFalse(seen("Saving"))
            wait("What will happen", 60_000); tapDescription("Close"); wait("Bring back a copy")
            assertFalse(words(), seen("not a valid") || seen("Checking"))
        }
    }
}
