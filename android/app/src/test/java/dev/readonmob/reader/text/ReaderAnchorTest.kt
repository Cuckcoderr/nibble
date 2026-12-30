package dev.readonmob.reader.text

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.epub.EpubImporter
import dev.readonmob.reader.numberedSentence
import dev.readonmob.reader.textEpub
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class ReaderAnchorTest {
    @Test
    fun lateAnchorSettlePersistsExactVisibleWordRangesWithoutPhantomPrefixInDatabase() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val application = context.applicationContext as Application
        val testId = "reader"
        val dir = File(context.cacheDir, testId).apply { check(mkdirs()) }
        val db = ReaderDatabase.open(context, "$testId.db")
        val dao = db.readerDao()
        val importer = EpubImporter(context, dao, File(dir, "library"))
        val prefs = context.getSharedPreferences(testId, Context.MODE_PRIVATE)
        var now = 10_000L

        try {
            // Single 120-word sentence stays on one scrollable slide so word 92 sits late inside slide 0..120.
            val longSentence = (0 until 120).joinToString(" ") { i -> if (i == 92) "beaconanchor" else "token$i" } + "."
            val chapterTwo = numberedSentence("afterward", 14)
            val epub = textEpub(
                dir,
                "long-exact.epub",
                "Long Exact Book",
                listOf("Chapter 1" to "<p>$longSentence</p>", "Chapter 2" to "<p>$chapterTwo</p>"),
            )
            importer.importBook(Uri.fromFile(epub)) {}
            val book = dao.observeBooks().first().single()

            val vm = TextReaderViewModel.createForTest(
                application = application,
                savedState = SavedStateHandle(),
                dao = dao,
                indexDirectoryFor = importer::indexDirectory,
                preferences = prefs,
                clock = { now },
            )
            vm.openAtWord(book.id, wordOffset = 92)
            val ready = withTimeout(5_000) { vm.state.first { it is TextReaderState.Ready } as TextReaderState.Ready }
            val host = requireNotNull(ready.timerHost)
            val token = host.attachHost()
            host.setUiVisible(token, true)
            host.updateExposedWordRanges(ready.passageId, listOf(WordRange(88, 114)))
            vm.onScrollExposure(26f / 120f)
            host.onPassageSettled(token, ready.passageId)

            // Non-length font reflow must not add credit.
            vm.applySettings(ready.settings.copy(fontSize = 18))
            withTimeout(5_000) {
                vm.state.first { it is TextReaderState.Ready && it.settings.fontSize == 18 }
            }

            // Read 26 visible words long enough to qualify, then move to Chapter 2.
            now += 5_000L
            vm.next()
            withTimeout(5_000) {
                vm.state.first { it is TextReaderState.Ready && it.chapterIndex == 1 }
            }

            val runId = dao.readingRuns(book.id).single().id
            val credited = dao.wordCredit(runId).map { WordRange(it.startWord, it.endWordExclusive) }
            assertEquals(listOf(WordRange(88, 114)), credited)
            assertEquals(26, dao.creditedWordCount(runId))
            host.detachHost(token)
            vm.close()
        } finally {
            db.close()
            application.deleteDatabase("$testId.db")
            application.deleteSharedPreferences(testId)
            dir.deleteRecursively()
        }
    }

    @Test
    fun viewModelPersistsTipDismissalExposesAnchorWordAndPreservesQualifiedPreview() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val application = context.applicationContext as Application
        val testId = "reader"
        val dir = File(context.cacheDir, testId).apply { check(mkdirs()) }
        val db = ReaderDatabase.open(context, "$testId.db")
        val dao = db.readerDao()
        val importer = EpubImporter(context, dao, File(dir, "library"))
        val prefs = context.getSharedPreferences(testId, Context.MODE_PRIVATE)
        var now = 10_000L

        try {
            val ch1 = (1..6).joinToString(" ") { numberedSentence("first$it", 14) }
            val ch2 = (1..6).joinToString(" ") { numberedSentence("second$it", 14) }
            val epub = textEpub(
                dir,
                "cues.epub",
                "Harbor Tales",
                listOf("Lantern Watch" to "<p>$ch1</p>", "Harbor Dawn" to "<p>$ch2</p>"),
            )
            importer.importBook(Uri.fromFile(epub)) {}
            val book = dao.observeBooks().first().single()

            val vm = TextReaderViewModel.createForTest(
                application = application,
                savedState = SavedStateHandle(),
                dao = dao,
                indexDirectoryFor = importer::indexDirectory,
                preferences = prefs,
                clock = { now },
            )
            vm.open(book.id)
            val opened = withTimeout(5_000) { vm.state.first { it is TextReaderState.Ready } as TextReaderState.Ready }
            assertTrue(opened.showNavigationTip)
            assertEquals(0, opened.anchorWord)
            assertFalse(ReaderNavigationTipPreferences.isDismissed(prefs))

            // Blocked backward move at start of book must NOT dismiss the tip.
            vm.previous()
            val afterBlockedPrev = vm.state.value as TextReaderState.Ready
            assertTrue(afterBlockedPrev.showNavigationTip)
            assertFalse(ReaderNavigationTipPreferences.isDismissed(prefs))

            // Successful forward turn dismisses the tip and persists dismissal locally.
            vm.next()
            val slide1 = withTimeout(5_000) {
                vm.state.first { it is TextReaderState.Ready && it.current.startWord != opened.current.startWord } as TextReaderState.Ready
            }
            val savedWord = requireNotNull(slide1.current.startWord)
            assertFalse(slide1.showNavigationTip)
            assertEquals(savedWord, slide1.anchorWord)
            assertTrue(ReaderNavigationTipPreferences.isDismissed(prefs))

            // Reopening in a new ViewModel keeps the tip dismissed. "Your place" waits for a return from a preview.
            vm.close()
            val reopened = TextReaderViewModel.createForTest(
                application = application,
                savedState = SavedStateHandle(),
                dao = dao,
                indexDirectoryFor = importer::indexDirectory,
                preferences = prefs,
                clock = { now },
            )
            reopened.open(book.id)
            val resumed = withTimeout(5_000) {
                reopened.state.first { it is TextReaderState.Ready } as TextReaderState.Ready
            }
            assertFalse(resumed.showNavigationTip)
            assertFalse(resumed.showYourPlaceCue)
            assertEquals(savedWord, resumed.anchorWord)

            // Previewing another chapter preserves savedWord; Return restores anchorWord and cue.
            reopened.openChapter(1)
            val preview = withTimeout(5_000) {
                reopened.state.first { it is TextReaderState.Ready && it.isPreview } as TextReaderState.Ready
            }
            assertEquals(savedWord, dao.readingRuns(book.id).single().resumeWord)
            reopened.returnToSavedPlace()
            val returned = withTimeout(5_000) {
                reopened.state.first { it is TextReaderState.Ready && !it.isPreview } as TextReaderState.Ready
            }
            assertEquals(savedWord, returned.anchorWord)
            assertTrue(returned.showYourPlaceCue)

            // Qualified read while previewing still advances the saved place out of preview.
            reopened.openChapter(1)
            val previewCh2 = withTimeout(5_000) {
                reopened.state.first { it is TextReaderState.Ready && it.isPreview } as TextReaderState.Ready
            }
            now += 20_000L
            reopened.next()
            val adopted = withTimeout(5_000) {
                reopened.state.first {
                    it is TextReaderState.Ready && it.current.startWord != previewCh2.current.startWord
                } as TextReaderState.Ready
            }
            assertFalse(adopted.isPreview)
            assertEquals(adopted.current.startWord, dao.readingRuns(book.id).single().resumeWord)
            reopened.close()
        } finally {
            db.close()
            application.deleteDatabase("$testId.db")
            application.deleteSharedPreferences(testId)
            dir.deleteRecursively()
        }
    }
}
