package dev.readonmob.reader.text

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.readerColorScheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class TextReaderScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun theBarHasThreeWordsAndABookThatIsNotFinishedSaysSo() {
        var screenState by mutableStateOf(
            sampleState(
                previous = null,
                current = TextSlide(listOf(TextParagraph("Sample passage.")), 0, 2),
                next = null,
                canGoBack = false,
                canGoForward = false,
                settings = ReaderSettings(),
            ),
        )

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                TextReaderScreen(
                    state = screenState,
                    onClose = {},
                    onPrevious = {},
                    onNext = {},
                    onChapter = {},
                    onSettings = {},
                    onResumeHere = {},
                    onReturnToPlace = {},
                    onDismissCompletionFeedback = {
                        screenState = screenState.copy(completionFeedback = null)
                    },
                )
            }
        }

        composeRule.onNodeWithContentDescription("River Notes, 2. Chapter Two").assertIsDisplayed()
        composeRule.onNodeWithText("16 min left in the chapter").assertDoesNotExist()
        for (word in listOf("Chapters", "Notes", "Look up")) composeRule.onNodeWithText(word).assertIsDisplayed()
        composeRule.onNodeWithText("More").assertDoesNotExist()
        composeRule.runOnIdle { screenState = screenState.copy(completionFeedback = CompletionFeedback.NotYet) }
        composeRule.onNodeWithText("Still in progress").assertIsDisplayed()
        composeRule.onNodeWithText("Keep reading").performClick()
        composeRule.onNodeWithText("Still in progress").assertDoesNotExist()
    }

    @Test
    fun showsYourPlaceChaptersAndThePreviewPanel() {
        var returnedToPlace = false
        var adoptedPreview = false
        var screenState by mutableStateOf(
            sampleState(
                previous = null,
                current = TextSlide(listOf(TextParagraph("Saved passage opening.")), 0, 3),
                next = null,
                canGoBack = false,
                canGoForward = true,
                settings = ReaderSettings(dark = true),
                chapterIndex = 0,
            ).copy(savedChapterIndex = 0, showYourPlaceCue = true),
        )

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = true)) {
                TextReaderScreen(
                    state = screenState,
                    onClose = {},
                    onPrevious = {},
                    onNext = {},
                    onChapter = {},
                    onSettings = {},
                    onResumeHere = { adoptedPreview = true },
                    onReturnToPlace = { returnedToPlace = true },
                )
            }
        }

        composeRule.onNodeWithText("Your place").assertIsDisplayed()
        composeRule.onNodeWithText("Chapters").performClick()
        composeRule.onNodeWithContentDescription("1. Chapter One, your place", substring = true).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Close").performClick()

        screenState = screenState.copy(
            chapterIndex = 1,
            isPreview = true,
            showYourPlaceCue = false,
            savedChapterIndex = 0,
            current = TextSlide(listOf(TextParagraph("Previewing chapter two.")), 10, 13),
        )
        composeRule.onNodeWithText("Your place").assertIsDisplayed()
        composeRule.onNodeWithText("1. Chapter One").assertIsDisplayed()
        composeRule.onNodeWithText("Back to your place").performClick()
        assertTrue(returnedToPlace)
        composeRule.onNodeWithText("Read from here").performClick()
        assertTrue(adoptedPreview)
    }

    private fun sampleState(
        previous: TextSlide?,
        current: TextSlide,
        next: TextSlide?,
        canGoBack: Boolean,
        canGoForward: Boolean,
        settings: ReaderSettings,
        isFinished: Boolean = false,
        completionFeedback: CompletionFeedback? = null,
        chapters: List<TextChapter> = listOf(
            TextChapter(0, "Chapter One", wordStart = 0, wordCount = 10, blocksFile = "section-0.json"),
            TextChapter(1, "Chapter Two", wordStart = 10, wordCount = 10, blocksFile = "section-1.json"),
        ),
        chapterIndex: Int = 1,
    ): TextReaderState.Ready = TextReaderState.Ready(
        bookTitle = "River Notes",
        chapters = chapters,
        chapterIndex = chapterIndex,
        previous = previous,
        current = current,
        next = next,
        canGoBack = canGoBack,
        canGoForward = canGoForward,
        settings = settings,
        isPreview = false,
        isFinished = isFinished,
        completionFeedback = completionFeedback,
    )
}
