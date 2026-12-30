package dev.readonmob.reader.library

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.BookCoverCache
import dev.readonmob.reader.BookCoverRequest
import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.epub.EpubImportState
import dev.readonmob.reader.readerColorScheme
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
internal class LibraryCoverDecodeTest : LibraryBrowseAndPreviewFixture() {
    @Test
    fun mixedCoverAspectRatiosUseBoundedDecodeEditionRevisionCacheAndAccessibleAuthor(): Unit = runBlocking {
        val tallFile = writePng("tall.png", width = 400, height = 700, color = Color.DKGRAY)
        val wideFile = writePng("wide.png", width = 700, height = 350, color = Color.BLUE)

        val tallBook = activeBook("a", "Tall Cover Edition", "Tall Author", resumeWord = 10)
        val wideBook = activeBook("b", "Wide Cover Edition", "Wide Author", resumeWord = 12)

        // Each book fits its space and keeps the proportion of its own cover, without cropping.
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        fun request(file: File, book: LibraryBookItem) =
            BookCoverRequest(file, book.book.id, book.book.title, book.book.author, widthPx = 180, heightPx = 252)
        val drawnTall = requireNotNull(BookCoverCache.load(context, request(tallFile, tallBook)))
        val drawnWide = requireNotNull(BookCoverCache.load(context, request(wideFile, wideBook)))
        assertEquals(1.75f, drawnTall.fit.height / drawnTall.fit.width, 0.01f)
        assertEquals(0.5f, drawnWide.fit.height / drawnWide.fit.width, 0.01f)
        for (book in listOf(drawnTall, drawnWide)) assertTrue(book.fit.span <= 180.5f && book.fit.height <= 252.5f)
        assertSame(drawnTall, BookCoverCache.peek(request(tallFile, tallBook)))
        assertSame("Not drawn twice", drawnTall, BookCoverCache.load(context, request(tallFile, tallBook)))

        // A new cover file replaces the old drawing.
        val updatedWide = writePng("wide.png", width = 500, height = 500, color = Color.GREEN)
        updatedWide.setLastModified(System.currentTimeMillis() + 5_000L)
        val redrawn = requireNotNull(BookCoverCache.load(context, request(updatedWide, wideBook)))
        assertEquals(1f, redrawn.fit.height / redrawn.fit.width, 0.01f)

        // A missing or damaged picture becomes a cloth book of ordinary shape.
        val damaged = File(updatedWide.parentFile, "damaged.png").apply { writeText("not a picture") }
        val cloth = requireNotNull(BookCoverCache.load(context, request(damaged, activeBook("c", "No Cover", "Someone", resumeWord = 3))))
        assertEquals(1.5f, cloth.fit.height / cloth.fit.width, 0.01f)

        // Both books stand on the same line, and TalkBack reads the title and author.
        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                Box(Modifier.size(412.dp, 800.dp)) {
                    LibraryScreen(
                        state = LibraryUiState.Ready(
                            allBooks = listOf(tallBook, wideBook),
                            currentlyReading = listOf(tallBook, wideBook),
                            shelves = emptyList(),
                            unshelvedFinished = emptyList(),
                        ),
                        importState = EpubImportState.Idle,
                        coverFile = { id -> if (id == tallBook.book.id) tallFile else updatedWide },
                        onImport = {},
                        onCancelImport = {},
                        onDismissImport = {},
                        onOpenBook = {},
                        onOpenDetails = {},
                        onRereadBook = {},
                        onCreateShelf = {},
                        onRenameShelf = { _, _ -> },
                        onDeleteShelf = {},
                        onMoveShelf = { _, _ -> },
                        onSetBookShelves = { _, _ -> },
                        onMoveBookOnShelf = { _, _, _ -> },
                        gridView = true,
                        onGridViewChange = {},
                    )
                }
            }
        }

        val tallBounds = composeRule.onNodeWithContentDescription("Tall Cover Edition, Tall Author").assertIsDisplayed().getUnclippedBoundsInRoot()
        val wideBounds = composeRule.onNodeWithContentDescription("Wide Cover Edition, Wide Author").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(tallBounds.bottom.value, wideBounds.bottom.value, 1f)
        assertTrue("Not overlapping", wideBounds.left >= tallBounds.right)
    }

    private fun writePng(name: String, width: Int, height: Int, color: Int): File {
        val file = File(tempDir, name)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        try {
            file.outputStream().buffered().use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } finally {
            bitmap.recycle()
        }
        return file
    }
}
