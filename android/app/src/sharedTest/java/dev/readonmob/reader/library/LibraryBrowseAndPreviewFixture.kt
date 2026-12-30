package dev.readonmob.reader.library

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.BookCoverCache
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.LibraryBookItem
import java.io.File
import org.junit.After
import org.junit.Before
import org.junit.Rule

internal abstract class LibraryBrowseAndPreviewFixture {
    @get:Rule
    val composeRule = createComposeRule()

    protected lateinit var tempDir: File

    @Before
    fun setUp() {
        BookCoverCache.clear()
        val cacheDir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        tempDir = File(cacheDir, "library-browse-test-${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        BookCoverCache.clear()
        tempDir.deleteRecursively()
    }

    protected fun activeBook(suffix: String, title: String, author: String, resumeWord: Int?): LibraryBookItem =
        LibraryBookItem(
            book = BookEntity(
                id = suffix.repeat(64).take(64),
                title = title,
                author = author,
                wordCount = 300,
                importedAtMillis = suffix[0].code.toLong(),
            ),
            finishedRunCount = 0,
            hasActiveRun = resumeWord != null,
            firstFinishedAtMillis = null,
            activeResumeWord = resumeWord,
        )
}
