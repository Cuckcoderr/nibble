package dev.readonmob.reader.text

import dev.readonmob.reader.AndroidHostTest
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
class TextBookIndexProvenanceJvmTest {
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("text-book-index-provenance").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun matchesInOnePartOpenTheirFirstWordAndTheLimitStopsTheSearch() {
        val texts = listOf("Glass compass, GLASS compass.", "Another glass compass.")
        File(tempDir, "index.json").writeText(
            """{"version":1,"sections":[{"wordStart":0,"wordCount":7,"blocks":"section-0.json"}]}""",
        )
        File(tempDir, "section-0.json").writeText(
            texts.mapIndexed { index, text ->
                blockJson("paragraph", null, text, index * 4, wordOffsetsOf(text), listOf(text.length))
            }.joinToString(prefix = "[", postfix = "]"),
        )

        val index = TextBookIndex(tempDir)
        assertEquals(listOf(0, 5), index.passages(" glass compass ").map { it.word })
        assertEquals(listOf("Glass compass, GLASS compass", "Another glass compass"), index.passages("glass").map { it.text })
        assertEquals(listOf(0), index.passages("glass", limit = 1).map { it.word })
        // A word that another result already shows is left out, and the next one in the same part opens the book.
        assertEquals(listOf(2, 5), index.passages("glass", leaveOut = { it == 0 }).map { it.word })
        assertEquals(listOf(5), index.passages("glass", leaveOut = { it < 4 }).map { it.word })
    }

    @Test
    fun passageNotesNeedAtLeastOneSharedWord() {
        val slide = TextSlide(emptyList(), startWord = 26, endWordExclusive = 29)
        assertTrue(slide.overlapsWords(25, 27))
        assertTrue(slide.overlapsWords(26, 29))
        assertTrue(slide.overlapsWords(28, 32))
        assertTrue(!slide.overlapsWords(0, 26))
        assertTrue(!slide.overlapsWords(29, 35))
        assertTrue(!slide.overlapsWords(27, 27))
        assertTrue(!TextSlide.BLANK.overlapsWords(0, 26))
    }

    @Test
    fun aPassageFromAChosenWordStartsAtThatSentenceAndAWholeChapterKeepsItsOrnament() {
        val first = "One two three. Four five six. "
        val last = "Seven eight nine."
        File(tempDir, "index.json").writeText(
            """{"version":1,"sections":[{"wordStart":10,"wordCount":9,"blocks":"section-0.json"}]}""",
        )
        File(tempDir, "section-0.json").writeText(
            listOf(
                blockJson("paragraph", null, "* * *", 10, emptyList(), listOf(5)),
                blockJson("paragraph", null, first, 10, wordOffsetsOf(first), listOf(15, first.length)),
                blockJson("paragraph", null, last, 16, wordOffsetsOf(last), listOf(last.length)),
            ).joinToString(prefix = "[", postfix = "]"),
        )
        val index = TextBookIndex(tempDir)
        val chapter = index.chapters().single()

        assertEquals("* * *", index.slides(chapter, wordLimit = 50).first().paragraphs.first().text)
        val fromSecondSentence = index.slides(chapter, wordLimit = 3, fromWord = 13)
        assertEquals(listOf(13, 16), fromSecondSentence.map { it.startWord })
        assertEquals("Four five six.", fromSecondSentence.first().paragraphs.single().text)
        assertEquals(listOf(13), index.slides(chapter, wordLimit = 50, fromWord = 13).map { it.startWord })
    }

