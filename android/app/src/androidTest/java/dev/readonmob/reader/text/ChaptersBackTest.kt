package dev.readonmob.reader.text

import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.data.BookmarkEntity
import dev.readonmob.reader.readerColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
internal class ChaptersBackTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun preservesReaderTimersPreviewAndBackDismissalWhenOpeningChapters() {
        var pauseCalls = 0
        var resumeCalls = 0
        var closeCalls = 0
        val jumpedOffsets = mutableListOf<Int>()
        val bookId = "c".repeat(64)
        val bm = BookmarkEntity(
            id = "44444444-4444-4444-4444-444444444444",
            bookId = bookId,
            wordOffset = 15,
            label = "Anchor line in chapter two.",
            createdAtMillis = 4_000L,
        )
        val state = TextReaderState.Ready(
            bookId = bookId,
            bookTitle = "River Notes",
            chapters = listOf(
                TextChapter(0, "Chapter One", wordStart = 0, wordCount = 10, blocksFile = "section-0.json"),
                TextChapter(1, "Chapter Two", wordStart = 10, wordCount = 10, blocksFile = "section-1.json"),
            ),
            chapterIndex = 0,
            previous = null,
            current = TextSlide(listOf(TextParagraph("Opening passage.")), 0, 2),
            next = null,
            canGoBack = false,
            canGoForward = true,
            settings = ReaderSettings(),
            isPreview = false,
            savedChapterIndex = 0,
        )

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                TextReaderScreen(
                    state = state,
                    onClose = { closeCalls++ },
                    onPrevious = {},
                    onNext = {},
                    onChapter = {},
                    onSettings = {},
                    onResumeHere = {},
                    onReturnToPlace = {},
                    onPauseTimer = { pauseCalls++ },
                    onResumeTimer = { resumeCalls++ },
                    bookmarks = listOf(bm),
                    onJumpToBookmark = { jumpedOffsets.add(it) },
                )
            }
        }

        composeRule.waitForIdle()
        val initialPauses = pauseCalls
        val initialResumes = resumeCalls

        composeRule.onNodeWithText("Chapters").performClick()
        composeRule.waitForIdle()
        assertTrue("Opening Chapters must pause reader timer", pauseCalls > initialPauses)

        composeRule.onNodeWithContentDescription("Close").performClick()
        composeRule.waitForIdle()
        assertTrue("Closing Chapters must resume reader timer", resumeCalls > initialResumes)
        assertEquals("Closing Chapters must not close the reader", 0, closeCalls)

        // System Back dismisses only Chapters, resumes timer, and does not close the reader.
        val pausesBeforeBack = pauseCalls
        val resumesBeforeBack = resumeCalls
        composeRule.onNodeWithText("Chapters").performClick()
        composeRule.waitForIdle()
        assertTrue("Reopening Chapters must pause reader timer", pauseCalls > pausesBeforeBack)
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Chapter Two").assertDoesNotExist()
        assertTrue("Back dismissal must resume reader timer", resumeCalls > resumesBeforeBack)
        assertEquals("Back from Chapters must not close the reader", 0, closeCalls)

        // A bookmark closes Chapters, dispatches exact word offset, and resumes timer.
        val resumesBeforeJump = resumeCalls
        composeRule.onNodeWithText("Chapters").performClick()
        composeRule.onNodeWithText("Bookmarks").performClick()
        composeRule.onNodeWithText("Anchor line in chapter two.").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(15), jumpedOffsets)
        assertTrue("Bookmark jump must resume reader timer", resumeCalls > resumesBeforeJump)
        assertEquals(0, closeCalls)
    }
}
