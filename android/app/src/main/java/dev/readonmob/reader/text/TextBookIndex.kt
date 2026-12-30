package dev.readonmob.reader.text

import android.util.JsonReader
import android.util.JsonToken
import dev.readonmob.reader.data.ImmutableBookSource
import dev.readonmob.reader.data.ImmutableSourceBlock
import dev.readonmob.reader.epub.BookPicture
import java.io.File
import java.io.IOException
import org.json.JSONException
import org.json.JSONObject

internal data class TextChapter(
    val index: Int,
    val title: String?,
    val wordStart: Int,
    val wordCount: Int,
    val blocksFile: String,
)

internal data class TextParagraph(
    val text: String,
    val headingLevel: Int? = null,
    val source: TextParagraphSource? = null,
)

internal data class TextSlide(
    val paragraphs: List<TextParagraph>,
    val startWord: Int?,
    val endWordExclusive: Int?,
    val pageBreakBefore: Boolean = false,
    val pageBreakLabel: String? = null,
    /** Set for a step that shows a picture. It has no paragraphs and no words. */
    val picture: BookPicture? = null,
) {
    fun overlapsWords(start: Int, endExclusive: Int): Boolean =
        startWord != null && endWordExclusive != null && maxOf(start, startWord) < minOf(endExclusive, endWordExclusive)

    fun containsNote(start: Int, endExclusive: Int): Boolean =
        if (start == endExclusive) startWord != null && endWordExclusive != null && start in startWord until endWordExclusive
        else overlapsWords(start, endExclusive)

    companion object {
        val BLANK = TextSlide(emptyList(), startWord = null, endWordExclusive = null)
    }
}

internal class TextBookIndex(private val indexDirectory: File) {
    private fun readIndex() = JSONObject(File(indexDirectory, "index.json").readText())

    // Check the chapter map before skipping a repair. Avoid loading every chapter into memory.
    fun hasChapterFiles(expectedWords: Int? = null): Boolean = try {
        val index = readIndex()
        val words = index.getInt("wordCount")
        words > 0 && (expectedWords == null || words == expectedWords) && chapters(index).coverBook(words)
    } catch (_: IOException) {
        false
    } catch (_: JSONException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    }

    private fun List<TextChapter>.coverBook(expectedWords: Int): Boolean {
        var nextWord = 0L
        for (chapter in this) {
            if (chapter.wordStart.toLong() != nextWord || chapter.wordCount <= 0) return false
            val file = File(indexDirectory, chapter.blocksFile)
            if (!file.isFile || file.length() == 0L) return false
            nextWord += chapter.wordCount
        }
        return nextWord == expectedWords.toLong()
    }

    fun chapters(): List<TextChapter> = chapters(readIndex())

    private fun chapters(index: JSONObject): List<TextChapter> {
        require(index.getInt("version") == 1) { "Unsupported EPUB text index version" }
        val sections = index.getJSONArray("sections")
        return buildList {
            for (ordinal in 0 until sections.length()) {
                val section = sections.getJSONObject(ordinal)
                if (section.isNull("blocks") || section.getInt("wordCount") == 0) continue
                val blocksFile = section.getString("blocks")
                require(blocksFile == "section-$ordinal.json") { "Invalid EPUB block index path" }
                add(
                    TextChapter(
                        index = ordinal,
                        title = section.takeUnless { it.isNull("title") }?.getString("title"),
                        wordStart = section.getInt("wordStart"),
                        wordCount = section.getInt("wordCount"),
                        blocksFile = blocksFile,
                    ),
                )
            }
        }
    }

    fun bookWordCount(): Int {
        val index = readIndex()
        require(index.getInt("version") == 1) { "Unsupported EPUB text index version" }
        return index.getInt("wordCount")
    }

    fun immutableChapterSource(chapter: TextChapter, bookWordCount: Int): ImmutableBookSource {
        require(chapter.blocksFile == "section-${chapter.index}.json") { "Invalid EPUB block index path" }
        val blocks = mutableListOf<ImmutableSourceBlock>()
        JsonReader(File(indexDirectory, chapter.blocksFile).bufferedReader()).use { reader ->
            reader.beginArray()
            var blockIndex = 0
            while (reader.hasNext()) {
                val block = reader.readBlock()
                if (block.kind == "paragraph" || block.kind == "heading") {
                    blocks.add(
                        ImmutableSourceBlock(
                            chapterIndex = chapter.index,
                            blockIndex = blockIndex,
                            text = block.text,
                            words = block.wordSpans,
                        ),
                    )
                }
                blockIndex++
            }
            reader.endArray()
        }
        return ImmutableBookSource(bookWordCount, blocks)
    }

