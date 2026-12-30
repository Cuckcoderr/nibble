package dev.readonmob.reader.text

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class SavedPlaceSnippet(
    val bookId: String,
    val chapterNumber: Int,
    val chapterTitle: String?,
    val excerpt: String,
    val resumeWord: Int,
)

internal object SavedPlaceResolver {
    private const val MAX_SNIPPET_CHARS = 180

    fun chapterForWord(chapters: List<TextChapter>, wordOffset: Int): TextChapter? {
        if (chapters.isEmpty()) return null
        val position = chapters.indexOfLast { it.wordStart <= wordOffset }.coerceAtLeast(0)
        return chapters[position]
    }

    fun excerptFromSlides(slides: List<TextSlide>, anchorWord: Int): String? {
        val slide = slides.firstOrNull { s ->
            val start = s.startWord
            val end = s.endWordExclusive
            start != null && end != null && anchorWord in start until end
        } ?: slides.firstOrNull() ?: return null
        return formatExcerpt(slide)
    }

    fun formatExcerpt(slide: TextSlide): String? {
        val text = slide.paragraphs
            .map { it.text.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
            .trim()
        if (text.isEmpty()) return null
        if (text.length <= MAX_SNIPPET_CHARS) return text
        val clipped = text.take(MAX_SNIPPET_CHARS)
        val breakAt = clipped.lastIndexOf(' ').takeIf { it > MAX_SNIPPET_CHARS / 2 } ?: clipped.length
        return clipped.take(breakAt).trimEnd(',', ';', ':') + "…"
    }

    suspend fun resolveSavedPlace(
        bookId: String,
        indexDirectory: File,
        resumeWord: Int,
        wordLimit: Int = 50,
    ): SavedPlaceSnippet? = withContext(Dispatchers.IO) {
        runCatching {
            val index = TextBookIndex(indexDirectory)
            val chapters = index.chapters()
            val chapter = chapterForWord(chapters, resumeWord) ?: return@runCatching null
            val slides = index.slides(chapter, wordLimit.coerceIn(20, 100))
            val excerpt = excerptFromSlides(slides, resumeWord) ?: return@runCatching null
            SavedPlaceSnippet(
                bookId = bookId,
                chapterNumber = chapter.index + 1,
                chapterTitle = chapter.title?.takeIf { it.isNotBlank() },
                excerpt = excerpt,
                resumeWord = resumeWord,
            )
        }.getOrNull()
    }

    suspend fun resolveChapterNumber(indexDirectory: File, wordOffset: Int): Int? = withContext(Dispatchers.IO) {
        runCatching {
            val chapter = chapterForWord(TextBookIndex(indexDirectory).chapters(), wordOffset)
            chapter?.let { it.index + 1 }
        }.getOrNull()
    }
}
