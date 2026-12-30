package dev.readonmob.reader.text

import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.epub.BookPicture
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
class PictureStepsJvmTest {
    private val folder: File = Files.createTempDirectory("readonmob-picture-steps").toFile()

    @After
    fun tearDown() {
        folder.deleteRecursively()
    }

    @Test
    fun aPictureEndsThePassageBeforeItAndStandsAloneAlsoFirstAndLast() {
        File(folder, "index.json").writeText(
            """{"version":1,"sections":[{"wordStart":0,"wordCount":6,"blocks":"section-0.json"}]}""",
        )
        File(folder, "section-0.json").writeText("[" + block("One two.", 0) + "," + block("Three four.", 2) + "," + block("Five six.", 4) + "]")
        val index = TextBookIndex(folder)
        val chapter = index.chapters().single()
        val pictures = listOf(picture("a", 0), picture("b", 2), picture("c", 2), picture("d", BookPicture.AT_END))

        val slides = index.slides(chapter, wordLimit = 50, pictures = pictures)

        assertEquals(
            listOf("a", "One two.|Three four.", "b", "c", "Five six.", "d"),
            slides.map { slide -> slide.picture?.entry ?: slide.paragraphs.joinToString("|") { it.text } },
        )
        assertEquals(listOf(null, 0, null, null, 4, null), slides.map { it.startWord })
        assertEquals(listOf("One two.|Three four.|Five six."), index.slides(chapter, wordLimit = 50).map { slide -> slide.paragraphs.joinToString("|") { it.text } })
    }

    private fun picture(entry: String, block: Int) = BookPicture(entry, block, 400, 300, description = null)

    private fun block(text: String, wordStart: Int): String {
        val space = text.indexOf(' ')
        return """{"kind":"paragraph","text":"$text","wordStart":$wordStart,"wordOffsets":[[0,$space],[${space + 1},${text.length - 1}]],""" +
            """"wordCount":2,"sentenceEnds":[${text.length}]}"""
    }
}
