package dev.readonmob.reader.text

import android.util.LruCache
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.ReadingVisitCommit
import dev.readonmob.reader.epub.BookPicture
import dev.readonmob.reader.epub.BookPictures
import dev.readonmob.reader.epub.PictureChapter
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One open book and its current reading run. [TextReaderViewModel] is the only one that changes it. */
internal class BookSession(
    val book: BookEntity,
    val index: TextBookIndex,
    val chapters: List<TextChapter>,
    val runId: String,
    val runNumber: Int,
    var isFinished: Boolean,
    var savedWord: Int,
    var activeMillis: Long,
    var creditedWords: Int,
    var showYourPlaceCue: Boolean = false,
    private val pictures: BookPictures? = null,
) {
    private val pages = LruCache<Int, List<TextSlide>>(3)
    private val prepared = mutableSetOf<Int>()
    var completionFeedback: CompletionFeedback? = null

    fun applyCommit(commit: ReadingVisitCommit) {
        creditedWords += commit.newlyCreditedWords
        activeMillis += commit.runActiveDeltaMillis
    }

    /** The passages and pictures of a chapter. Call [forgetPages] before asking for another [wordLimit]. */
    suspend fun pages(chapter: Int, wordLimit: Int): List<TextSlide> {
        pages.get(chapter)?.let { return it }
        val own = picturesOf(chapter)
        val result = withContext(Dispatchers.IO) { index.slides(chapters[chapter], wordLimit, pictures = own) }
        if (result.isEmpty()) throw IOException("A chapter in the text index has no passages")
        pages.put(chapter, result)
        return result
    }

    fun forgetPages() = pages.evictAll()

    private suspend fun picturesOf(chapter: Int): List<BookPicture> = pictures?.of(
        PictureChapter(
            ordinal = chapters[chapter].index,
            previousOrdinal = chapters.getOrNull(chapter - 1)?.index ?: -1,
            isLast = chapter == chapters.lastIndex,
            wordCount = chapters[chapter].wordCount,
        ),
    ).orEmpty()

    /** Finds the pictures of the chapters beside [chapter] before the reader gets there. */
    suspend fun preparePictures(chapter: Int) {
        for (beside in intArrayOf(chapter + 1, chapter - 1)) {
            if (beside in chapters.indices && prepared.add(beside)) picturesOf(beside)
        }
    }

    fun chapterAt(wordOffset: Int): Int = chapters.indexOfLast { it.wordStart <= wordOffset }.coerceAtLeast(0)

    /** True for the saved word, and for the start of the passage that holds it. Opening either one is no preview. */
    suspend fun isSavedPlace(word: Int, wordLimit: Int): Boolean {
        if (word == savedWord) return true
        val slides = pages(chapterAt(word), wordLimit)
        val passage = slides[slideAt(slides, word)]
        return word == passage.startWord && savedWord in word until (passage.endWordExclusive ?: word)
    }

    fun lastSlideIndex(chapter: Int, slides: List<TextSlide>): Int =
        if (chapter < chapters.lastIndex) slides.size else slides.lastIndex

    /** The chapter and passage one turn away, or null when there is nothing in that direction. */
    suspend fun turnFrom(position: Cursor, direction: Int, wordLimit: Int): Pair<Int, Int>? {
        var chapter = position.chapter
        var slides = pages(chapter, wordLimit)
        var slide = position.slide + direction
        if (slide !in 0..lastSlideIndex(chapter, slides)) {
            chapter += direction
            if (chapter !in chapters.indices) return null
            slides = pages(chapter, wordLimit)
            slide = if (direction > 0) 0 else lastSlideIndex(chapter, slides)
        }
        // Keep the blank chapter-break slide visually at each chapter end, but advance 2 places past it on tap.
        if (slide == slides.size) {
            if (direction > 0) {
                chapter += 1
                if (chapter !in chapters.indices) return null
                slide = 0
            } else {
                slide = slides.lastIndex
            }
        }
        return chapter to slide
    }

    /**
     * The page one turn from [position], or null when there is nothing in that direction. A picture has no place of its
     * own, so it keeps the word of the page the reader came from.
     */
    suspend fun turned(position: Cursor, direction: Int, wordLimit: Int): Cursor? {
        val (chapter, slide) = turnFrom(position, direction, wordLimit) ?: return null
        val slides = pages(chapter, wordLimit)
        val anchor = if (slides.getOrNull(slide)?.picture != null) {
            position.anchorWord
        } else {
            placeOf(slides, slide) ?: chapters[chapter].wordStart
        }
        return Cursor(chapter, slide, anchor, position.isPreview)
    }

    /** [start] moved back onto a picture that opens its chapter. */
    suspend fun openingPicture(start: Cursor, wordLimit: Int): Cursor =
        if (pages(start.chapter, wordLimit).first().picture != null) start.copy(slide = 0) else start

    /** The first step of a chapter, as a jump from Chapters lands on it. */
    suspend fun chapterStart(chapter: Int, wordLimit: Int): Cursor =
        openingPicture(jumpCursor(chapters[chapter].wordStart, wordLimit), wordLimit)

    /** The page that holds [word]. */
    suspend fun cursorAt(word: Int, wordLimit: Int, isPreview: Boolean): Cursor {
        val chapter = chapterAt(word)
        return Cursor(chapter, slideAt(pages(chapter, wordLimit), word), word, isPreview)
    }

    /** The page a jump to [word] lands on. It is a preview when the saved place is elsewhere. */
    suspend fun jumpCursor(word: Int, wordLimit: Int): Cursor = cursorAt(word, wordLimit, !isSavedPlace(word, wordLimit))

    /** What the screen shows at [position], where [pages] are the passages of its chapter. */
    fun readyState(
        position: Cursor,
        pages: List<TextSlide>,
        settings: ReaderSettings,
        wordsPerMinute: Double,
        navigationTipDismissed: Boolean,
        passageId: Long,
        timerHost: ReaderTimerHost,
    ) = TextReaderState.Ready(
        bookId = book.id,
        bookTitle = book.title,
        bookAuthor = book.author,
        bookFile = pictures?.epub,
        textPage = textPage(pages, position.slide),
        chapters = chapters,
        chapterIndex = chapters[position.chapter].index,
        previous = pages.getOrNull(position.slide - 1),
        current = pages.getOrNull(position.slide) ?: TextSlide.BLANK,
        next = pages.getOrNull(position.slide + 1),
        canGoBack = position.slide > 0 || position.chapter > 0,
        canGoForward = position.chapter < chapters.lastIndex || position.slide < pages.lastIndex,
        settings = settings,
        isPreview = position.isPreview,
        isFinished = isFinished,
        completionFeedback = completionFeedback,
        savedChapterIndex = chapters[chapterAt(savedWord)].index,
        savedWord = savedWord,
        wordsPerMinute = wordsPerMinute,
        showYourPlaceCue = showYourPlaceCue && !position.isPreview,
        anchorWord = position.anchorWord,
        showNavigationTip = shouldShowNavigationTip(
            persistedDismissed = navigationTipDismissed,
            localDismissed = false,
            isPreview = position.isPreview,
        ),
        passageId = passageId,
        timerHost = timerHost,
    )
}

