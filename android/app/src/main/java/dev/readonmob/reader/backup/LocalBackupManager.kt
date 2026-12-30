package dev.readonmob.reader.backup

import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteFullException
import android.net.Uri
import androidx.room.withTransaction
import dev.readonmob.reader.profile.refreshProgress
import dev.readonmob.reader.R
import dev.readonmob.reader.appearance.AppearanceStyle
import dev.readonmob.reader.backup.RestoreTransactionStore.Companion.isOutOfSpace
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.epub.CoverThumbnail
import dev.readonmob.reader.epub.EpubIndexer
import dev.readonmob.reader.epub.EpubPackageParser
import dev.readonmob.reader.text.flushLostVisit
import dev.readonmob.reader.text.noteReadInThisProcess
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Collections
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class LocalBackupManager(
    private val context: Context,
    private val database: ReaderDatabase,
    private val preferences: SharedPreferences,
    private val onThemeChanged: (Boolean) -> Unit = {},
    private val onAppearanceChanged: (AppearanceStyle) -> Unit = { onThemeChanged(it.dark) },
    private val onLibraryGridViewChanged: (Boolean) -> Unit = {},
    private val shouldApplyRecoveredAppearance: () -> Boolean = { true },
    private val appearanceApplyLock: Any = Any(),
    private val libraryDirectory: File = File(context.filesDir, "library"),
    private val fileOps: BackupFileOps = DefaultBackupFileOps,
    private val hooks: RestoreTestHooks = RestoreTestHooks.None,
    private val minFreeSpaceBytes: Long = DEFAULT_MIN_FREE_SPACE_BYTES,
    private val publishLock: Mutex = Mutex(),
    private val noteRead: AtomicBoolean = noteReadInThisProcess,
) {
    private val dao = database.readerDao()
    private val highlightDao = database.highlightDao()
    private val txStore = RestoreTransactionStore(libraryDirectory, fileOps, hooks)
    private val editionsDirectory = txStore.editionsDirectory
    val unfinishedSave = UnfinishedSave(context, preferences)
    private val restoreLock = Mutex()
    private val activePreviewIds = Collections.synchronizedSet(HashSet<String>())

    suspend fun recoverInterruptedRestores(): BackupRecoveryResult = withContext(Dispatchers.IO) {
        restoreLock.withLock {
            publishLock.withLock {
                txStore.recoverInterrupted(
                    dao = dao,
                    activePreviewIds = activePreviewIds,
                    publishFailureMessage = context.getString(R.string.restore_error_publish_failed),
                    readDbCommitToken = { RestoreTransactionStore.readDbCommitToken(database) },
                    onApplySettings = { applyBackupSettings(it, isRecovery = true) },
                )
            }
        }
    }

    suspend fun exportBackup(outputUri: Uri, includeEpubs: Boolean): BackupExportSummary = withContext(Dispatchers.IO) {
        unfinishedSave.writeWhole(outputUri) { exportBackupToStream(it, includeEpubs) }
    }

    suspend fun exportBackupToFile(file: File, includeEpubs: Boolean): BackupExportSummary = withContext(Dispatchers.IO) {
        file.parentFile?.mkdirs()
        file.outputStream().buffered().use { exportBackupToStream(it, includeEpubs) }
    }

    suspend fun previewBackup(inputUri: Uri): BackupPreview = preview {
        context.contentResolver.openInputStream(inputUri)
            ?: throw BackupFormatException("Couldn't open the selected backup archive.")
    }

    suspend fun previewBackupFromFile(file: File): BackupPreview = preview { file.inputStream().buffered() }

    /** Unpacks a copy. If the reader leaves at the last moment, nobody receives the result, so its files go at once. */
    private suspend fun preview(open: () -> InputStream): BackupPreview {
        var made: BackupPreview? = null
        try {
            return withContext(Dispatchers.IO) { open().use { previewBackupFromStream(it) }.also { made = it } }
        } catch (error: CancellationException) {
            withContext(NonCancellable + Dispatchers.IO) { made?.discard() }
            throw error
        }
    }

    suspend fun applyRestore(
        preview: BackupPreview,
        conflictChoice: RestoreConflictChoice,
    ): BackupRestoreResult {
        var dbCommitted = false
        try {
            return withContext(Dispatchers.IO) {
                restoreLock.withLock {
                    applyRestoreLocked(preview, conflictChoice) { dbCommitted = true }
                }
            }
        } catch (error: CancellationException) {
            if (!dbCommitted) withContext(NonCancellable + Dispatchers.IO) { preview.discard() }
            throw error
        }
    }

    private suspend fun applyRestoreLocked(
        preview: BackupPreview,
        conflictChoice: RestoreConflictChoice,
        onDbCommitted: () -> Unit,
    ): BackupRestoreResult {
        recoverPendingTransactionsLocked()
        flushLostVisit(dao, preferences, noteRead)
        val payload = preview.payload
        val booksById = payload.books.associateBy { it.id }
        val txId = UUID.randomUUID().toString()
        val txDir = txStore.createTransactionDir(txId)
        val preparedBookIds = ArrayList<String>()
        var dbCommitted = false

        try {
            for ((bookId, epubFile) in preview.stagedEpubs) {
                currentCoroutineContext().ensureActive()
                val expectedWords = booksById.getValue(bookId).wordCount
                if (txStore.isBookInstalled(bookId, expectedWords)) continue
                requireSpace(txDir, epubFile.length() * 2L + minFreeSpaceBytes)

                val editionStage = txStore.stagedEditionDir(txDir, bookId).apply { mkdirs() }
                val stagedEpub = epubFile.copyTo(File(editionStage, "book.epub"), overwrite = true)
                val indexDir = File(editionStage, "index").apply { mkdirs() }
                val indexedWords = EpubIndexer.withinMemory {
                    ZipFile(stagedEpub).use { zip ->
                        val publication = EpubPackageParser.readPackage(zip)
                        publication.coverEntry?.let { CoverThumbnail.write(zip, it, File(editionStage, CoverThumbnail.COVER_FILE)) }
                        EpubIndexer.build(zip, publication, indexDir) { _, _ -> }
                    }
                }
                if (indexedWords != expectedWords) {
                    throw BackupFormatException(
                        "EPUB word count ($indexedWords) does not match backup metadata ($expectedWords).",
                    )
                }
                preparedBookIds.add(bookId)
            }

            currentCoroutineContext().ensureActive()
            val expectedNewBookIds = payload.books.mapNotNull { book ->
                if (dao.book(book.id) == null) book.id else null
            }
            val commitToken = RestoreTransactionStore.nextCommitToken(
                RestoreTransactionStore.readDbCommitToken(database),
            )
            val preparedJournal = RestoreJournal(
                txId = txId,
                state = RestoreJournalState.PREPARED,
                editionBookIds = preparedBookIds,
                expectedNewBookIds = expectedNewBookIds,
                darkTheme = payload.darkTheme,
                commitToken = commitToken,
                settings = payload.settings,
            )
            txStore.writeJournal(txDir, preparedJournal)
            hooks.beforeDbTransaction(txDir)

            val publishedCount = withContext(NonCancellable) {
                publishLock.withLock {
                    database.withTransaction {
                        mergePayloadIntoDatabase(payload, conflictChoice)
                        RestoreTransactionStore.writeDbCommitToken(database, commitToken)
                        hooks.insideDbTransaction()
                    }
                    dbCommitted = true
                    onDbCommitted()
                    preview.discard()

                    hooks.afterDbCommitBeforeJournalUpdate(txDir)
                    val committedJournal = preparedJournal.copy(state = RestoreJournalState.COMMITTED)
                    txStore.writeJournal(txDir, committedJournal)
                    hooks.afterDbCommitBeforeFilePublish(txDir)

                    val published = txStore.publishCommittedTransaction(
                        txDir = txDir,
                        journal = committedJournal,
                        publishFailureMessage = context.getString(R.string.restore_error_publish_failed),
                    )
                    hooks.afterFilePublishBeforeSettingsApply(txDir)
                    if (!payload.settings.isEmpty) {
                        applyBackupSettings(payload.settings, isRecovery = false)
                    }
                    txStore.cleanupTransaction(txDir)
                    published
                }
            }

            return BackupRestoreResult(
                bookCount = payload.books.size,
                restoredEpubCount = publishedCount,
                noteCount = payload.notes.size,
                missingEpubCount = preview.missingEpubBookIds.size,
                resolvedConflictCount = preview.conflicts.size,
            )
        } catch (error: Exception) {
            if (!dbCommitted) txStore.cleanupTransaction(txDir)
            preview.discard()
            throw when {
                error is CancellationException || error is BackupInsufficientSpaceException || error is BackupPublishException -> error
                error is SQLiteFullException || error.isOutOfSpace() -> outOfSpace(error)
                else -> error
            }
        }
    }

    private suspend fun mergePayloadIntoDatabase(
        payload: BackupPayload,
        conflictChoice: RestoreConflictChoice,
    ) {
        payload.books.forEach { book ->
            dao.insertBookIgnore(book)
            val here = checkNotNull(dao.book(book.id))
            // As for a reading position below, the choice decides only where both sides have a value.
            val useBackup = conflictChoice == RestoreConflictChoice.USE_BACKUP
            val plate = if (useBackup) book.bookplateId ?: here.bookplateId else here.bookplateId ?: book.bookplateId
            val mark = if (useBackup) book.bookmarkDesignId ?: here.bookmarkDesignId else here.bookmarkDesignId ?: book.bookmarkDesignId
            if (plate != here.bookplateId || mark != here.bookmarkDesignId) dao.updateBookCosmetics(book.id, plate, mark)
        }
        payload.noteCategories.forEach { dao.insertNoteCategoryIgnore(it) }

        val phoneRuns = dao.allReadingRuns()
        val mergedRuns = ReadingPlaceMerge.mergeRuns(phoneRuns, payload.readingRuns, conflictChoice, dao)

        ReadingPlaceMerge.apply(phoneRuns, payload.readingRuns.filter { it.id !in mergedRuns.skippedRunIds }, conflictChoice, dao)

        payload.readWordRanges.forEach { range ->
            val targetRunId = mergedRuns.staleRunTargetIds[range.runId]
                ?: range.runId.takeIf { it !in mergedRuns.skippedRunIds }
            if (targetRunId != null) dao.addWordCredit(targetRunId, range.startWord, range.endWordExclusive)
        }
        BackupAnnotationMerger.mergeNotes(payload.notes, conflictChoice, dao, highlightDao)
        BackupAnnotationMerger.mergeHighlights(payload.highlights, conflictChoice, dao, highlightDao)
        CategoryBackup.merge(database, payload, conflictChoice)
        val shelfNames = dao.shelves().associate { it.id to it.name }
        payload.shelves.forEach { dao.insertShelfIgnore(it) }
        if (conflictChoice == RestoreConflictChoice.USE_BACKUP) {
            otherNames(shelfNames, payload.shelves.map { it.id to it.name }).forEach { (id, name) -> dao.renameShelf(id, name) }
        }
        payload.shelfBooks.forEach { dao.insertShelfBookIgnore(it) }
        payload.bookmarks.forEach { dao.insertBookmarkIgnore(it) }
        JournalBackup.merge(database, payload, conflictChoice)
        payload.vocabulary.forEach { dao.insertVocabularyIgnore(it) }
        payload.readingActivityDays.forEach { dao.mergeReadingActivityDay(it) }
        database.progressDao().mergeGoals(payload, conflictChoice)
        database.refreshProgress(restoring = true)
    }

    private suspend fun exportBackupToStream(output: OutputStream, includeEpubs: Boolean): BackupExportSummary =
        restoreLock.withLock {
            recoverPendingTransactionsLocked()
            flushLostVisit(dao, preferences, noteRead)
            val exportedSettings = BackupSettingsCodec.exportFromPreferences(preferences)
            val snapshot = database.withTransaction { BackupPayload(
                books = dao.allBooks(),
                readingRuns = dao.allReadingRuns(),
                readWordRanges = dao.allWordCredit(),
                notes = dao.allNotes(),
                includedEpubs = emptyList(),
                shelves = dao.shelves(),
                shelfBooks = dao.allShelfBooks(),
                noteCategories = dao.noteCategories(),
                categories = CategoryBackup.export(database),
                bookmarks = dao.allBookmarks(),
                journalSections = dao.journalSections(),
                journalEntries = dao.allJournalEntries(),
                journalBooks = database.journalBookDao().looks(),
                vocabulary = dao.allVocabulary(),
                readingActivityDays = dao.allReadingActivityDays(),
                darkTheme = exportedSettings.legacyDark,
                settings = exportedSettings,
                highlights = highlightDao.all(),
                goals = database.progressDao().goalRevisions(),
                periods = database.progressDao().goalPeriods(),
            ) }
            val epubFiles = if (includeEpubs) {
                snapshot.books.mapNotNull { b ->
                    File(editionsDirectory, "${b.id}/book.epub").takeIf(File::isFile)?.let { b.id to it }
                }
            } else {
                emptyList()
            }
            val payload = if (epubFiles.isEmpty()) snapshot else snapshot.copy(includedEpubs = epubFiles.map { it.first })
            BackupArchiveCodec.writeArchive(output, BackupManifestCodec.encode(payload), epubFiles)
            BackupExportSummary(snapshot.books.size, epubFiles.size)
        }

    private suspend fun previewBackupFromStream(input: InputStream): BackupPreview {
        currentCoroutineContext().ensureActive()
        if (txStore.hasPendingTransactions()) {
            restoreLock.withLock { recoverPendingTransactionsLocked() }
        }
        requireSpace(libraryDirectory, minFreeSpaceBytes)
        val previewId = UUID.randomUUID().toString()
        val staging = File(txStore.stagingRoot, previewId)
        activePreviewIds.add(previewId)
        try {
            if (!staging.mkdirs()) throw IOException("Couldn't create restore staging directory.")
            val staged = BackupArchiveCodec.readAndStageArchive(
                input = input,
                stagingDirectory = staging,
                requireSpace = ::requireSpace,
                minFreeSpaceBytes = minFreeSpaceBytes,
            )
            currentCoroutineContext().ensureActive()
            val payload = BackupManifestCodec.decodeAndValidate(staged.rawManifestJson, staged.stagedEpubs.keys)
            validateAgainstExistingLibrary(payload)
            val conflicts = detectConflicts(payload)
            val (summary, missingIds) = buildPreviewSummary(
                payload, staged.stagedEpubs.keys, conflicts, BackupAnnotationMerger.countOverlap(payload.highlights, highlightDao),
            )
            return BackupPreview(
                stagingDirectory = staging,
                payload = payload,
                stagedEpubs = staged.stagedEpubs,
                conflicts = conflicts,
                summary = summary,
                missingEpubBookIds = missingIds,
                madeAtMillis = staged.madeAtMillis,
                onDiscard = { activePreviewIds.remove(previewId) },
            )
        } catch (error: OutOfMemoryError) {
            activePreviewIds.remove(previewId)
            staging.deleteRecursively()
            throw BackupFormatException("The backup is too large for this phone's memory.", error)
        } catch (error: Exception) {
            activePreviewIds.remove(previewId)
            staging.deleteRecursively()
            throw when {
                error is CancellationException || error is BackupInsufficientSpaceException || error is BackupFormatException -> error
                error.isOutOfSpace() || fileOps.usableSpaceBytes(libraryDirectory) <= 0L -> outOfSpace(error)
                else -> BackupFormatException("Couldn't read backup archive: ${error.message}", error)
            }
        }
    }

    private suspend fun validateAgainstExistingLibrary(payload: BackupPayload) {
        for (book in payload.books) {
            val existing = dao.book(book.id) ?: continue
            if (existing.wordCount != book.wordCount) {
                throw BackupFormatException(
                    "Book '${book.title}' has a different word count than the copy already in your library.",
                )
            }
        }
    }

    private suspend fun detectConflicts(payload: BackupPayload): List<BackupConflict> = buildList {
        for (run in payload.readingRuns) {
            val existing = dao.readingRun(run.id) ?: continue
            when {
                existing.bookId != run.bookId -> add(
                    BackupConflict(
                        "Reading run", run.id, "Run ID references a different book.",
                        BackupConflictKind.RUN_BOOK_MISMATCH,
                    ),
                )
                existing.resumeWord != null && run.resumeWord != null && existing.resumeWord != run.resumeWord -> add(
                    BackupConflict(
                        "Reading position", run.id, "Different saved reading positions.",
                        BackupConflictKind.READING_POSITION,
                    ),
                )
            }
        }
        addAll(ReadingPlaceMerge.conflicts(payload.readingRuns, dao))
        for (note in payload.notes) {
            val existing = dao.note(note.id) ?: continue
            when {
                existing.bookId != note.bookId -> add(
                    BackupConflict(
                        "Note", note.id, "Note ID references a different book.",
                        BackupConflictKind.NOTE_BOOK_MISMATCH,
                    ),
                )
                BackupAnnotationMerger.notesDiffer(existing, note) -> add(
                    BackupConflict(
                        "Note", note.id, "Existing note differs from backup.",
                        BackupConflictKind.NOTE_EDIT,
                    ),
                )
            }
        }
        addAll(BackupAnnotationMerger.detectHighlightConflicts(payload.highlights, highlightDao))
        addAll(JournalBackup.conflicts(database, payload))
        addAll(CategoryBackup.conflicts(database, payload))
        addAll(database.progressDao().goalConflicts(payload))
        otherNames(dao.shelves().associate { it.id to it.name }, payload.shelves.map { it.id to it.name }).forEach { (id, _) ->
            add(BackupConflict("Shelf", id, "Shelf name differs from backup.", BackupConflictKind.SHELF_NAME))
        }
    }

    private fun buildPreviewSummary(
        payload: BackupPayload,
        includedEpubIds: Set<String>,
        conflicts: List<BackupConflict>,
        overlap: HighlightOverlap,
    ): Pair<BackupPreviewSummary, Set<String>> {
        var epubsToInstall = 0
        var alreadyInstalled = 0
        val missingIds = LinkedHashSet<String>()
        for (book in payload.books) {
            val installed = txStore.isBookInstalled(book.id, book.wordCount)
            when {
                installed -> alreadyInstalled++
                book.id in includedEpubIds -> epubsToInstall++
                else -> missingIds.add(book.id)
            }
        }
        val summary = defaultPreviewSummary(payload, conflicts).copy(
            epubsToInstallCount = epubsToInstall,
            alreadyInstalledEpubCount = alreadyInstalled,
            missingEpubCount = missingIds.size,
            settingsChanges = BackupSettingsCodec.buildPreviewChanges(context, preferences, payload.settings),
            overlap = overlap,
        )
        return summary to missingIds
    }

    private suspend fun recoverPendingTransactionsLocked() {
        if (!txStore.hasPendingTransactions()) return
        publishLock.withLock {
            txStore.recoverPendingTransactions(
                dao = dao,
                publishFailureMessage = context.getString(R.string.restore_error_publish_failed),
                readDbCommitToken = { RestoreTransactionStore.readDbCommitToken(database) },
                onApplySettings = { applyBackupSettings(it, isRecovery = true) },
            )
        }
    }

    private fun requireSpace(directory: File, requiredBytes: Long) {
        if (fileOps.usableSpaceBytes(directory) < requiredBytes) throw outOfSpace()
    }

    private fun outOfSpace(cause: Throwable? = null) =
        BackupInsufficientSpaceException(context.getString(R.string.restore_error_insufficient_space), cause)

    private fun applyBackupSettings(settings: BackupSettings, isRecovery: Boolean) =
        BackupSettingsCodec.applyToPreferences(
            preferences, settings, appearanceApplyLock, isRecovery, shouldApplyRecoveredAppearance, onAppearanceChanged, onLibraryGridViewChanged,
        )

    companion object {
        const val DEFAULT_MIN_FREE_SPACE_BYTES = 1L * 1024L * 1024L

        fun hasPendingRestoreWork(libraryDirectory: File): Boolean =
            RestoreTransactionStore.hasPendingWork(libraryDirectory)
    }
}
