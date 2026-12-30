package dev.readonmob.reader.text

import android.app.Application
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.AnnotationStore
import dev.readonmob.reader.data.BookmarkEntity
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.epub.EpubImporter
import dev.readonmob.reader.notes.AnnotationsViewModel
import dev.readonmob.reader.numberedSentence
import dev.readonmob.reader.readerColorScheme
import dev.readonmob.reader.swipeToBin
import dev.readonmob.reader.textEpub
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

private val BOOK = "a".repeat(64)

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
internal class ChaptersScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun show(
        state: TextReaderState.Ready,
        bookmarks: () -> List<BookmarkEntity> = { emptyList() },
        onChapter: (Int) -> Unit = {},
        onBookmark: (Int) -> Unit = {},
        onDelete: (String) -> Unit = {},
        onRestore: (BookmarkEntity) -> Unit = {},
        sentenceAt: suspend (Int) -> String? = { null },
    ) = composeRule.setContent { Screen(state, bookmarks(), onChapter, onBookmark, onDelete, onRestore, sentenceAt) }

    @Composable
    private fun Screen(
        state: TextReaderState.Ready,
        bookmarks: List<BookmarkEntity>,
        onChapter: (Int) -> Unit = {},
        onBookmark: (Int) -> Unit = {},
        onDelete: (String) -> Unit = {},
        onRestore: (BookmarkEntity) -> Unit = {},
        sentenceAt: suspend (Int) -> String? = { null },
        dark: Boolean = false,
    ) = MaterialTheme(colorScheme = readerColorScheme(dark = dark)) {
        ChaptersScreen(state, bookmarks, sentenceAt, {}, onChapter, onBookmark, onDelete, onRestore, {}, {})
    }

    private fun ready(title: String, chapters: List<TextChapter>, page: Int = 0, saved: Int = 0) = TextReaderState.Ready(
        bookId = "a".repeat(64), bookTitle = title, chapters = chapters, chapterIndex = page, previous = null,
        current = TextSlide(listOf(TextParagraph("Opening passage.")), 0, 2), next = null, canGoBack = false, canGoForward = true,
        settings = ReaderSettings(), isPreview = false, savedChapterIndex = saved,
    )

    @Test
    fun opensAtTheSavedChapterAndMarksThePageChapterApart() {
        val chapters = (0 until 60).map { TextChapter(it, "Journey Part ${it + 1}", wordStart = it * 460, wordCount = 460, blocksFile = "section-$it.json") }
        var opened: Int? = null
        show(ready("Long Voyage", chapters, page = 32, saved = 30), onChapter = { opened = it })

        val saved = "31. Journey Part 31, your place, 2 minutes"
        composeRule.onNodeWithContentDescription(saved).assertIsDisplayed()
        composeRule.onNode(hasContentDescription("33. Journey Part 33, 2 minutes") and isSelected()).assertIsDisplayed()
        composeRule.onNode(hasContentDescription(saved) and isSelected()).assertDoesNotExist()

        composeRule.onNodeWithContentDescription(saved).performClick()
        assertEquals(30, opened)
    }

    @Test
    fun aLowWindowOpensWithTheSavedChapterInView() {
        val chapters = List(12) { TextChapter(it, "Watch $it", it * 10, 10, "section-$it.json") }
        composeRule.setContent { Box(Modifier.requiredHeight(300.dp)) { Screen(ready("River Notes", chapters, page = 8, saved = 8), emptyList()) } }
        composeRule.onNodeWithContentDescription("your place", substring = true).assertIsDisplayed()
    }

    /** The words once stayed black on the dark page. */
    @Test
    fun bookmarksTakeTheInkOfTheDarkPage() {
        val chapters = listOf(TextChapter(0, "One", 0, 10, "section-0.json"))
        val bookmark = BookmarkEntity("11111111-1111-1111-1111-111111111111", BOOK, 4, "The lantern glowed", 1_000L)
        composeRule.setContent { Screen(ready("River Notes", chapters), listOf(bookmark), dark = true) }
        composeRule.onNodeWithText("Bookmarks").performClick()
        val ink = readerColorScheme(dark = true).onSurface
        for (words in listOf("The lantern glowed", "Back to your place")) {
            val layouts = mutableListOf<TextLayoutResult>()
            composeRule.onNodeWithText(words, useUnmergedTree = true).fetchSemanticsNode()
                .config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            assertEquals(words, ink, layouts.single().layoutInput.style.color)
        }
    }

    @Test
    fun noBookmarksSaysHowToKeepOne() {
        show(ready("River Notes", listOf(TextChapter(0, "One", 0, 10, "section-0.json"))))
        composeRule.onNodeWithText("Bookmarks").performClick()
        composeRule.onNodeWithText("Tap the bookmark on any passage to keep it here.").assertIsDisplayed()
        composeRule.onNodeWithText("Back to your place").assertIsDisplayed()
    }

    @Test
    fun largeTextWrapsNamesAndKeepsMinutesBelowThem() {
        val chapters = List(30) { TextChapter(it, "The long watch over the northern sea ${it + 1}", it * 460, 460, "section-$it.json") }
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                Box(Modifier.requiredSize(320.dp, 700.dp)) { Screen(ready("Long Voyage", chapters), emptyList()) }
            }
        }
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(8)
        val names = listOf(9, 10).map { bounds("The long watch over the northern sea $it") }
        assertEquals("The names of chapters 9 and 10", names[0].left.value, names[1].left.value, 0.5f)
        val number = bounds("10")
        // The number's box is as wide as the column, so the words in it are measured.
        val layouts = mutableListOf<TextLayoutResult>()
        composeRule.onNodeWithText("10", useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val inked = number.left + with(composeRule.density) { layouts.single().getLineRight(0).toDp() }
        assertTrue("Chapter 10 has ${names[1].left - inked} to its name", names[1].left - inked >= 8.dp)
        assertTrue("A long name takes two lines", names[1].bottom - names[1].top > 60.dp)
        val minutes = composeRule.onAllNodesWithText("2 min", useUnmergedTree = true).onFirst().getUnclippedBoundsInRoot()
        assertTrue("The minutes stay in one line", minutes.bottom - minutes.top < 60.dp)
        assertEquals("The minutes align with the chapter names", names[0].left.value, minutes.left.value, 0.5f)
    }

    @Test
    fun normalTextKeepsTheNameWhereThePictureHasIt() {
        composeRule.setContent { Screen(ready("Long Voyage", List(30) { TextChapter(it, "Watch ${it + 1}", it * 10, 10, "section-$it.json") }), emptyList()) }
        // 22 before the row, 14 in it and 36 for the number.
        assertEquals(72f, bounds("Watch 1").left.value, 0.5f)
    }

    private fun bounds(text: String) = composeRule.onNodeWithText(text, useUnmergedTree = true).getUnclippedBoundsInRoot()

    @Test
    fun roomBackedRapidDeleteAndUndoPreservesExactRecordsOrderAndNoDuplicates() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val application = context.applicationContext as Application
        val testId = "bookmarks-undo-${UUID.randomUUID()}"
        val dir = File(context.cacheDir, testId).apply { check(mkdirs()) }
        val db = ReaderDatabase.open(context, "$testId.db")
        try {
            val dao = db.readerDao()
            val importer = EpubImporter(context, dao, File(dir, "library"))
            val body = (1..8).joinToString(" ") { numberedSentence("part$it", 10) }
            val epub = textEpub(dir, "bm.epub", "Bookmark Book", listOf("One" to "<p>$body</p>"))
            importer.importBook(Uri.fromFile(epub)) {}
            val book = dao.observeBooks().first().single()

            val bm1 = BookmarkEntity("11111111-1111-1111-1111-111111111111", book.id, 5, "First spot", 1_000L)
            val bm2 = BookmarkEntity("22222222-2222-2222-2222-222222222222", book.id, 25, "Second spot", 2_000L)
            val bm3 = BookmarkEntity("33333333-3333-3333-3333-333333333333", book.id, 45, null, 3_000L)
            dao.addBookmark(bm1)
            dao.addBookmark(bm2)
            dao.addBookmark(bm3)

            val vm = AnnotationsViewModel.createForTest(application, dao, AnnotationStore(db))

            // The original list also matches the expected final state. Wait for every queued write.
            val scopeJob = vm.viewModelScope.coroutineContext.job
            val subscriptions = scopeJob.children.toSet()
            vm.deleteBookmark(bm2.id)
            vm.restoreBookmark(bm2)
            vm.deleteBookmark(bm2.id)
            vm.restoreBookmark(bm2)
            vm.restoreBookmark(bm2)

            withTimeout(5_000) {
                scopeJob.children.filterNot { it in subscriptions }.toList().joinAll()
            }
            assertEquals(listOf(bm1, bm2, bm3), dao.bookmarks(book.id))
        } finally {
            db.close()
            application.deleteDatabase("$testId.db")
            dir.deleteRecursively()
        }
    }

    @Test
    fun aBookmarkShowsItsSentenceOpensItAndDeletesWithUndoInItsRow() {
        val first = BookmarkEntity("11111111-1111-1111-1111-111111111111", BOOK, 24, "The lantern glowed", 1_000L)
        val second = BookmarkEntity("22222222-2222-2222-2222-222222222222", BOOK, 142, null, 2_000L)
        val chapters = listOf(
            TextChapter(0, "Opening", wordStart = 0, wordCount = 100, blocksFile = "section-0.json"),
            TextChapter(2, null, wordStart = 100, wordCount = 100, blocksFile = "section-2.json"),
        )
        var bookmarks by mutableStateOf(listOf(first, second))
        val opened = mutableListOf<Int>()
        val restored = mutableListOf<BookmarkEntity>()
        show(
            ready("Harbor Stories", chapters), { bookmarks }, onBookmark = { opened += it },
            onDelete = { id -> bookmarks = bookmarks.filterNot { it.id == id } },
            onRestore = { restored += it; bookmarks = (bookmarks + it).sortedBy(BookmarkEntity::wordOffset) },
            sentenceAt = { if (it == 24) "The lantern glowed steadily over the harbor wall." else null },
        )

        composeRule.onNodeWithText("Bookmarks").performClick()
        // Once under the bookmark and once under Back to your place.
        composeRule.onAllNodesWithText("1. Opening").assertCountEquals(2)
        composeRule.onNodeWithText("Chapter 3").assertIsDisplayed()
        composeRule.onNodeWithText("The lantern glowed steadily over the harbor wall.").performClick()
        assertEquals(listOf(24), opened)

        composeRule.onNodeWithText("Chapter 3").swipeToBin()
        composeRule.onNodeWithContentDescription("Remove bookmark in Chapter 3").performClick()
        composeRule.onNodeWithText("Bookmark removed.").assertIsDisplayed()
        composeRule.onNodeWithText("The lantern glowed steadily over the harbor wall.").assertIsDisplayed()
        assertEquals(listOf(first), bookmarks)
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.onNodeWithText("Chapter 3").assertIsDisplayed()
        composeRule.onNodeWithText("Bookmark removed.").assertDoesNotExist()
        assertEquals(listOf(second), restored)
        assertEquals(listOf(first, second), bookmarks)
        assertEquals(listOf(24), opened)
    }

    @Test
    fun aTurnedPhoneKeepsTheTabAndUndoAtLargeText() {
        val restoration = StateRestorationTester(composeRule)
        val bookmark = BookmarkEntity("33333333-3333-3333-3333-333333333333", BOOK, 33, "Long words that stay readable.", 9_999L)
        val chapters = listOf(TextChapter(0, "A Very Long Chapter Heading Describing The Crossing Over The Northern Sea", 0, 100, "section-0.json"))
        var bookmarks by mutableStateOf(listOf(bookmark))
        restoration.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                Screen(
                    ready("A Long Book Title That Has To End In Dots", chapters), bookmarks,
                    onDelete = { bookmarks = emptyList() }, onRestore = { bookmarks = listOf(it) },
                )
            }
        }
        composeRule.onNodeWithText("Bookmarks").performClick()
        composeRule.onNodeWithText("Long words that stay readable.").swipeToBin()
        composeRule.onNodeWithContentDescription("Remove bookmark", substring = true).performClick()
        composeRule.onNodeWithText("Undo").assertIsDisplayed()

        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("Undo").assertIsDisplayed().performClick()
        assertEquals(listOf(bookmark), bookmarks)
        composeRule.onNodeWithText("Long words that stay readable.").assertIsDisplayed()
    }
}