/** The passage that Reading settings shows. From a picture, the next one with words, or else the one before. */
private fun textPage(pages: List<TextSlide>, slide: Int): TextSlide {
    val current = pages.getOrNull(slide) ?: return TextSlide.BLANK
    if (current.picture == null) return current
    return pages.drop(slide + 1).firstOrNull { it.startWord != null }
        ?: pages.take(slide).lastOrNull { it.startWord != null }
        ?: TextSlide.BLANK
}

/** The passage on the page. [slide] and [chapter] are positions in the open book, and [anchorWord] is the word to keep in view. */
internal data class Cursor(val chapter: Int, val slide: Int, val anchorWord: Int, val isPreview: Boolean)

internal fun slideAt(slides: List<TextSlide>, anchor: Int): Int = slides.indexOfFirst { slide ->
    val start = slide.startWord
    val end = slide.endWordExclusive
    start != null && end != null && anchor in start until end
}.coerceAtLeast(0)

// A line such as "* * *" has no words, so the nearest passage with words keeps its place.
internal fun placeOf(slides: List<TextSlide>, slide: Int): Int? =
    slides.drop(slide.coerceAtLeast(0)).firstNotNullOfOrNull { it.startWord }
        ?: slides.take(slide.coerceAtLeast(0)).asReversed().firstNotNullOfOrNull { it.startWord }
