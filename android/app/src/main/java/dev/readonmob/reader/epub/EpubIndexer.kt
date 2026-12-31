package dev.readonmob.reader.epub

import android.icu.text.BreakIterator
import android.icu.util.ULocale
import android.util.JsonWriter
import dev.readonmob.reader.text.keepSentenceEnds
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.Writer
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import org.jsoup.select.NodeFilter
import org.jsoup.select.NodeTraversor

internal object EpubIndexer {
    /** Writes the text index and returns the book's word count. */
    suspend fun build(
        zip: ZipFile,
        publication: EpubPackage,
        directory: File,
        mostText: Long = MOST_TEXT_BYTES,
        onProgress: (completed: Int, total: Int) -> Unit,
    ): Int {
        val context = currentCoroutineContext()
        val locale = localeOf(publication)
        val markupBudget = markupBudget()
        var textLeft = mostText
        var totalWords = 0

        JsonWriter(File(directory, "index.json").bufferedWriter()).use { index ->
            index.beginObject()
            index.name("version").value(1L)
            index.name("sections").beginArray()
            onProgress(0, publication.spine.size)
            publication.spine.forEachIndexed { ordinal, item ->
                context.ensureActive()
                val entry = zip.getEntry(item.entry)
                    ?.takeUnless { it.isDirectory }
                    ?: throw EpubFormatException("A part of the EPUB is missing: ${item.entry}")
                val isMarkup = item.mediaType == "application/xhtml+xml" || item.mediaType == "text/html"
                val isImage = item.mediaType.startsWith("image/")
                if (!isMarkup && !isImage) {
                    throw UnsupportedEpubException("The EPUB uses an unsupported content type: ${item.mediaType}")
                }

                // A standalone image in the reading order has no text, so it indexes as an empty section.
                val section = if (isImage) {
                    Section()
                } else {
                    val (document, body) = parseSection(zip, entry, item.mediaType, minOf(markupBudget, textLeft), context) { textLeft -= it }
                    val xmlTitle = document.selectFirst("head > title")?.text()
                        ?.let { whitespace.replace(it, " ").trim() }
                        ?.takeIf {
                            it.isNotEmpty() &&
                                !it.equals(publication.title, ignoreCase = true) &&
                                !it.equals("Unknown", ignoreCase = true)
                        }
                    val blockFile = File(directory, "section-$ordinal.json")
                    val blocks = JsonWriter(blockFile.bufferedWriter()).use { blockWriter ->
                        blockWriter.beginArray()
                        val chapter = ChapterIndex(blockWriter, locale, totalWords, context)
                        chapter.read(body)
                        blockWriter.endArray()
                        chapter
                    }
                    Section(blocks.firstHeading ?: xmlTitle, blocks.wordCount, blockFile.name)
                }

                index.beginObject()
                index.name("entry").value(item.entry)
                index.name("title").value(item.title ?: section.heading)
                index.name("wordStart").value(totalWords.toLong())
                index.name("wordCount").value(section.wordCount.toLong())
                section.blockFile?.let { index.name("blocks").value(it) }
                index.endObject()
                totalWords += section.wordCount
                onProgress(ordinal + 1, publication.spine.size)
            }
            index.endArray()
            if (totalWords == 0) throw UnsupportedEpubException("The EPUB does not contain readable text.", reason = EpubImportFailure.PICTURES_ONLY)
            index.name("wordCount").value(totalWords.toLong())
            index.endObject()
        }
        return totalWords
    }

    internal fun localeOf(publication: EpubPackage): ULocale = publication.language
        ?.let(ULocale::forLanguageTag)
        ?.takeIf { it.language.isNotEmpty() }
        ?: ULocale.ROOT

    /** The most bytes that one part of a book may unpack to. */
    internal fun markupBudget(): Long = Runtime.getRuntime().maxMemory() / 8

    /** The parsed page of one part of the book and its body. */
    internal fun parseSection(
        zip: ZipFile,
        entry: ZipEntry,
        mediaType: String,
        limit: Long,
        context: CoroutineContext,
        onRead: (bytes: Long) -> Unit = {},
    ): Pair<Document, Element> {
        if (entry.size > limit) throw chapterMemoryError()
        val parser = if (mediaType == "application/xhtml+xml") Parser.xmlParser() else Parser.htmlParser()
        val document = zip.getInputStream(entry).use { stream ->
            val limited = LimitedInputStream(stream, limit, context)
            Jsoup.parse(limited, null, "", parser).also { onRead(limited.consumed) }
        }
        val body = document.selectFirst("body")
            ?: document.apply { dropXhtmlPrefix() }.selectFirst("body")
            ?: throw EpubFormatException("A text section has no readable body: ${entry.name}")
        return document to body
    }