    /**
     * The passages of a chapter. With [fromWord], the first one starts at the sentence that holds that word. Each of
     * [pictures], in their order, ends the passage before it and is a step of its own.
     */
    fun slides(chapter: TextChapter, wordLimit: Int, fromWord: Int? = null, pictures: List<BookPicture> = emptyList()): List<TextSlide> {
        require(wordLimit > 0) { "Word limit must be positive" }
        require(chapter.blocksFile == "section-${chapter.index}.json") { "Invalid EPUB block index path" }
        val paginator = SlidePaginator(chapter.index, wordLimit, fromWord)
        JsonReader(File(indexDirectory, chapter.blocksFile).bufferedReader()).use { reader ->
            reader.beginArray()
            var blockIndex = 0
            var shown = 0
            while (reader.hasNext()) {
                while (shown < pictures.size && pictures[shown].block <= blockIndex) paginator.picture(pictures[shown++])
                val block = reader.readBlock()
                when (block.kind) {
                    "pageBreak" -> paginator.pageBreak(block.label)
                    "paragraph", "heading" -> block.addSentences(blockIndex, paginator)
                }
                blockIndex++
            }
            reader.endArray()
            while (shown < pictures.size) paginator.picture(pictures[shown++])
        }
        return paginator.finish()
    }

    /**
     * The parts of sentences that hold [query], in reading order. [leaveOut] says which words another result already shows.
     * A chapter that cannot hold the words is not read as JSON, which is what makes a search in many books quick.
     */
    fun passages(
        query: String,
        limit: Int = Int.MAX_VALUE,
        leaveOut: (Int) -> Boolean = { false },
        checkActive: () -> Unit = {},
    ): List<FoundPassage> {
        val found = mutableListOf<FoundPassage>()
        if (query.isBlank()) return found
        val scan = RawTextScan.of(query)
        for (chapter in chapters()) {
            checkActive()
            require(chapter.blocksFile == "section-${chapter.index}.json") { "Invalid EPUB block index path" }
            val file = File(indexDirectory, chapter.blocksFile)
            if (scan?.mayHold(file) == false) continue
            JsonReader(file.bufferedReader()).use { reader ->
                reader.beginArray()
                while (reader.hasNext()) {
                    checkActive()
                    val block = reader.readBlock()
                    if (block.wordSpans.isEmpty()) continue
                    for (part in PassageFinder.parts(block.text, query)) {
                        val word = part.hits.map { block.wordAt(it) }.firstOrNull { !leaveOut(it) } ?: continue
                        found += FoundPassage(chapter.index, word, part.text)
                        if (found.size == limit) return found
                    }
                }
                reader.endArray()
            }
        }
        return found
    }
}

private data class IndexedBlock(
    val kind: String?,
    val label: String?,
    val text: String,
    val headingLevel: Int?,
    val wordStart: Int,
    val wordSpans: List<SourceWordSpan>,
    val sentenceEnds: List<Int>,
) {
    /** The word of the book that holds the letter at [char]. */
    fun wordAt(char: Int): Int = wordStart + wordSpans.binarySearchBy(char) { it.charStart }.let { if (it >= 0) it else (-it - 2).coerceAtLeast(0) }

    fun addSentences(blockIndex: Int, paginator: SlidePaginator) {
        if (text.isBlank()) return
        var sourceStart = 0
        var wordsSeen = 0

        fun addThrough(sourceEnd: Int) {
            if (sourceEnd == sourceStart) return
            require(sourceEnd in (sourceStart + 1)..text.length) { "Invalid EPUB sentence boundary" }
            val firstWord = wordsSeen
            while (wordsSeen < wordSpans.size && wordSpans[wordsSeen].charStart < sourceEnd) wordsSeen++
            val hasWords = wordsSeen > firstWord
            val overlapStart = if (firstWord > 0 && wordSpans[firstWord - 1].charEndExclusive > sourceStart) {
                firstWord - 1
            } else {
                firstWord
            }
            val sliceWords = if (wordsSeen > overlapStart) wordSpans.subList(overlapStart, wordsSeen) else emptyList()
            paginator.add(
                blockIndex = blockIndex,
                headingLevel = headingLevel,
                text = text.substring(sourceStart, sourceEnd),
                sourceCharStart = sourceStart,
                sourceCharEndExclusive = sourceEnd,
                words = sliceWords,
                startWord = (wordStart + firstWord).takeIf { hasWords },
                endWordExclusive = (wordStart + wordsSeen).takeIf { hasWords },
            )
            sourceStart = sourceEnd
        }

        if (kind != "heading") keepSentenceEnds(text, sentenceEnds).forEach(::addThrough)
        if (sourceStart < text.length) addThrough(text.length)
        require(wordsSeen == wordSpans.size) { "Invalid EPUB word boundary" }
    }
}

