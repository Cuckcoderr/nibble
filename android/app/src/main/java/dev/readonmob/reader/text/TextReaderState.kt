package dev.readonmob.reader.text

import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.appearance.AppearanceStyle
import dev.readonmob.reader.appearance.ReadingFont
import dev.readonmob.reader.appearance.ReadingLineHeight
import dev.readonmob.reader.appearance.ReadingMargin
import java.io.File

internal enum class TextAlignment { LEFT, RIGHT, JUSTIFY }

internal data class ReaderSettings(
    val fontSize: Int = AppearanceStyle.DEFAULT_FONT_SIZE,
    val wordLimit: Int = AppearanceStyle.DEFAULT_WORD_LIMIT,
    val dark: Boolean = false,
    val leftHanded: Boolean = false,
    val alignment: TextAlignment = TextAlignment.LEFT,
    val theme: AppTheme = AppTheme.fromLegacyDark(dark),
    val font: ReadingFont = ReadingFont.DEFAULT,
    val lineHeight: ReadingLineHeight = ReadingLineHeight.DEFAULT,
    val margin: ReadingMargin = ReadingMargin.DEFAULT,
    val preservedThemeId: String? = null,
    val preservedFontId: String? = null,
    val preservedLineHeightId: String? = null,
    val preservedMarginId: String? = null,
)

internal sealed interface TextReaderState {
    data object Closed : TextReaderState
    data object Loading : TextReaderState
    data class Ready(
        val bookTitle: String,
        val chapters: List<TextChapter>,
        val chapterIndex: Int,
        val previous: TextSlide?,
        val current: TextSlide,
        val next: TextSlide?,
        val canGoBack: Boolean,
        val canGoForward: Boolean,
        val settings: ReaderSettings,
        val isPreview: Boolean,
        val isFinished: Boolean = false,
        /** From the saved place. Null for a finished book. */
        val completionFeedback: CompletionFeedback? = null,
        val bookId: String = "",
        val bookAuthor: String? = null,
        val savedChapterIndex: Int = chapterIndex,
        val savedWord: Int? = null,
        val wordsPerMinute: Double = ReadingCreditTracker.DEFAULT_WPM,
        val showYourPlaceCue: Boolean = false,
        val anchorWord: Int? = current.startWord,
        val showNavigationTip: Boolean = false,
        val passageId: Long = 0L,
        val timerHost: ReaderTimerHost? = null,
        /** The stored EPUB, where the pictures are read from. */
        val bookFile: File? = null,
        /** The passage that Reading settings shows, which is never a picture. */
        val textPage: TextSlide = current,
    ) : TextReaderState

    data object Unavailable : TextReaderState
}