    /**
     * Walks a part of the book exactly as [build] does, keeping none of its text. [onPicture] hears each `img` and `svg`
     * with the number of blocks that stand before it. Returns the word count.
     */
    internal fun walkPictures(
        body: Element,
        locale: ULocale,
        context: CoroutineContext,
        onPicture: (element: Element, block: Int) -> Unit,
    ): Int = JsonWriter(NoWriter).use { writer ->
        writer.beginArray()
        val chapter = ChapterIndex(writer, locale, 0, context, onPicture)
        chapter.read(body)
        writer.endArray()
        chapter.wordCount
    }

    private object NoWriter : Writer() {
        override fun write(buffer: CharArray, offset: Int, length: Int) = Unit
        override fun flush() = Unit
        override fun close() = Unit
    }

    private data class Section(
        val heading: String? = null,
        val wordCount: Int = 0,
        val blockFile: String? = null,
    )

    private class ChapterIndex(
        private val writer: JsonWriter,
        locale: ULocale,
        private val chapterWordStart: Int,
        private val context: CoroutineContext,
        private val onPicture: ((Element, Int) -> Unit)? = null,
    ) {
        private var blockCount = 0
        /** The text written last in the open block does not end a sentence. */
        private var midSentence = false
        /** Pictures that wait for the end of their paragraph. */
        private val waiting = mutableListOf<Element>()
        private val words = BreakIterator.getWordInstance(locale)
        private val sentences = BreakIterator.getSentenceInstance(locale)
        private val text = StringBuilder()
        private var headingLevel: Int? = null
        var firstHeading: String? = null
            private set
        var wordCount: Int = 0
            private set

        fun read(body: Element) {
            NodeTraversor.filter(object : NodeFilter {
                override fun head(node: Node, depth: Int): NodeFilter.FilterResult {
                    context.ensureActive()
                    if (node is TextNode) text.append(node.wholeText)
                    if (node !is Element) return NodeFilter.FilterResult.CONTINUE
                    val tag = node.normalName()
                    if (tag in hiddenTags || node.hasAttr("hidden")) {
                        return NodeFilter.FilterResult.SKIP_ENTIRELY
                    }
                    if (node.isPageBreak()) {
                        flushText()
                        blockCount++
                        writer.beginObject()
                        writer.name("kind").value("pageBreak")
                        writer.name("label").value(
                            node.attr("aria-label").ifBlank { node.attr("title") }.ifBlank { node.text() },
                        )
                        writer.endObject()
                        return NodeFilter.FilterResult.SKIP_ENTIRELY
                    }
                    if (tag == "br" || tag == "img" || tag == "svg") {
                        flushText()
                        if (tag != "br") picture(node)
                        return NodeFilter.FilterResult.SKIP_ENTIRELY
                    }
                    // Written with a prefix it flushes nothing, so it waits for the text around it.
                    if (onPicture != null && (tag.endsWith(":img") || tag.endsWith(":image"))) waiting.add(node)
                    if (tag in blockTags) closeBlock()
                    tag.headingLevel()?.let { headingLevel = it }
                    return NodeFilter.FilterResult.CONTINUE
                }

                override fun tail(node: Node, depth: Int): NodeFilter.FilterResult {
                    if (node is Element) {
                        val tag = node.normalName()
                        if (tag in blockTags) closeBlock()
                        if (tag.headingLevel() != null) headingLevel = null
                    }
                    return NodeFilter.FilterResult.CONTINUE
                }
            }, body)
            closeBlock()
        }

        private fun picture(element: Element) {
            if (onPicture == null) return
            if (midSentence) waiting.add(element) else onPicture.invoke(element, blockCount)
        }

        private fun closeBlock() {
            flushText()
            midSentence = false
            waiting.forEach { onPicture?.invoke(it, blockCount) }
            waiting.clear()
        }

        private fun flushText() {
            if (text.isEmpty()) return
            context.ensureActive()
            val value = whitespace.replace(text, " ").trim()
            text.clear()
            if (value.isEmpty()) return
            val level = headingLevel
            if (level != null && firstHeading == null) firstHeading = value

            writer.beginObject()
            writer.name("kind").value(if (level == null) "paragraph" else "heading")
            if (level != null) writer.name("level").value(level.toLong())
            writer.name("text").value(value)
            writer.name("wordStart").value(chapterWordStart.toLong() + wordCount)
            writer.name("wordOffsets").beginArray()
            val blockWordCount = writeWordOffsets(value)
            writer.endArray()
            writer.name("wordCount").value(blockWordCount.toLong())
            writer.name("sentenceEnds").beginArray()
            sentences.setText(value)
            val breaks = generateSequence { sentences.next().takeIf { it != BreakIterator.DONE } }.toList()
            keepSentenceEnds(value, breaks).forEach { writer.value(it.toLong()) }
            writer.endArray()
            writer.endObject()
            blockCount++
            if (onPicture != null) midSentence = !endsSentence(value)
            if (chapterWordStart.toLong() + wordCount + blockWordCount > Int.MAX_VALUE) {
                throw UnsupportedEpubException("The EPUB contains too many words to index.")
            }
            wordCount += blockWordCount
        }

        private fun writeWordOffsets(value: String): Int {
            var count = 0
            words.setText(value)
            var start = words.first()
            var end = words.next()
            while (end != BreakIterator.DONE) {
                if (words.ruleStatus >= BreakIterator.WORD_NONE_LIMIT) {
                    if (count % 256 == 0) context.ensureActive()
                    writer.beginArray()
                    writer.value(start.toLong())
                    writer.value(end.toLong())
                    writer.endArray()
                    count++
                }
                start = end
                end = words.next()
            }
            return count
        }
    }