/** Drops sentence breaks after non-sentence periods (dot leaders, initials, abbreviations, numbered entries). */
internal fun keepSentenceEnds(text: String, ends: List<Int>): List<Int> = ends.filter { end ->
    if (end >= text.length) return@filter true
    var i = end - 1
    while (i >= 0 && text[i].isWhitespace()) i--
    if (i < 0) return@filter false
    if (text[i] != '.') return@filter true
    if (i > 0 && text[i - 1] == '.') return@filter false // Dot leaders or ellipses.

    var start = i
    while (start > 0 && (text[start - 1].isLetterOrDigit() || text[start - 1] == '.')) start--
    val token = text.substring(start, i)
    if (token.isEmpty()) return@filter false
    if (token.length == 1 && token[0].isLetter()) return@filter false // Initials like "J." or "I."
    val lower = token.lowercase()
    if (lower in nonSentenceAbbreviations) return@filter false
    if ('.' in token && token.split('.').all { it.isNotEmpty() && it.length <= 2 && it.all(Char::isLetter) }) {
        return@filter false // Dotted abbreviations like "e.g.", "i.e.", "U.S."
    }
    if (token.all { it.isDigit() || it == '.' }) {
        if (start == 0 || '.' in token || precedingWord(text, start) in sectionMarkers) return@filter false
    }
    if (token.matches(romanNumeral) && (start == 0 || precedingWord(text, start) in sectionMarkers)) {
        return@filter false
    }
    true
}

private fun precedingWord(text: String, before: Int): String? {
    var end = before
    while (end > 0 && (text[end - 1].isWhitespace() || text[end - 1] == '.')) end--
    var start = end
    while (start > 0 && text[start - 1].isLetter()) start--
    return if (start < end) text.substring(start, end).lowercase() else null
}

private val romanNumeral = Regex("[IVXLCDM]+")
private val sectionMarkers = setOf(
    "ch", "chapter", "pt", "part", "sec", "section", "no", "vol", "volume",
    "fig", "figure", "book", "art", "article", "act", "scene", "appendix",
)
private val nonSentenceAbbreviations = setOf(
    "mr", "mrs", "ms", "dr", "prof", "st", "sr", "jr", "rev", "gen", "col", "capt", "lt", "sgt", "hon",
    "vol", "no", "ch", "pt", "sec", "fig", "p", "pp", "ed", "eds", "trans", "cf", "approx", "dept",
    "etc", "vs", "e.g", "i.e", "inc", "ltd", "co",
    "jan", "feb", "mar", "apr", "aug", "sep", "sept", "oct", "nov", "dec",
)

private fun JsonReader.readBlock(): IndexedBlock {
    var kind: String? = null
    var label: String? = null
    var text = ""
    var headingLevel: Int? = null
    var wordStart = 0
    val rawWordOffsets = mutableListOf<Pair<Int, Int>>()
    val sentenceEnds = mutableListOf<Int>()
    beginObject()
    while (hasNext()) {
        when (nextName()) {
            "kind" -> kind = nextString()
            "label" -> label = if (peek() == JsonToken.NULL) nextNull().let { null } else nextString()
            "text" -> text = nextString()
            "level" -> headingLevel = nextInt()
            "wordStart" -> wordStart = nextInt()
            "wordOffsets" -> {
                beginArray()
                while (hasNext()) {
                    beginArray()
                    val start = nextInt()
                    val end = nextInt()
                    rawWordOffsets.add(start to end)
                    endArray()
                }
                endArray()
            }
            "sentenceEnds" -> {
                beginArray()
                while (hasNext()) sentenceEnds.add(nextInt())
                endArray()
            }
            else -> skipValue()
        }
    }
    endObject()
    val wordSpans = rawWordOffsets.mapIndexed { index, (start, end) ->
        SourceWordSpan(wordIndex = wordStart + index, charStart = start, charEndExclusive = end)
    }
    return IndexedBlock(kind, label, text, headingLevel, wordStart, wordSpans, sentenceEnds)
}

