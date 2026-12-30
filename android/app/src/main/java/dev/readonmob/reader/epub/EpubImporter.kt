package dev.readonmob.reader.epub

import android.content.ContentResolver
import android.content.Context
import android.database.sqlite.SQLiteFullException
import android.net.Uri
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import dev.readonmob.reader.R
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.ReaderDao
import dev.readonmob.reader.toSha256Hex
import dev.readonmob.reader.text.TextBookIndex
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipException
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class EpubImporter(
    private val context: Context,
    private val dao: ReaderDao,
    private val libraryDirectory: File = File(context.filesDir, "library"),
    private val usableSpaceProvider: (File) -> Long = File::getUsableSpace,
    private val publishLock: Mutex = Mutex(),
) {
    private val editions = File(libraryDirectory, "books")
    private val staging = File(libraryDirectory, "importing")
    private val importLock = Mutex()

    fun coverFile(bookId: String): File = File(editionDirectory(bookId), CoverThumbnail.COVER_FILE)

    fun indexDirectory(bookId: String): File = File(editionDirectory(bookId), INDEX_DIRECTORY)

    suspend fun pruneOrphanedEditions(): Int = withContext(Dispatchers.IO) {
        importLock.withLock {
            if (staging.exists()) staging.deleteRecursively()
            if (!editions.isDirectory) return@withLock 0
            // A restore must not add a book between these two steps.
            publishLock.withLock {
                val knownIds = dao.bookIds().toHashSet()
                var removed = 0
                editions.listFiles().orEmpty().forEach { entry ->
                    // The process may have stopped between the two directory moves in publishEdition.
                    val id = entry.name.removeSuffix(PREVIOUS)
                    if (id != entry.name && id in knownIds && !editionDirectory(id).exists()) {
                        if (!entry.renameTo(editionDirectory(id))) throw IOException("Could not recover the previous edition")
                    } else if (entry.name !in knownIds && entry.deleteRecursively()) removed++
                }
                removed
            }
        }
    }

    suspend fun importBook(uri: Uri, onState: (EpubImportState) -> Unit): EpubImportState.Imported =
        withContext(Dispatchers.IO) {
            importLock.withLock {
                val source = describeSource(uri)
                try {
                    importEdition(uri, source, onState)
                } catch (error: EpubFormatException) {
                    throw EpubImportException(EpubImportFailure.INVALID_EPUB, error, source.fileName)
                } catch (error: UnsupportedEpubException) {
                    throw EpubImportException(error.reason, error, source.fileName)
                } catch (error: ZipException) {
                    throw EpubImportException(EpubImportFailure.INVALID_EPUB, error, source.fileName)
                } catch (error: EpubImportException) {
                    throw if (error.fileName == null && source.fileName != null) {
                        EpubImportException(error.reason, error.cause, source.fileName)
                    } else {
                        error
                    }
                } catch (error: SQLiteFullException) {
                    throw EpubImportException(EpubImportFailure.NO_SPACE, error, source.fileName)
                } catch (error: IOException) {
                    val failure = if (
                        error.isOutOfSpace() ||
                        usableSpaceProvider(libraryDirectory) <= 0L ||
                        usableSpaceProvider(context.filesDir) <= 0L
                    ) {
                        EpubImportFailure.NO_SPACE
                    } else {
                        EpubImportFailure.STORAGE_ERROR
                    }
                    throw EpubImportException(failure, error, source.fileName)
                }
            }
        }

    private suspend fun importEdition(
        uri: Uri,
        source: SourceDetails,
        onState: (EpubImportState) -> Unit,
    ): EpubImportState.Imported {
        createDirectory(editions)
        if (staging.exists() && !staging.deleteRecursively()) {
            throw IOException("Could not clear a previous incomplete import")
        }
        createDirectory(staging)
        try {
            val availableSpace = usableSpaceProvider(staging)
            if (availableSpace <= 0L || (source.size != null && source.size > availableSpace)) {
                throw EpubImportException(EpubImportFailure.NO_SPACE, fileName = source.fileName)
            }
            val epubFile = File(staging, EPUB_FILE)
            val bookId = copyEpub(uri, epubFile, source.size, source.fileName, onState)
            val existing = dao.book(bookId)
            val destination = editionDirectory(bookId)
            if (existing != null && isPublished(existing)) {
                return EpubImportState.Imported(
                    bookId = bookId,
                    title = existing.title,
                    alreadyInLibrary = true,
                    fileName = source.fileName,
                )
            }

            val book = EpubIndexer.withinMemory {
                ZipFile(epubFile).use { zip ->
                    val publication = EpubPackageParser.readPackage(zip)
                    val indexDirectory = File(staging, INDEX_DIRECTORY)
                    createDirectory(indexDirectory)
                    val wordCount = EpubIndexer.build(zip, publication, indexDirectory) { completed, total ->
                        onState(EpubImportState.Indexing(completed, total, source.fileName, publication.title))
                    }
                    publication.coverEntry?.let { entry ->
                        CoverThumbnail.write(zip, entry, File(staging, CoverThumbnail.COVER_FILE))
                    }
                    BookEntity(
                        id = bookId,
                        title = publication.title ?: source.title ?: context.getString(R.string.import_untitled_book),
                        author = publication.author,
                        wordCount = wordCount,
                        importedAtMillis = System.currentTimeMillis(),
                    )
                }
            }
            if (existing != null && existing.wordCount != book.wordCount) {
                throw EpubImportException(EpubImportFailure.UNSUPPORTED_EPUB, fileName = source.fileName)
            }

            onState(EpubImportState.Saving(source.fileName, book.title))
            currentCoroutineContext().ensureActive()
            // A restore can have added the same book during the slow work above, so it is read again.
            val now = withContext(NonCancellable) {
                publishLock.withLock {
                    val now = dao.book(bookId)
                    if (now == null || !isPublished(now)) {
                        if (now != null && now.wordCount != book.wordCount) {
                            throw EpubImportException(EpubImportFailure.UNSUPPORTED_EPUB, fileName = source.fileName)
                        }
                        publishEdition(destination, book, now)
                    }
                    now
                }
            }
            return EpubImportState.Imported(
                bookId = bookId,
                title = now?.title ?: book.title,
                alreadyInLibrary = now != null,
                fileName = source.fileName,
            )
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun isPublished(book: BookEntity): Boolean {
        val epub = File(editionDirectory(book.id), EPUB_FILE)
        return epub.isFile && epub.length() > 0 && TextBookIndex(indexDirectory(book.id)).hasChapterFiles(book.wordCount)
    }

    private suspend fun publishEdition(destination: File, book: BookEntity, existing: BookEntity?) {
        val previous = File(editions, book.id + PREVIOUS)
        if (destination.exists() && !destination.renameTo(previous)) {
            throw IOException("Could not retain the previous edition")
        }
        try {
            if (!staging.renameTo(destination)) throw IOException("Could not publish the imported edition")
            if (existing == null) dao.addBook(book) else AddedFiles.added()
        } catch (error: Exception) {
            if (destination.exists()) destination.deleteRecursively()
            if (previous.exists() && !previous.renameTo(destination)) {
                error.addSuppressed(IOException("Could not recover the previous edition"))
            }
            throw error
        }
        if (previous.exists()) previous.deleteRecursively()
    }

    private suspend fun copyEpub(
        uri: Uri,
        destination: File,
        totalBytes: Long?,
        fileName: String?,
        onState: (EpubImportState) -> Unit,
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        var copied = 0L
        var lastReport = 0L
        onState(EpubImportState.Copying(copied, totalBytes, fileName))
        openSource(uri).use { input ->
            destination.outputStream().buffered().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE * 8)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = try {
                        input.read(buffer)
                    } catch (error: IOException) {
                        throw EpubImportException(EpubImportFailure.SOURCE_UNAVAILABLE, error, fileName)
                    }
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    digest.update(buffer, 0, read)
                    copied += read
                    if (copied - lastReport >= PROGRESS_STEP_BYTES) {
                        onState(EpubImportState.Copying(copied, totalBytes, fileName))
                        lastReport = copied
                    }
                }
            }
        }
        currentCoroutineContext().ensureActive()
        return digest.digest().toSha256Hex()
    }

    private fun openSource(uri: Uri): InputStream = try {
        context.contentResolver.openInputStream(uri)
            ?: throw EpubImportException(EpubImportFailure.SOURCE_UNAVAILABLE)
    } catch (error: SecurityException) {
        throw EpubImportException(EpubImportFailure.SOURCE_UNAVAILABLE, error)
    } catch (error: IllegalArgumentException) {
        throw EpubImportException(EpubImportFailure.SOURCE_UNAVAILABLE, error)
    } catch (error: IOException) {
        if (error is EpubImportException) throw error
        throw EpubImportException(EpubImportFailure.SOURCE_UNAVAILABLE, error)
    }

    private fun describeSource(uri: Uri): SourceDetails {
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            val file = uri.path?.let(::File) ?: return SourceDetails(null, null, null)
            val fileName = sanitizeImportFileName(file.name)
            val size = file.takeIf { it.isFile }?.length()?.takeIf { it > 0 }
            return SourceDetails(fileName, fallbackBookTitle(fileName), size)
        }
        return try {
            val fields = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
            context.contentResolver.query(uri, fields, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                val rawName = if (nameIndex < 0) null else cursor.getString(nameIndex)
                val fileName = sanitizeImportFileName(rawName)
                    ?: fallbackImportFileNameFromPathSegment(uri.lastPathSegment)
                val size = if (sizeIndex < 0 || cursor.isNull(sizeIndex)) null else cursor.getLong(sizeIndex)
                SourceDetails(fileName, fallbackBookTitle(fileName), size?.takeIf { it > 0 })
            } ?: fallbackSourceDetails(uri)
        } catch (_: RuntimeException) {
            // File providers are allowed to omit metadata. Read the stream to check access.
            fallbackSourceDetails(uri)
        }
    }

    private fun fallbackSourceDetails(uri: Uri): SourceDetails {
        val fileName = fallbackImportFileNameFromPathSegment(uri.lastPathSegment)
        return SourceDetails(fileName, fallbackBookTitle(fileName), null)
    }

    private fun editionDirectory(bookId: String): File {
        require(bookId.matches(BOOK_ID)) { "Invalid edition ID" }
        return File(editions, bookId)
    }

    private fun createDirectory(directory: File) {
        if (!directory.mkdirs() && !directory.isDirectory) {
            throw IOException("Could not create the local import directory")
        }
    }

    private fun IOException.isOutOfSpace(): Boolean = generateSequence<Throwable>(this) { it.cause }
        .any { error ->
            (error is ErrnoException && (error.errno == OsConstants.ENOSPC || error.errno == OsConstants.EDQUOT)) ||
                isOutOfSpaceMessage(error.message)
        }

    private data class SourceDetails(val fileName: String?, val title: String?, val size: Long?)

    private companion object {
        val BOOK_ID = Regex("[0-9a-f]{64}")
        const val PREVIOUS = ".previous"
        const val EPUB_FILE = "book.epub"
        const val INDEX_DIRECTORY = "index"
        const val PROGRESS_STEP_BYTES = 1024L * 1024
    }
}