    @Test
    fun retainsExactSourceCoordinatesAcrossRepaginationAndTrimmedWhitespace() {
        val block0 = "Harbor Mist"
        val block1 = (
            "The copper lantern lit the dark stone quay tonight. " +
                "The copper lantern lit the wide wooden pier tomorrow. " +
                "Quiet ferries waited beneath the pale morning fog."
            )
        val block2 = "Don't forget cafe\u0301 \uD83C\uDF0A at dawn."

        val b0Words = wordOffsetsOf(block0)
        val b1Words = wordOffsetsOf(block1)
        val b2Words = wordOffsetsOf(block2)
        val b1SentenceEnds = listOf(
            block1.indexOf("tonight.") + "tonight.".length + 1,
            block1.indexOf("tomorrow.") + "tomorrow.".length + 1,
            block1.length,
        )
        val totalWords = b0Words.size + b1Words.size + b2Words.size

        File(tempDir, "index.json").writeText(
            """{"version":1,"sections":[{"entry":"ch0.xhtml","title":"Harbor","wordStart":0,"wordCount":$totalWords,"blocks":"section-0.json"}],"wordCount":$totalWords}""",
        )
        File(tempDir, "section-0.json").writeText(
            buildString {
                append('[')
                append(blockJson("heading", level = 1, text = block0, wordStart = 0, words = b0Words, sentenceEnds = listOf(block0.length)))
                append(',')
                append(blockJson("paragraph", level = null, text = block1, wordStart = b0Words.size, words = b1Words, sentenceEnds = b1SentenceEnds))
                append(',')
                append(blockJson("paragraph", level = null, text = block2, wordStart = b0Words.size + b1Words.size, words = b2Words, sentenceEnds = listOf(block2.length)))
                append(']')
            },
        )

        val blocksByIndex = mapOf(0 to block0, 1 to block1, 2 to block2)
        val index = TextBookIndex(tempDir)
        val chapter = index.chapters().single()

        val slides50 = index.slides(chapter, wordLimit = 50)
        val slides12 = index.slides(chapter, wordLimit = 12)
        val slides100 = index.slides(chapter, wordLimit = 100)

        // Every paragraph at every word limit maps back verbatim to its immutable block slice.
        for (slides in listOf(slides50, slides12, slides100)) {
            for (slide in slides) {
                for (paragraph in slide.paragraphs) {
                    val src = requireNotNull(paragraph.source)
                    val original = requireNotNull(blocksByIndex[src.blockIndex])
                    assertEquals(0, src.chapterIndex)
                    assertEquals(paragraph.text.length, src.charEndExclusive - src.charStart)
                    assertEquals(paragraph.text, original.substring(src.charStart, src.charEndExclusive))
                }
            }
        }

        // Select the second "copper lantern" in block 1 at wordLimit = 50.
        val slideWithBlock1 = slides50.first { s -> s.paragraphs.any { it.source?.blockIndex == 1 } }
        val pIndex = slideWithBlock1.paragraphs.indexOfFirst { it.source?.blockIndex == 1 }
        val p1 = slideWithBlock1.paragraphs[pIndex]
        val firstOcc = p1.text.indexOf("copper lantern")
        val secondOcc = p1.text.indexOf("copper lantern", startIndex = firstOcc + 1)
        assertTrue(secondOcc > firstOcc)

        val encoded = PassageSelectionCodec.encodeParagraph(p1.text, pIndex)
        val selected = PassageSelectionCodec.decodeSelection(
            paragraphs = slideWithBlock1.paragraphs,
            selectedTexts = listOf(encoded.subSequence(secondOcc, secondOcc + "copper lantern".length)),
        )
        assertNotNull(selected)
        assertEquals("copper lantern", selected!!.text)
        assertEquals(TextSourcePosition(0, 1, secondOcc), selected.range.start)
        assertEquals(TextSourcePosition(0, 1, secondOcc + "copper lantern".length), selected.range.endExclusive)

        // Repaginate to 12 words (splits block 1 across slides) and to 100 words (merges all).
        // Verify ONLY the second occurrence matches in both layouts.
        for (slides in listOf(slides12, slides100)) {
            val hits = slides.flatMap { slide ->
                slide.paragraphs.mapNotNull { paragraph ->
                    TextSourceMapper.intersect(selected.range, paragraph)?.let { slice ->
                        Triple(paragraph.source!!.blockIndex, slice, paragraph.text.substring(slice.start, slice.endExclusive))
                    }
                }
            }
            assertEquals(1, hits.size)
            assertEquals(1, hits.single().first)
            assertEquals("copper lantern", hits.single().third)
            // Verify it hit the sentence containing "pier", not "quay".
            val matchingParagraph = slides.flatMap { it.paragraphs }.single { TextSourceMapper.intersect(selected.range, it) != null }
            assertTrue(matchingParagraph.text.contains("pier"))
        }
    }

    private fun wordOffsetsOf(text: String): List<Pair<Int, Int>> =
        Regex("[\\p{L}\\p{M}\\p{N}']+").findAll(text).map { it.range.first to (it.range.last + 1) }.toList()

    private fun blockJson(
        kind: String,
        level: Int?,
        text: String,
        wordStart: Int,
        words: List<Pair<Int, Int>>,
        sentenceEnds: List<Int>,
    ): String {
        val escaped = text.replace("\\", "\\\\").replace("\"", "\\\"")
        val offsetsJson = words.joinToString(",") { "[${it.first},${it.second}]" }
        val endsJson = sentenceEnds.joinToString(",")
        val levelPart = level?.let { """"level":$it,""" } ?: ""
        return """{"kind":"$kind",$levelPart"text":"$escaped","wordStart":$wordStart,"wordOffsets":[$offsetsJson],"wordCount":${words.size},"sentenceEnds":[$endsJson]}"""
    }
}