private class SlidePaginator(
    private val chapterIndex: Int,
    private val wordLimit: Int,
    private val fromWord: Int?,
) {
    private var started = false
    private val minimumWords = wordLimit * 7L / 10
    private val softLimit = wordLimit * 11L / 10
    private val slides = mutableListOf<TextSlide>()
    private val paragraphs = mutableListOf<PendingParagraph>()
    private var wordCount = 0
    private var startWord: Int? = null
    private var endWordExclusive: Int? = null
    private var pendingPageBreak = false
    private var pendingPageBreakLabel: String? = null

    fun add(
        blockIndex: Int,
        headingLevel: Int?,
        text: String,
        sourceCharStart: Int,
        sourceCharEndExclusive: Int,
        words: List<SourceWordSpan>,
        startWord: Int?,
        endWordExclusive: Int?,
    ) {
        if (fromWord != null && !started) {
            if ((endWordExclusive ?: 0) <= fromWord) {
                pendingPageBreak = false
                pendingPageBreakLabel = null
                return
            }
            started = true
        }
        val wordsInSlice = if (startWord != null && endWordExclusive != null) endWordExclusive - startWord else 0
        val headingAfterProse = headingLevel != null && paragraphs.any { it.headingLevel == null }
        val exceedsLimit = wordCount + wordsInSlice.toLong() > wordLimit
        val fitsOverflow = wordCount < minimumWords && wordCount + wordsInSlice.toLong() <= softLimit
        if (headingAfterProse ||
            (wordCount > 0 && wordsInSlice > 0 && (wordsInSlice > wordLimit || exceedsLimit && !fitsOverflow))
        ) {
            flush()
        }

        val last = paragraphs.lastOrNull()
        if (last?.blockIndex == blockIndex) {
            require(last.sourceCharEndExclusive == sourceCharStart) {
                "Non-contiguous EPUB block fragment in paragraph join"
            }
            last.text.append(text)
            last.sourceCharEndExclusive = sourceCharEndExclusive
            for (word in words) {
                if (last.words.lastOrNull()?.wordIndex != word.wordIndex) {
                    last.words.add(word)
                }
            }
        } else {
            paragraphs.add(
                PendingParagraph(
                    blockIndex = blockIndex,
                    headingLevel = headingLevel,
                    sourceCharStart = sourceCharStart,
                    sourceCharEndExclusive = sourceCharEndExclusive,
                    text = StringBuilder(text),
                    words = words.toMutableList(),
                ),
            )
        }
        wordCount += wordsInSlice
        this.startWord = this.startWord ?: startWord
        this.endWordExclusive = endWordExclusive ?: this.endWordExclusive
    }

    fun pageBreak(label: String?) {
        flush()
        if (!pendingPageBreak) pendingPageBreakLabel = label?.takeIf { it.isNotBlank() }
        pendingPageBreak = true
    }

    fun picture(picture: BookPicture) {
        flush()
        slides.add(TextSlide(emptyList(), startWord = null, endWordExclusive = null, picture = picture))
    }

    fun finish(): List<TextSlide> {
        flush()
        return slides
    }

    private fun flush() {
        val visible = paragraphs.mapNotNull { paragraph ->
            val raw = paragraph.text.toString()
            val leadingTrim = raw.indexOfFirst { !it.isWhitespace() }
            if (leadingTrim < 0) return@mapNotNull null
            val trailingEnd = raw.indexOfLast { !it.isWhitespace() } + 1
            val trimmed = raw.substring(leadingTrim, trailingEnd)
            val charStart = paragraph.sourceCharStart + leadingTrim
            val charEndExclusive = paragraph.sourceCharStart + trailingEnd
            val fragmentWords = paragraph.words.filter { word ->
                word.charEndExclusive > charStart && word.charStart < charEndExclusive
            }
            TextParagraph(
                text = trimmed,
                headingLevel = paragraph.headingLevel,
                source = TextParagraphSource(
                    chapterIndex = chapterIndex,
                    blockIndex = paragraph.blockIndex,
                    charStart = charStart,
                    charEndExclusive = charEndExclusive,
                    words = fragmentWords,
                ),
            )
        }
        if (visible.isNotEmpty()) {
            slides.add(TextSlide(visible, startWord, endWordExclusive, pendingPageBreak, pendingPageBreakLabel))
            pendingPageBreak = false
            pendingPageBreakLabel = null
        }
        paragraphs.clear()
        wordCount = 0
        startWord = null
        endWordExclusive = null
    }

    private data class PendingParagraph(
        val blockIndex: Int,
        val headingLevel: Int?,
        val sourceCharStart: Int,
        var sourceCharEndExclusive: Int,
        val text: StringBuilder,
        val words: MutableList<SourceWordSpan>,
    )
}
