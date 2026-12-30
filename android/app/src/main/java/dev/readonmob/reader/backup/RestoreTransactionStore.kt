package dev.readonmob.reader.backup

import android.system.ErrnoException
import android.system.OsConstants
import dev.readonmob.reader.data.ReaderDao
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.epub.AddedFiles
import dev.readonmob.reader.text.TextBookIndex
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal interface BackupFileOps {
    fun usableSpaceBytes(directory: File): Long
    fun moveDirectory(source: File, destination: File)
    fun writeAtomically(target: File, content: String)
}

internal object DefaultBackupFileOps : BackupFileOps {
    override fun usableSpaceBytes(directory: File): Long {
        var current: File? = directory
        while (current != null && !current.exists()) {
            current = current.parentFile
        }
        return current?.usableSpace ?: 0L
    }

    override fun moveDirectory(source: File, destination: File) {
        if (!source.exists()) throw IOException("Source directory does not exist: ${source.name}")
        val parent = destination.parentFile ?: throw IOException("Destination has no parent: ${destination.path}")
        if (!parent.mkdirs() && !parent.isDirectory) {
            throw IOException("Couldn't create directory: ${parent.name}")
        }
        if (source.renameTo(destination)) return

        val requiredBytes = directorySize(source)
        if (usableSpaceBytes(parent) < requiredBytes) {
            throw BackupInsufficientSpaceException("Not enough free storage space to publish restored files.")
        }
        val siblingTemp = File(parent, ".${destination.name}.tmp-${UUID.randomUUID()}")
        try {
            if (!source.copyRecursively(siblingTemp, overwrite = true)) {
                throw IOException("Couldn't copy staged files into library directory.")
            }
            if (!siblingTemp.renameTo(destination)) {
                throw IOException("Couldn't move copied files into final destination.")
            }
            source.deleteRecursively()
        } catch (error: Exception) {
            siblingTemp.deleteRecursively()
            throw error
        }
    }

    override fun writeAtomically(target: File, content: String) {
        val parent = target.parentFile ?: throw IOException("Target has no parent: ${target.path}")
        if (!parent.mkdirs() && !parent.isDirectory) {
            throw IOException("Couldn't create journal directory.")
        }
        val tmp = File(parent, "${target.name}.tmp")
        val bytes = content.toByteArray(Charsets.UTF_8)
        FileOutputStream(tmp).use { out ->
            out.write(bytes)
            out.flush()
            runCatching { out.fd.sync() }
        }
        if (tmp.renameTo(target)) return

        // On Windows/filesystems where renameTo fails when target exists, retain a .bak copy during swap.
        val backup = File(parent, "${target.name}.bak")
        if (backup.exists()) backup.delete()
        val movedExisting = target.exists() && target.renameTo(backup)
        if (tmp.renameTo(target)) {
            if (movedExisting) backup.delete()
            return
        }
        if (movedExisting && !target.exists()) {
            backup.renameTo(target)
        }
        tmp.delete()
        throw IOException("Couldn't atomically write ${target.name}.")
    }

    private fun directorySize(dir: File): Long =
        dir.walkTopDown().filter(File::isFile).sumOf(File::length)
}

internal interface RestoreTestHooks {
    suspend fun beforeDbTransaction(txDir: File) {}
    suspend fun insideDbTransaction() {}
    suspend fun afterDbCommitBeforeJournalUpdate(txDir: File) {}
    suspend fun afterDbCommitBeforeFilePublish(txDir: File) {}
    suspend fun afterPriorMovedBeforePublish(bookId: String, txDir: File) {}
    suspend fun afterEditionPublished(bookId: String, txDir: File) {}
    suspend fun afterFilePublishBeforeSettingsApply(txDir: File) {}

    object None : RestoreTestHooks
}

internal enum class RestoreJournalState { PREPARED, COMMITTED }

