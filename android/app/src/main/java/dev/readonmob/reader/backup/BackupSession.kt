package dev.readonmob.reader.backup

import android.app.Activity
import android.content.Context
import android.content.res.Resources
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.readonmob.reader.R
import dev.readonmob.reader.backup.RestoreTransactionStore.Companion.isOutOfSpace
import dev.readonmob.reader.data.ReaderDatabase
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What Backup and Restore show: the counts, the comparison with a chosen copy, the running work and its result.
 * The app keeps one session, and [scope] lives as long as the app. So the work goes on when the phone turns or the reader
 * leaves the screen, and its result is still there when they come back.
 */
@Stable
internal class BackupSession(
    private val context: Context,
    private val database: ReaderDatabase,
    private val manager: LocalBackupManager,
    private val scope: CoroutineScope,
) {
    private enum class Work { SAVING, CHECKING, RESTORING }

    private var work by mutableStateOf<Work?>(null)
    val busy get() = work != null

    /** The result of the last work, or null while a copy is saved. */
    var status by mutableStateOf<String?>(null)
        private set
    var statusIsError by mutableStateOf(false)
        private set
    private var resultLabel by mutableStateOf<Int?>(null)
    val message: String? get() = resultLabel?.let { context.getString(it) } ?: status

    fun dismissMessage() {
        if (busy) return
        resultLabel = null
        status = null
        statusIsError = false
    }
    var stats by mutableStateOf<BackupLibraryStats?>(null)
        private set
    var pendingPreview by mutableStateOf<BackupPreview?>(null)
        private set
    var pendingComparison by mutableStateOf<RestoreComparison?>(null)
        private set

    /** The first job looks for a save that Android cut off by closing the app. Any other work waits for it. */
    private var job: Job = scope.launch {
        manager.unfinishedSave.remove()?.let { removed -> if (!busy && status == null) fail(notSaved(removed)) }
    }

    fun refreshStats() {
        scope.launch { stats = BackupSummaryLoader.load(database, File(context.filesDir, "library/books")) }
    }

    /** Closes the comparison, or stops the check of a chosen file. A running save or restore goes on. */
    fun discardPreview() {
        if (work == Work.CHECKING) job.cancel()
        if (busy) return
        val preview = pendingPreview ?: return
        pendingPreview = null
        pendingComparison = null
        scope.launch(Dispatchers.IO) { preview.discard() }
    }

    fun export(uri: Uri, includeEpubs: Boolean) = start(Work.SAVING) {
        val saved = manager.exportBackup(uri, includeEpubs)
        backupSaved(context.resources, saved.bookCount, saved.includedEpubCount)
    }

    fun selectRestoreFile(uri: Uri) {
        discardPreview()
        start(Work.CHECKING) {
            val preview = manager.previewBackup(uri)
            pendingComparison = try {
                RestoreComparisonBuilder.build(preview, database)
            } catch (error: Throwable) {
                withContext(NonCancellable + Dispatchers.IO) { preview.discard() }
                throw error
            }
            pendingPreview = preview
            null
        }
    }

    fun confirmRestore(choice: RestoreConflictChoice) {
        val preview = pendingPreview ?: return
        start(Work.RESTORING) {
            try {
                val restored = manager.applyRestore(preview, choice)
                backupRestored(context.resources, restored.bookCount, restored.restoredEpubCount, restored.noteCount)
            } finally {
                pendingPreview = null
                pendingComparison = null
                refreshStats()
            }
        }
    }

    /** Runs one piece of work at a time. [block] returns the words for its result, or null if the screen shows it. */
    private fun start(next: Work, block: suspend () -> String?) {
        if (busy) return
        work = next
        resultLabel = null
        status = if (next == Work.CHECKING) context.getString(R.string.backup_reading_file) else null
        statusIsError = false
        val before = job
        job = scope.launch {
            try {
                before.join()
                status = block()
                resultLabel = when (next) {
                    Work.SAVING -> R.string.backup_saved_notice
                    Work.RESTORING -> R.string.restore_complete_notice
                    Work.CHECKING -> null
                }
            } catch (cancelled: CancellationException) {
                status = null
                throw cancelled
            } catch (error: Exception) {
                fail(words(error))
            } finally {
                work = null
            }
        }
    }

    private fun fail(message: String) {
        status = message
        statusIsError = true
    }

    private fun words(error: Exception): String = when {
        work == Work.SAVING && error.isOutOfSpace() -> because(R.string.backup_error_no_space, error)
        error is BackupTooLargeException || error.cause is BackupTooLargeException -> because(R.string.backup_error_too_large, error)
        error is BackupNotSavedException -> notSaved(error.fileRemoved)
        error is BackupFormatException && error.plain -> context.getString(R.string.backup_error_with_reason, error.message)
        error is BackupFormatException -> context.getString(R.string.backup_error_damaged_file)
        else -> context.getString(R.string.settings_backup_error)
    }

    /** The [reason], and what the reader has to do if an unfinished file is still there. */
    private fun because(reason: Int, error: Exception): String {
        val fileLeft = error is BackupNotSavedException && !error.fileRemoved
        return context.getString(reason) + if (fileLeft) " " + notSaved(fileRemoved = false) else ""
    }

    private fun notSaved(fileRemoved: Boolean) =
        context.getString(if (fileRemoved) R.string.backup_error_not_saved else R.string.backup_error_not_saved_file_left)
}

/** The session of the app. A comparison closes when the reader closes the app, but not when the phone turns. */
@Composable
internal fun rememberBackupSession(activity: Activity, session: BackupSession): BackupSession {
    DisposableEffect(session) { onDispose { if (activity.isFinishing) session.discardPreview() } }
    return session
}

/** A count of one has words of its own, on a phone in any language. */
private fun Resources.counted(count: Int, one: Int, other: Int) = if (count == 1) getString(one) else getString(other, count)

private fun Resources.books(count: Int) = counted(count, R.string.restore_count_book_one, R.string.restore_count_book_other)

private fun Resources.epubs(count: Int) = counted(count, R.string.settings_backup_epub_one, R.string.settings_backup_epub_other)

internal fun backupSaved(resources: Resources, books: Int, epubs: Int): String =
    resources.getString(R.string.settings_backup_exported, resources.books(books), resources.epubs(epubs))

internal fun backupRestored(resources: Resources, books: Int, epubs: Int, notes: Int): String = resources.getString(
    R.string.settings_backup_restored, resources.books(books), resources.epubs(epubs),
    resources.counted(notes, R.string.settings_backup_note_one, R.string.settings_backup_note_other),
)