    /** Stops a part of the book that unpacks to more than [limit] bytes. */
    internal class LimitedInputStream(
        input: InputStream,
        private val limit: Long,
        private val context: CoroutineContext = EmptyCoroutineContext,
    ) : FilterInputStream(input) {
        var consumed = 0L
            private set

        override fun read(): Int {
            context.ensureActive()
            return super.read().also { if (it >= 0) record(1) }
        }

        override fun read(bytes: ByteArray, offset: Int, count: Int): Int {
            context.ensureActive()
            return super.read(bytes, offset, count).also { if (it > 0) record(it.toLong()) }
        }

        override fun skip(count: Long): Long {
            context.ensureActive()
            // Skipping unpacks the bytes too, so it goes no further than one byte past the limit.
            return super.skip(minOf(count, limit - consumed + 1)).also(::record)
        }

        private fun record(count: Long) {
            consumed += count
            if (consumed > limit) throw chapterMemoryError()
        }
    }

    /** Some books write every element with a prefix, as in `<x:body>`, which the search for `body` misses. */
    private fun Document.dropXhtmlPrefix() {
        val root = firstElementChild() ?: return
        val prefix = root.tagName().substringBefore(':', "")
        if (prefix.isEmpty() || root.attr("xmlns:$prefix") != XHTML_NAMESPACE) return
        getAllElements().forEach { element ->
            val name = element.tagName()
            if (name.startsWith("$prefix:")) element.tagName(name.substring(prefix.length + 1))
        }
    }

    /** Running out of memory in the [work] on one book is that book's fault, like a chapter over the limit. */
    internal inline fun <T> withinMemory(work: () -> T): T = try {
        work()
    } catch (error: OutOfMemoryError) {
        throw chapterMemoryError(error)
    }

    internal fun chapterMemoryError(cause: Throwable? = null) =
        UnsupportedEpubException("This book is too large for this phone. Close other apps and try again.", cause)

    private fun endsSentence(text: String): Boolean =
        text.trimEnd { it in SENTENCE_CLOSERS }.lastOrNull()?.let { it in SENTENCE_ENDS } ?: true

    private fun String.headingLevel(): Int? =
        if (length == 2 && first() == 'h' && last() in '1'..'6') last().digitToInt() else null

    private fun Element.isPageBreak(): Boolean =
        "pagebreak" in attr("epub:type").split(whitespace) || "doc-pagebreak" in attr("role").split(whitespace)

    /** All the text of a book, unpacked. A long book is a few MB, and one can name the same chapter again and again. */
    private const val MOST_TEXT_BYTES = 256L * 1024 * 1024
    private const val XHTML_NAMESPACE = "http://www.w3.org/1999/xhtml"
    private const val SENTENCE_ENDS = ".!?…。！？"
    private const val SENTENCE_CLOSERS = "\"'”’»)] "
    private val whitespace = Regex("[\\s\\p{Z}]+")
    private val hiddenTags = setOf("script", "style", "template", "head")
    private val blockTags = setOf(
        "address", "article", "aside", "blockquote", "caption", "dd", "div", "dl", "dt", "figcaption",
        "figure", "footer", "header", "h1", "h2", "h3", "h4", "h5", "h6", "hr", "li", "main", "nav",
        "ol", "p", "pre", "section", "table", "td", "th", "tr", "ul",
    )
}