internal data class RestoreJournal(
    val txId: String,
    val state: RestoreJournalState,
    val editionBookIds: List<String>,
    val expectedNewBookIds: List<String>,
    val darkTheme: Boolean?,
    val commitToken: Int? = null,
    val settings: BackupSettings = BackupSettings.fromLegacyDark(darkTheme),
)

/**
 * Manages crash-safe restore transaction directories, durable journals, prior-file retention,
 * post-commit publication, and startup recovery.
 */
internal class RestoreTransactionStore(
    libraryDirectory: File,
    private val fileOps: BackupFileOps = DefaultBackupFileOps,
    private val hooks: RestoreTestHooks = RestoreTestHooks.None,
) {
    val editionsDirectory = File(libraryDirectory, "books")
    val stagingRoot = File(libraryDirectory, STAGING_DIR_NAME)
    val transactionsRoot = File(libraryDirectory, TRANSACTIONS_DIR_NAME)

    fun isCompleteEdition(editionDir: File, expectedWords: Int? = null): Boolean {
        val epub = File(editionDir, "book.epub")
        return epub.isFile && epub.length() > 0 && TextBookIndex(File(editionDir, "index")).hasChapterFiles(expectedWords)
    }

    fun isBookInstalled(bookId: String, expectedWords: Int): Boolean =
        isCompleteEdition(File(editionsDirectory, bookId), expectedWords)

    fun createTransactionDir(txId: String): File {
        val txDir = File(transactionsRoot, txId)
        val editionsDir = File(txDir, "editions")
        if (!editionsDir.mkdirs() && !editionsDir.isDirectory) {
            throw IOException("Couldn't create restore transaction staging directory.")
        }
        return txDir
    }

    fun stagedEditionDir(txDir: File, bookId: String): File = File(File(txDir, "editions"), bookId)

    fun priorEditionDir(txDir: File, bookId: String): File = File(File(txDir, "prior"), bookId)

    fun hasPendingTransactions(): Boolean =
        transactionsRoot.isDirectory && transactionsRoot.listFiles().orEmpty().isNotEmpty()

    fun writeJournal(txDir: File, journal: RestoreJournal) {
        val root = JSONObject().apply {
            put("txId", journal.txId)
            put("state", journal.state.name)
            put("editionBookIds", JSONArray(journal.editionBookIds))
            put("expectedNewBookIds", JSONArray(journal.expectedNewBookIds))
            put("darkTheme", journal.darkTheme ?: JSONObject.NULL)
            put("commitToken", journal.commitToken ?: JSONObject.NULL)
            if (!journal.settings.isEmpty) {
                put("settings", BackupSettingsCodec.toJson(journal.settings))
            }
        }
        fileOps.writeAtomically(File(txDir, JOURNAL_FILE_NAME), root.toString(2))
    }

    fun readJournal(txDir: File): RestoreJournal? {
        val primary = File(txDir, JOURNAL_FILE_NAME)
        val fallback = File(txDir, "$JOURNAL_FILE_NAME.bak")
        val file = when {
            primary.isFile -> primary
            fallback.isFile -> fallback
            else -> return null
        }
        return runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val state = RestoreJournalState.valueOf(root.getString("state"))
            val editions = root.getJSONArray("editionBookIds").let { arr ->
                List(arr.length()) { arr.getString(it) }
            }
            val newBooks = root.optJSONArray("expectedNewBookIds")?.let { arr ->
                List(arr.length()) { arr.getString(it) }
            }.orEmpty()
            // isNull is also true for a missing key.
            val darkTheme = if (root.isNull("darkTheme")) null else root.getBoolean("darkTheme")
            val commitToken = if (root.isNull("commitToken")) null else root.getInt("commitToken")
            val settings = if (root.isNull("settings")) {
                BackupSettings.fromLegacyDark(darkTheme)
            } else {
                BackupSettingsCodec.fromJson(root.optJSONObject("settings"))
            }
            RestoreJournal(root.getString("txId"), state, editions, newBooks, darkTheme, commitToken, settings)
        }.getOrNull()
    }

    /**
     * Publishes staged editions after DB commit while retaining prior live directories until
     * replacement is verified. If replacement fails, restores the retained prior directory
     * immediately and keeps the committed transaction intact for startup recovery.
     */
    suspend fun publishCommittedTransaction(
        txDir: File,
        journal: RestoreJournal,
        publishFailureMessage: String,
    ): Int {
        if (journal.editionBookIds.isEmpty()) return 0
        if (!editionsDirectory.mkdirs() && !editionsDirectory.isDirectory) {
            throw BackupPublishException(publishFailureMessage)
        }
        var published = 0
        for (bookId in journal.editionBookIds) {
            val live = File(editionsDirectory, bookId)
            val staged = stagedEditionDir(txDir, bookId)
            val prior = priorEditionDir(txDir, bookId)

            if (!staged.exists()) {
                if (isCompleteEdition(live)) continue
                restorePriorIfNeeded(prior, live)
                throw BackupPublishException(publishFailureMessage)
            }
            if (!isCompleteEdition(staged)) {
                restorePriorIfNeeded(prior, live)
                throw BackupPublishException(publishFailureMessage)
            }

            if (live.exists()) {
                if (!prior.exists()) {
                    try {
                        fileOps.moveDirectory(live, prior)
                    } catch (error: Exception) {
                        throw BackupPublishException(publishFailureMessage, error)
                    }
                    hooks.afterPriorMovedBeforePublish(bookId, txDir)
                } else {
                    // Prior copy was already safely retained before an interrupted attempt.
                    live.deleteRecursively()
                }
            }

            try {
                fileOps.moveDirectory(staged, live)
                if (!isCompleteEdition(live)) {
                    throw IOException("Published edition verification failed for $bookId.")
                }
                published++
                hooks.afterEditionPublished(bookId, txDir)
            } catch (error: Exception) {
                if (live.exists()) live.deleteRecursively()
                restorePriorIfNeeded(prior, live)
                throw BackupPublishException(publishFailureMessage, error)
            }
        }
        // The rows are stored before the files, so a screen can have looked for a cover too early.
        if (published > 0) AddedFiles.added()
        return published
    }

    suspend fun recoverInterrupted(
        dao: ReaderDao,
        activePreviewIds: Set<String>,
        publishFailureMessage: String,
        readDbCommitToken: () -> Int,
        onApplySettings: (BackupSettings) -> Unit,
    ): BackupRecoveryResult {
        var cleanedStaging = 0

        if (stagingRoot.isDirectory) {
            stagingRoot.listFiles().orEmpty().forEach { dir ->
                if (dir.name !in activePreviewIds && dir.deleteRecursively()) {
                    cleanedStaging++
                }
            }
        }

        val txResult = recoverPendingTransactions(
            dao = dao,
            publishFailureMessage = publishFailureMessage,
            readDbCommitToken = readDbCommitToken,
            onApplySettings = onApplySettings,
        )
        return txResult.copy(cleanedStagingDirectories = cleanedStaging)
    }

    suspend fun recoverPendingTransactions(
        dao: ReaderDao,
        publishFailureMessage: String,
        readDbCommitToken: () -> Int,
        onApplySettings: (BackupSettings) -> Unit,
    ): BackupRecoveryResult {
        var completed = 0
        var cleanedTx = 0
        var restoredPriors = 0

        if (transactionsRoot.isDirectory) {
            transactionsRoot.listFiles().orEmpty().filter(File::isDirectory).forEach { txDir ->
                val journal = readJournal(txDir)
                if (journal == null || !canFinish(txDir, journal, dao, readDbCommitToken)) {
                    restoredPriors += restoreAllPriorsInTransaction(txDir)
                    txDir.deleteRecursively()
                    cleanedTx++
                    return@forEach
                }
                if (journal.state != RestoreJournalState.COMMITTED) {
                    writeJournal(txDir, journal.copy(state = RestoreJournalState.COMMITTED))
                }
                try {
                    publishCommittedTransaction(txDir, journal, publishFailureMessage)
                    if (!journal.settings.isEmpty) onApplySettings(journal.settings)
                    txDir.deleteRecursively()
                    completed++
                } catch (_: BackupPublishException) {
                    // Transient failure: prior files were restored and txDir remains for next recovery.
                }
            }
        }

        return BackupRecoveryResult(completed, cleanedTx, restoredPriors, cleanedStagingDirectories = 0)
    }

    /** True if the database holds the restore and every book of it can still be published. */
    private suspend fun canFinish(txDir: File, journal: RestoreJournal, dao: ReaderDao, readDbCommitToken: () -> Int): Boolean {
        val inDatabase = when {
            journal.state == RestoreJournalState.COMMITTED -> true
            journal.commitToken != null -> readDbCommitToken() == journal.commitToken
            else -> journal.expectedNewBookIds.isNotEmpty() && journal.expectedNewBookIds.all { dao.book(it) != null }
        }
        return inDatabase && journal.editionBookIds.all { id ->
            isCompleteEdition(stagedEditionDir(txDir, id)) || isCompleteEdition(File(editionsDirectory, id))
        }
    }

    fun cleanupTransaction(txDir: File) {
        txDir.deleteRecursively()
    }

    private fun restorePriorIfNeeded(prior: File, live: File): Boolean {
        if (!prior.exists() || isCompleteEdition(live)) return false
        if (live.exists()) live.deleteRecursively()
        return runCatching {
            fileOps.moveDirectory(prior, live)
            true
        }.getOrDefault(false)
    }

    private fun restoreAllPriorsInTransaction(txDir: File): Int {
        val priorRoot = File(txDir, "prior")
        if (!priorRoot.isDirectory) return 0
        var count = 0
        priorRoot.listFiles().orEmpty().forEach { priorDir ->
            if (restorePriorIfNeeded(priorDir, File(editionsDirectory, priorDir.name))) {
                count++
            }
        }
        return count
    }

    companion object {
        const val STAGING_DIR_NAME = "restore-staging"
        const val TRANSACTIONS_DIR_NAME = "restore-tx"
        const val JOURNAL_FILE_NAME = "journal.json"
        private const val COMMIT_TOKEN_PREFIX = 0x5200_0000

        fun readDbCommitToken(database: ReaderDatabase): Int =
            database.openHelper.writableDatabase.query("PRAGMA application_id").use { cursor ->
                if (cursor.moveToFirst()) cursor.getInt(0) else 0
            }

        fun writeDbCommitToken(database: ReaderDatabase, token: Int) {
            database.openHelper.writableDatabase.execSQL("PRAGMA application_id = $token")
        }

        fun nextCommitToken(previous: Int): Int {
            var candidate: Int
            do {
                candidate = COMMIT_TOKEN_PREFIX or (UUID.randomUUID().leastSignificantBits.toInt() and 0x00FF_FFFF)
            } while (candidate == 0 || candidate == previous)
            return candidate
        }

        fun hasPendingWork(libraryDirectory: File): Boolean {
            val txDir = File(libraryDirectory, TRANSACTIONS_DIR_NAME)
            if (txDir.isDirectory && txDir.listFiles().orEmpty().isNotEmpty()) return true
            val stagingDir = File(libraryDirectory, STAGING_DIR_NAME)
            return stagingDir.isDirectory && stagingDir.listFiles().orEmpty().isNotEmpty()
        }

        fun Throwable.isOutOfSpace(): Boolean = generateSequence(this) { it.cause }.any { err ->
            (err is ErrnoException && err.errno == OsConstants.ENOSPC) ||
                err.message?.contains("No space left", ignoreCase = true) == true ||
                err.message?.contains("ENOSPC", ignoreCase = true) == true
        }
    }
}
