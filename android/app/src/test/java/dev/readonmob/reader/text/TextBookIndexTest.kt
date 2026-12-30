package dev.readonmob.reader.text

import android.content.Context
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.epub.EpubImporter
import dev.readonmob.reader.numberedSentence
import dev.readonmob.reader.textEpub
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class TextBookIndexTest {
    private val testId = "text-index-${UUID.randomUUID()}"
    private lateinit var context: Context
    private lateinit var directory: File
    private lateinit var database: ReaderDatabase
    private lateinit var importer: EpubImporter

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        directory = File(context.cacheDir, testId).apply { check(mkdirs()) }
        database = ReaderDatabase.open(context, "$testId.db")
        importer = EpubImporter(context, database.readerDao(), File(directory, "library"))
    }

    @After
    fun tearDown() {
        database.close()
        context.deleteDatabase("$testId.db")
        directory.deleteRecursively()
    }

    @Test
    fun packsWholeSentencesWithDefaultCeilingOverflowAndLongSentenceRules() = runBlocking {
        val ch1 = listOf(numberedSentence("alpha", 18), numberedSentence("bravo", 21), numberedSentence("charlie", 19)).joinToString(" ")
        val ch2 = listOf(numberedSentence("delta", 14), numberedSentence("echo", 39)).joinToString(" ")
        val ch3 = listOf(numberedSentence("foxtrot", 14), numberedSentence("golf", 42)).joinToString(" ")
        val ch4 = listOf(numberedSentence("hotel", 10), numberedSentence("india", 74), numberedSentence("juliet", 10)).joinToString(" ")

        val epub = textEpub(
            directory,
            "rules.epub",
            "Test Book",
            listOf("One" to "<p>$ch1</p>", "Two" to "<p>$ch2</p>", "Three" to "<p>$ch3</p>", "Four" to "<p>$ch4</p>"),
        )
        importer.importBook(Uri.fromFile(epub)) {}
        val book = database.readerDao().observeBooks().first().single()
        val index = TextBookIndex(importer.indexDirectory(book.id))
        val chapters = index.chapters()
        assertEquals(4, chapters.size)

        val slides1 = index.slides(chapters[0], wordLimit = 50)
        assertEquals(2, slides1.size)
        assertEquals(39, slides1[0].wordCount())
        assertEquals(19, slides1[1].wordCount())
        assertTrue(slides1[0].paragraphs.single().text.endsWith("."))
        assertTrue(slides1[1].paragraphs.single().text.startsWith("Charlie"))

        val slides2 = index.slides(chapters[1], wordLimit = 50)
        assertEquals(1, slides2.size)
        assertEquals(53, slides2[0].wordCount())

        val slides3 = index.slides(chapters[2], wordLimit = 50)
        assertEquals(2, slides3.size)
        assertEquals(14, slides3[0].wordCount())
        assertEquals(42, slides3[1].wordCount())

        val slides4 = index.slides(chapters[3], wordLimit = 50)
        assertEquals(3, slides4.size)
        assertEquals(10, slides4[0].wordCount())
        assertEquals(74, slides4[1].wordCount())
        assertEquals(10, slides4[2].wordCount())
    }

    @Test
    fun keepsOpeningHeadingWithFirstPassageFlushesMidChapterHeadingAndMarksPageBreaks() = runBlocking {
        val body = """
            <h1>Chapter One</h1>
            <p>Rain falls over the harbor.</p>
            <p>Lanterns glow along the quay.</p>
            <h2>Part Two</h2>
            <p>Morning comes early. <span epub:type="pagebreak" title="42"/>Ships leave before noon.</p>
        """.trimIndent()
        val epub = textEpub(directory, "structure.epub", "Test Book", listOf("Harbor" to body))
        importer.importBook(Uri.fromFile(epub)) {}
        val book = database.readerDao().observeBooks().first().single()
        val index = TextBookIndex(importer.indexDirectory(book.id))
        val slides = index.slides(index.chapters().single(), wordLimit = 50)

        assertEquals(3, slides.size)

        assertFalse(slides[0].pageBreakBefore)
        assertNull(slides[0].pageBreakLabel)
        assertEquals(
            listOf(
                "Chapter One" to 1,
                "Rain falls over the harbor." to null,
                "Lanterns glow along the quay." to null,
            ),
            slides[0].paragraphs.map { it.text to it.headingLevel },
        )
        assertEquals(listOf(0, 1, 2), slides[0].paragraphs.map { requireNotNull(it.source).blockIndex })

        assertFalse(slides[1].pageBreakBefore)
        assertEquals(
            listOf("Part Two" to 2, "Morning comes early." to null),
            slides[1].paragraphs.map { it.text to it.headingLevel },
        )
        assertEquals(listOf(3, 4), slides[1].paragraphs.map { requireNotNull(it.source).blockIndex })

        assertTrue(slides[2].pageBreakBefore)
        assertEquals("42", slides[2].pageBreakLabel)
        assertEquals(listOf("Ships leave before noon." to null), slides[2].paragraphs.map { it.text to it.headingLevel })
        assertEquals(6, requireNotNull(slides[2].paragraphs.single().source).blockIndex)
    }

    @Test
    fun rebuildsWholeChapterSlidesWhenWordLimitChanges() = runBlocking {
        val sentences = (1..10).joinToString(" ") { i -> numberedSentence("mark$i", 12) }
        val epub = textEpub(directory, "anchor.epub", "Test Book", listOf("Long Chapter" to "<p>$sentences</p>"))
        importer.importBook(Uri.fromFile(epub)) {}
        val book = database.readerDao().observeBooks().first().single()
        val index = TextBookIndex(importer.indexDirectory(book.id))
        val chapter = index.chapters().single()

        val defaultSlides = index.slides(chapter, wordLimit = 50)
        assertTrue(defaultSlides.size >= 3)
        val anchor = requireNotNull(defaultSlides[1].startWord) // word 48

        // Growing to 80 repaginates from chapter start so slide 0 grows to 72 words and contains anchor 48.
        val widerSlides = index.slides(chapter, wordLimit = 80)
        assertEquals(2, widerSlides.size)
        assertEquals(72, widerSlides[0].wordCount())
        assertEquals(48, widerSlides[1].wordCount())
        assertTrue(anchor in requireNotNull(widerSlides[0].startWord) until requireNotNull(widerSlides[0].endWordExclusive))

        // Shrinking to 25 repaginates before, at, and after the anchor uniformly.
        val smallerSlides = index.slides(chapter, wordLimit = 25)
        assertEquals(5, smallerSlides.size)
        smallerSlides.forEach { assertEquals(24, it.wordCount()) }
        val smallerMatch = smallerSlides.single { s ->
            anchor in requireNotNull(s.startWord) until requireNotNull(s.endWordExclusive)
        }
        assertEquals(48, smallerMatch.startWord)
    }

    @Test
    fun doesNotSplitOnNonSentencePeriodsDuringIndexingOrReading() = runBlocking {
        val entries = listOf(
            "1. Introduction to the river journey across the valley",
            "Ch. 1. Arrival at St. James Harbor by Mr. Bennet and Dr. Watson",
            "I. Prologue by J. K. Rowling and Prof. Moriarty on Vol. 2, No. 4, pp. 12–14",
            "Chapter 1 ..... 12 covers e.g. boats, i.e. ferries, vs. trains, etc. in Sec. 5, Fig. 2",
        )
        val body = entries.joinToString("") { "<p>$it</p>" } +
            "<p>${numberedSentence("treaty", 10).dropLast(1)} in 1918. ${numberedSentence("peace", 12)}</p>"
        val epub = textEpub(directory, "abbreviations.epub", "Contents Test", listOf("Contents" to body))
        importer.importBook(Uri.fromFile(epub)) {}
        val book = database.readerDao().observeBooks().first().single()
        val indexDir = importer.indexDirectory(book.id)
        val index = TextBookIndex(indexDir)
        val chapter = index.chapters().single()

        // Word limit 6 forces a split at every eligible sentence break.
        val slides = index.slides(chapter, wordLimit = 6)
        val rendered = slides.flatMap { it.paragraphs }.map { it.text }
        entries.forEach { expected ->
            assertTrue("Expected unsplit entry: $expected, got $rendered", expected in rendered)
        }
        assertTrue(rendered.any { it.endsWith("in 1918.") })
        assertTrue(rendered.any { it.startsWith("Peace") })

        // Simulate a pre-existing book index on disk whose sentenceEnds still contain raw "." breaks.
        val rawLine = "1. Arrival by Mr. Bennet and J. K. Rowling in Ch. 1. End."
        val syntheticDir = File(directory, "legacy-index").apply { check(mkdirs()) }
        File(syntheticDir, "index.json").writeText(
            """{"version":1,"sections":[{"entry":"ch0.xhtml","title":"Old","wordStart":0,"wordCount":12,"blocks":"section-0.json"}],"wordCount":12}""",
        )
        val wordStarts = Regex("\\w+").findAll(rawLine).joinToString(",") { "[${it.range.first},${it.range.last + 1}]" }
        val rawDotEnds = rawLine.mapIndexedNotNull { idx, c -> if (c == '.') idx + 1 else null }.joinToString(",")
        File(syntheticDir, "section-0.json").writeText(
            """[{"kind":"paragraph","text":"$rawLine","wordStart":0,"wordOffsets":[$wordStarts],"wordCount":12,"sentenceEnds":[$rawDotEnds]}]""",
        )
        val legacyIndex = TextBookIndex(syntheticDir)
        val legacySlides = legacyIndex.slides(legacyIndex.chapters().single(), wordLimit = 4)
        assertEquals(listOf(rawLine to null), legacySlides.single().paragraphs.map { it.text to it.headingLevel })
        val legacySource = requireNotNull(legacySlides.single().paragraphs.single().source)
        assertEquals(0, legacySource.chapterIndex)
        assertEquals(0, legacySource.blockIndex)
        assertEquals(0, legacySource.charStart)
        assertEquals(rawLine.length, legacySource.charEndExclusive)
    }

    @Test
    fun preservesExactSelectionAndHighlightIntersectionAcrossRepagination() = runBlocking {
        val body = """
            <p>The silver lantern lit the dark stone quay tonight. The silver lantern lit the wide wooden pier tomorrow. Calm boats drifted past the quiet outer reef.</p>
            <p>Don't leave the cafe&#x0301; before the &#x1F30A; tide turns.</p>
        """.trimIndent()
        val epub = textEpub(directory, "repaginate-selection.epub", "Selection Test", listOf("Harbor" to body))
        importer.importBook(Uri.fromFile(epub)) {}
        val book = database.readerDao().observeBooks().first().single()
        val index = TextBookIndex(importer.indexDirectory(book.id))
        val chapter = index.chapters().single()

        val slides50 = index.slides(chapter, wordLimit = 50)
        val slides20 = index.slides(chapter, wordLimit = 20)
        val slides100 = index.slides(chapter, wordLimit = 100)

        val p0 = slides50.first().paragraphs.first()
        val firstOcc = p0.text.indexOf("silver lantern")
        val secondOcc = p0.text.indexOf("silver lantern", startIndex = firstOcc + 1)
        assertTrue(secondOcc > firstOcc)

        val encoded = PassageSelectionCodec.encodeParagraph(p0.text, paragraphIndex = 0)
        val secondSelection = requireNotNull(
            PassageSelectionCodec.decodeSelection(
                paragraphs = slides50.first().paragraphs,
                selectedTexts = listOf(encoded.subSequence(secondOcc, secondOcc + "silver lantern".length)),
            ),
        )
        assertEquals("silver lantern", secondSelection.text)
        assertEquals(TextSourcePosition(0, 0, secondOcc), secondSelection.range.start)
        assertEquals(TextSourcePosition(0, 0, secondOcc + "silver lantern".length), secondSelection.range.endExclusive)

        // Intersecting across word limits 20 and 100 highlights ONLY the second occurrence.
        for (slides in listOf(slides20, slides100)) {
            val matches = slides.flatMap { slide ->
                slide.paragraphs.mapNotNull { paragraph ->
                    TextSourceMapper.intersect(secondSelection.range, paragraph)?.let { slice ->
                        paragraph to paragraph.text.substring(slice.start, slice.endExclusive)
                    }
                }
            }
            assertEquals(1, matches.size)
            assertEquals("silver lantern", matches.single().second)
            assertTrue(matches.single().first.text.contains("pier tomorrow"))
        }

        // A selection spanning across sentence 1 into sentence 2 appears on BOTH split slides at wordLimit = 10.
        val crossStart = p0.text.indexOf("quay tonight.")
        val crossEnd = secondOcc + "silver lantern".length
        val crossSelection = requireNotNull(
            PassageSelectionCodec.decodeSelection(
                paragraphs = slides50.first().paragraphs,
                selectedTexts = listOf(encoded.subSequence(crossStart, crossEnd)),
            ),
        )
        val slides10 = index.slides(chapter, wordLimit = 10)
        val splitSlices = slides10.flatMap { slide ->
            slide.paragraphs.mapNotNull { paragraph ->
                TextSourceMapper.intersect(crossSelection.range, paragraph)?.let { slice ->
                    paragraph.text.substring(slice.start, slice.endExclusive)
                }
            }
        }
        assertEquals(listOf("quay tonight.", "The silver lantern"), splitSlices)
    }

    private fun TextSlide.wordCount(): Int =
        requireNotNull(endWordExclusive) - requireNotNull(startWord)
}
