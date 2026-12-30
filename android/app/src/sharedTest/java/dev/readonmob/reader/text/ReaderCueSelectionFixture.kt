package dev.readonmob.reader.text

import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Rule

internal abstract class ReaderCueSelectionFixture {
    @get:Rule
    val composeRule = createComposeRule()

    protected fun sampleState(
        current: TextSlide,
        chapters: List<TextChapter> = listOf(
            TextChapter(0, "Chapter One", wordStart = 0, wordCount = 120, blocksFile = "section-0.json"),
            TextChapter(1, "Chapter Two", wordStart = 120, wordCount = 120, blocksFile = "section-1.json"),
        ),
        chapterIndex: Int = 0,
        canGoBack: Boolean = true,
        canGoForward: Boolean = true,
        settings: ReaderSettings = ReaderSettings(),
        isPreview: Boolean = false,
        savedChapterIndex: Int = 0,
        showYourPlaceCue: Boolean = false,
        anchorWord: Int? = current.startWord,
        showNavigationTip: Boolean = false,
    ): TextReaderState.Ready = TextReaderState.Ready(
        bookTitle = "River Notes",
        chapters = chapters,
        chapterIndex = chapterIndex,
        previous = null,
        current = current,
        next = null,
        canGoBack = canGoBack,
        canGoForward = canGoForward,
        settings = settings,
        isPreview = isPreview,
        savedChapterIndex = savedChapterIndex,
        showYourPlaceCue = showYourPlaceCue,
        anchorWord = anchorWord,
        showNavigationTip = showNavigationTip,
    )
}
