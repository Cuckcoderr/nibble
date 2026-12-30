package dev.readonmob.reader.epub

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EpubImportFlowJvmTest {

    @Test
    fun sanitizesFileNamesWithoutLeakingPathsOrOpaqueIds() {
        assertEquals("Pride and Prejudice.epub", sanitizeImportFileName("Pride and Prejudice.epub"))
        assertEquals("My Book.epub", sanitizeImportFileName("/storage/emulated/0/Download/My  Book.epub"))
        assertEquals("novel.epub", sanitizeImportFileName("C:\\Users\\reader\\Books\\novel.epub"))
        assertEquals("clean name.epub", sanitizeImportFileName("  clean\n\tname.epub  "))
        assertNull(sanitizeImportFileName("   \n\t  "))
        assertNull(sanitizeImportFileName(null))

        assertEquals(
            "Moby Dick.epub",
            fallbackImportFileNameFromPathSegment("primary:Download/Moby Dick.epub"),
        )
        assertNull(fallbackImportFileNameFromPathSegment("document:42"))
        assertNull(fallbackImportFileNameFromPathSegment("42"))

        assertEquals("Pride and Prejudice", fallbackBookTitle("Pride and Prejudice.epub"))
        assertEquals("Draft Story", fallbackBookTitle("Draft Story.EPUB"))
        assertNull(fallbackBookTitle(".epub"))
        assertNull(fallbackBookTitle("   "))
    }

    @Test
    fun computesBoundedProgressFraction() {
        assertNull(importProgressFraction(50, 0))
        assertNull(importProgressFraction(50, -10))
        assertEquals(0f, importProgressFraction(-5, 100)!!, 0.0001f)
        assertEquals(0.25f, importProgressFraction(25, 100)!!, 0.0001f)
        assertEquals(1f, importProgressFraction(250, 100)!!, 0.0001f)
    }

    @Test
    fun tracksSuccessDuplicateAndExactBookIdThroughController() = runTest {
        val exactId = "a1".repeat(32)
        var duplicate = false
        val controller = EpubImportController<String>(
            scope = this,
            runImport = { _, onState ->
                onState(EpubImportState.Copying(512, 1024, "story.epub"))
                onState(EpubImportState.Indexing(1, 3, "story.epub"))
                onState(EpubImportState.Saving("story.epub"))
                EpubImportState.Imported(
                    bookId = exactId,
                    title = "River Story",
                    alreadyInLibrary = duplicate,
                    fileName = "story.epub",
                )
            },
        )

        controller.importBook("content://books/story.epub")
        advanceUntilIdle()
        val firstResult = controller.state.value as EpubImportState.Imported
        assertEquals(exactId, firstResult.bookId)
        assertEquals("River Story", firstResult.title)
        assertFalse(firstResult.alreadyInLibrary)
        assertEquals("story.epub", firstResult.fileName)

        duplicate = true
        controller.importBook("content://books/story-copy.epub")
        advanceUntilIdle()
        val duplicateResult = controller.state.value as EpubImportState.Imported
        assertEquals(exactId, duplicateResult.bookId)
        assertTrue(duplicateResult.alreadyInLibrary)

        controller.dismiss()
        assertEquals(EpubImportState.Idle, controller.state.value)
    }

    @Test
    fun preservesFileNameOnCancelBlocksCancelDuringSavingAndAllowsRetry() = runTest {
        val copyGate = CompletableDeferred<Unit>()
        val savingGate = CompletableDeferred<Unit>()
        var attempts = 0
        val controller = EpubImportController<String>(
            scope = this,
            runImport = { _, onState ->
                attempts++
                if (attempts == 1) {
                    onState(EpubImportState.Copying(128, 1024, "draft.epub"))
                    copyGate.await()
                }
                onState(EpubImportState.Saving("draft.epub"))
                savingGate.await()
                EpubImportState.Imported("b2".repeat(32), "Draft", alreadyInLibrary = false, fileName = "draft.epub")
            },
        )

        controller.importBook("content://books/draft.epub")
        runCurrent()
        assertTrue(controller.state.value.isInProgress)

        // Concurrent import calls are ignored while active.
        controller.importBook("content://books/other.epub")
        assertEquals(1, attempts)

        // Dismiss is ignored while active.
        controller.dismiss()
        assertTrue(controller.state.value.isInProgress)

        controller.cancel()
        advanceUntilIdle()
        assertEquals(EpubImportState.Cancelled(fileName = "draft.epub"), controller.state.value)

        // Retry after cancel reaches Saving, where cancel() must not abort publish.
        controller.importBook("content://books/draft.epub")
        runCurrent()
        assertEquals(EpubImportState.Saving("draft.epub"), controller.state.value)
        controller.cancel()
        runCurrent()
        assertEquals(EpubImportState.Saving("draft.epub"), controller.state.value)

        savingGate.complete(Unit)
        advanceUntilIdle()
        val imported = controller.state.value as EpubImportState.Imported
        assertEquals("b2".repeat(32), imported.bookId)
        assertEquals(2, attempts)
    }

    @Test
    fun mapsAllFailureReasonsAndNeverExposesRawExceptionMessages() = runTest {
        for (reason in EpubImportFailure.entries) {
            val controller = EpubImportController<String>(
                scope = this,
                runImport = { _, onState ->
                    onState(EpubImportState.Copying(0, 100, "broken.epub"))
                    throw EpubImportException(reason, fileName = "broken.epub")
                },
            )
            controller.importBook("content://books/broken.epub")
            advanceUntilIdle()
            assertEquals(EpubImportState.Failed(reason, "broken.epub"), controller.state.value)
        }

        val unexpectedController = EpubImportController<String>(
            scope = this,
            runImport = { _, onState ->
                onState(EpubImportState.Copying(16, 100, "secret.epub"))
                error("Private file path /data/secret/book.epub")
            },
        )
        unexpectedController.importBook("content://books/secret.epub")
        advanceUntilIdle()
        assertEquals(
            EpubImportState.Failed(EpubImportFailure.STORAGE_ERROR, "secret.epub"),
            unexpectedController.state.value,
        )
    }
}
