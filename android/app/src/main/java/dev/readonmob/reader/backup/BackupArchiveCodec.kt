package dev.readonmob.reader.backup

import dev.readonmob.reader.toSha256Hex
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class StagedArchiveContents(
    val rawManifestJson: String,
    val stagedEpubs: LinkedHashMap<String, File>,
    val madeAtMillis: Long?,
)

/**
 * Streams backup ZIP archives to and from disk with path validation, digest verification,
 * cooperative cancellation, and incremental free-space checks.
 */
internal object BackupArchiveCodec {
    /** A ZIP entry without a time reads as 1980 or earlier. */
    private const val FIRST_REAL_TIME = 315_705_600_000L
    private const val SPACE_CHECK_INTERVAL_BYTES = 64L * 1024L

    suspend fun writeArchive(
        output: OutputStream,
        manifestJson: String,
        epubFiles: List<Pair<String, File>>,
        maxManifestBytes: Int = BackupManifestCodec.MAX_MANIFEST_BYTES,
    ) {
        val manifest = manifestJson.toByteArray(Charsets.UTF_8)
        // Checked before anything is written, because a restore refuses a longer manifest.
        if (manifest.size > maxManifestBytes) throw BackupTooLargeException()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry(BackupManifestCodec.MANIFEST_ENTRY))
            zip.write(manifest)
            zip.closeEntry()
            for ((bookId, epubFile) in epubFiles) {
                currentCoroutineContext().ensureActive()
                zip.putNextEntry(ZipEntry("epubs/$bookId.epub"))
                epubFile.inputStream().buffered().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    suspend fun readAndStageArchive(
        input: InputStream,
        stagingDirectory: File,
        requireSpace: (File, Long) -> Unit,
        minFreeSpaceBytes: Long,
    ): StagedArchiveContents {
        val seenEntries = HashSet<String>()
        var manifestJson: String? = null
        var madeAtMillis: Long? = null
        val stagedEpubs = LinkedHashMap<String, File>()

        ZipInputStream(input).use { zip ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE * 4)
            while (true) {
                currentCoroutineContext().ensureActive()
                val entry = zip.nextEntry ?: break
                val name = entry.name
                if (entry.isDirectory) {
                    zip.closeEntry()
                    continue
                }
                if (!seenEntries.add(name)) throw BackupFormatException("Backup contains duplicate entry: $name")
                if (name.startsWith("/") || name.contains("..") || name.contains("\\")) {
                    throw BackupFormatException("Backup contains an invalid path: $name")
                }
                when {
                    name == BackupManifestCodec.MANIFEST_ENTRY -> {
                        madeAtMillis = entry.time.takeIf { it > FIRST_REAL_TIME }
                        val bytes = ByteArrayOutputStream()
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = zip.read(buffer)
                            if (read < 0) break
                            if (bytes.size() + read > BackupManifestCodec.MAX_MANIFEST_BYTES) {
                                throw BackupTooLargeException()
                            }
                            bytes.write(buffer, 0, read)
                        }
                        manifestJson = bytes.toString("UTF-8")
                    }
                    name.matches(BackupManifestCodec.EPUB_ENTRY_REGEX) -> {
                        if (entry.size > 0L) requireSpace(stagingDirectory, entry.size + minFreeSpaceBytes)
                        val expectedId = name.removePrefix("epubs/").removeSuffix(".epub")
                        val targetFile = File(stagingDirectory, "$expectedId.epub")
                        val digest = MessageDigest.getInstance("SHA-256")
                        var bytesSinceCheck = SPACE_CHECK_INTERVAL_BYTES
                        targetFile.outputStream().buffered().use { out ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = zip.read(buffer)
                                if (read < 0) break
                                if (bytesSinceCheck >= SPACE_CHECK_INTERVAL_BYTES) {
                                    requireSpace(stagingDirectory, read.toLong() + minFreeSpaceBytes)
                                    bytesSinceCheck = 0L
                                }
                                out.write(buffer, 0, read)
                                digest.update(buffer, 0, read)
                                bytesSinceCheck += read
                            }
                        }
                        val actualId = digest.digest().toSha256Hex()
                        if (actualId != expectedId) throw BackupFormatException("EPUB digest mismatch for $expectedId.")
                        stagedEpubs[expectedId] = targetFile
                    }
                    else -> throw BackupFormatException("Backup contains unexpected entry: $name")
                }
                zip.closeEntry()
            }
        }

        val rawManifest = manifestJson ?: throw BackupFormatException("Backup is missing manifest.json.")
        return StagedArchiveContents(rawManifest, stagedEpubs, madeAtMillis)
    }
}
