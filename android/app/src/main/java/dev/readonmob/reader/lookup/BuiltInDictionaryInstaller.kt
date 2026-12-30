package dev.readonmob.reader.lookup

import dev.readonmob.reader.toSha256Hex
import java.io.BufferedInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.ZipException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class BuiltInInstallSnapshot(
    val manifest: BuiltInDictionaryManifest?,
    val activeReceipt: InstalledEditionReceipt?,
    val activeSqliteFile: File?,
    val status: DictionaryEditionStatus,
)

internal sealed interface BuiltInEnsureOutcome {
    data class Ready(
        val sqliteFile: File,
        val receipt: InstalledEditionReceipt,
        val provenance: DictionaryEditionProvenance?,
        val unpackedNow: Boolean,
        val durationMs: Long,
    ) : BuiltInEnsureOutcome

    data class Failed(
        val error: DictionaryError,
        val preservedPriorFile: File?,
        val preservedPriorReceipt: InstalledEditionReceipt?,
    ) : BuiltInEnsureOutcome
}

internal class BuiltInDictionaryInstaller(
    private val editionsDirectory: File,
    private val assetSource: DictionaryAssetSource,
    private val availableSpaceProvider: (File) -> Long = ::defaultUsableSpaceBytes,
    private val storageHeadroomBytes: Long = DEFAULT_STORAGE_HEADROOM_BYTES,
    private val sqliteValidator: (File, String?, String?, Boolean) -> SqliteEditionValidationResult =
        SqliteDictionaryStore::validateDatabaseFile,
) {
    private val installMutex = Mutex()

    @Volatile
    private var cachedManifest: BuiltInDictionaryManifest? = null

    @Volatile
    private var installingNow: Boolean = false

    fun readManifestOrNull(): BuiltInDictionaryManifest? {
        cachedManifest?.let { return it }
        return runCatching { readManifest() }.getOrNull()
    }

    fun readManifest(): BuiltInDictionaryManifest {
        cachedManifest?.let { return it }
        val text = assetSource.open(MANIFEST_FILE).bufferedReader(Charsets.UTF_8).use { it.readText() }
        val parsed = DictionaryManifestParser.parse(text)
        cachedManifest = parsed
        return parsed
    }

    fun readCreditsText(manifest: BuiltInDictionaryManifest? = readManifestOrNull()): DictionaryCreditsText? {
        val m = manifest ?: return null
        val creditsPath = m.provenance.creditsAssetPath ?: return null
        val licensePath = m.provenance.licenseAssetPath ?: return null
        return runCatching {
            val credits = assetSource.open(creditsPath).bufferedReader(Charsets.UTF_8).use { it.readText() }
            val license = assetSource.open(licensePath).bufferedReader(Charsets.UTF_8).use { it.readText() }
            DictionaryCreditsText(m.editionId, credits, license)
        }.getOrNull()
    }

    fun inspectStatus(): BuiltInInstallSnapshot {
        val manifest = readManifestOrNull()
        val receipt = readActiveReceipt()
        val activeFile = receipt?.let { File(editionsDirectory, it.sqliteFileName) }
        val fileLooksIntact = receipt != null &&
            activeFile != null &&
            activeFile.isFile &&
            activeFile.length() == receipt.uncompressedSizeBytes &&
            SqliteDictionaryStore.hasValidSqliteHeader(activeFile)

        val status = when {
            installingNow -> DictionaryEditionStatus.INSTALLING
            manifest == null && fileLooksIntact -> DictionaryEditionStatus.READY
            manifest == null -> DictionaryEditionStatus.ERROR
            receipt == null -> DictionaryEditionStatus.PENDING_INSTALL
            !fileLooksIntact -> DictionaryEditionStatus.NEEDS_REPAIR
            receipt.editionId == manifest.editionId && receipt.installedSha256 == manifest.storage.uncompressedSha256 ->
                DictionaryEditionStatus.READY
            else -> DictionaryEditionStatus.PENDING_INSTALL
        }
        return BuiltInInstallSnapshot(
            manifest = manifest,
            activeReceipt = receipt,
            activeSqliteFile = if (fileLooksIntact) activeFile else null,
            status = status,
        )
    }

    fun activeWorkingEdition(): Pair<InstalledEditionReceipt, File>? {
        val receipt = readActiveReceipt() ?: return null
        val file = File(editionsDirectory, receipt.sqliteFileName)
        if (!file.isFile || file.length() != receipt.uncompressedSizeBytes) return null
        if (!SqliteDictionaryStore.hasValidSqliteHeader(file)) return null
        return receipt to file
    }

    suspend fun ensureInstalled(
        forceReinstall: Boolean = false,
        onBeforeReplaceActiveFile: (() -> Unit)? = null,
    ): BuiltInEnsureOutcome = installMutex.withLock {
        val startNanos = System.nanoTime()
        cleanupStaleTempFiles()

        val priorWorking = activeWorkingEdition()
        val manifest = try {
            readManifest()
        } catch (_: FileNotFoundException) {
            return@withLock BuiltInEnsureOutcome.Failed(
                DictionaryError.MissingPackageAsset(MANIFEST_FILE),
                priorWorking?.second,
                priorWorking?.first,
            )
        } catch (err: Exception) {
            return@withLock BuiltInEnsureOutcome.Failed(
                DictionaryError.CorruptedEdition(err.message ?: "Invalid dictionary manifest"),
                priorWorking?.second,
                priorWorking?.first,
            )
        }

        if (!forceReinstall && priorWorking != null) {
            val (receipt, existingFile) = priorWorking
            if (receipt.editionId == manifest.editionId &&
                receipt.installedSha256 == manifest.storage.uncompressedSha256 &&
                sqliteValidator(existingFile, manifest.editionId, manifest.language, false) is SqliteEditionValidationResult.Valid
            ) {
                return@withLock BuiltInEnsureOutcome.Ready(
                    sqliteFile = existingFile,
                    receipt = receipt,
                    provenance = manifest.provenance,
                    unpackedNow = false,
                    durationMs = (System.nanoTime() - startNanos) / 1_000_000L,
                )
            }
        }

        if (!editionsDirectory.mkdirs() && !editionsDirectory.isDirectory) {
            return@withLock BuiltInEnsureOutcome.Failed(
                DictionaryError.IoFailure("Couldn't create editions directory: ${editionsDirectory.path}"),
                priorWorking?.second,
                priorWorking?.first,
            )
        }

        val requiredBytes = manifest.storage.uncompressedSizeBytes + storageHeadroomBytes
        val availableBytes = availableSpaceProvider(editionsDirectory)
        if (availableBytes < requiredBytes) {
            return@withLock BuiltInEnsureOutcome.Failed(
                DictionaryError.InsufficientStorage(requiredBytes, availableBytes),
                priorWorking?.second,
                priorWorking?.first,
            )
        }

        val token = UUID.randomUUID().toString().take(8)
        val stagedFile = File(editionsDirectory, "${manifest.storage.sqliteFile}.tmp.$token")
        val stagedReceiptFile = File(editionsDirectory, "$ACTIVE_RECEIPT_FILE.tmp.$token")
        installingNow = true
        try {
            val unpackError = streamDecompressAndVerify(manifest, stagedFile)
            if (unpackError != null) {
                return@withLock BuiltInEnsureOutcome.Failed(unpackError, priorWorking?.second, priorWorking?.first)
            }

            currentCoroutineContext().ensureActive()
            val validation = sqliteValidator(stagedFile, manifest.editionId, manifest.language, true)
            if (validation is SqliteEditionValidationResult.Invalid) {
                return@withLock BuiltInEnsureOutcome.Failed(validation.error, priorWorking?.second, priorWorking?.first)
            }

            val receipt = InstalledEditionReceipt(
                editionId = manifest.editionId,
                language = manifest.language,
                languageName = manifest.languageName,
                displayName = manifest.displayName,
                sqliteFileName = manifest.storage.sqliteFile,
                installedSha256 = manifest.storage.uncompressedSha256,
                uncompressedSizeBytes = manifest.storage.uncompressedSizeBytes,
                schemaVersion = manifest.storage.schemaVersion,
                installedAtEpochMs = System.currentTimeMillis(),
                entryCount = manifest.entryCount,
                senseCount = manifest.senseCount,
                lookupKeyCount = manifest.lookupKeyCount,
            )
            stagedReceiptFile.writeText(receipt.toJson(), Charsets.UTF_8)

            val targetFile = File(editionsDirectory, manifest.storage.sqliteFile)
            val swapped = atomicSwapEdition(
                stagedFile = stagedFile,
                targetFile = targetFile,
                stagedReceiptFile = stagedReceiptFile,
                priorFile = priorWorking?.second,
                onBeforeReplaceActiveFile = onBeforeReplaceActiveFile,
            )
            if (!swapped) {
                return@withLock BuiltInEnsureOutcome.Failed(
                    DictionaryError.IoFailure("Atomic swap failed for ${manifest.editionId}"),
                    priorWorking?.second,
                    priorWorking?.first,
                )
            }

            BuiltInEnsureOutcome.Ready(
                sqliteFile = targetFile,
                receipt = receipt,
                provenance = manifest.provenance,
                unpackedNow = true,
                durationMs = (System.nanoTime() - startNanos) / 1_000_000L,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (missing: FileNotFoundException) {
            BuiltInEnsureOutcome.Failed(
                DictionaryError.MissingPackageAsset(missing.message ?: "chunk"),
                priorWorking?.second,
                priorWorking?.first,
            )
        } catch (err: ChunkChecksumFailedException) {
            BuiltInEnsureOutcome.Failed(err.error, priorWorking?.second, priorWorking?.first)
        } catch (err: ZipException) {
            BuiltInEnsureOutcome.Failed(
                DictionaryError.CorruptedEdition(err.message ?: "Corrupted gzip stream"),
                priorWorking?.second,
                priorWorking?.first,
            )
        } catch (err: IOException) {
            BuiltInEnsureOutcome.Failed(
                DictionaryError.IoFailure(err.message ?: "Failed unpacking offline dictionary"),
                priorWorking?.second,
                priorWorking?.first,
            )
        } finally {
            installingNow = false
            if (stagedFile.exists()) stagedFile.delete()
            if (stagedReceiptFile.exists()) stagedReceiptFile.delete()
        }
    }

    private suspend fun streamDecompressAndVerify(
        manifest: BuiltInDictionaryManifest,
        stagedFile: File,
    ): DictionaryError? {
        val storage = manifest.storage
        val combinedDigest = MessageDigest.getInstance("SHA-256")
        val uncompressedDigest = MessageDigest.getInstance("SHA-256")
        val chunkStream = ChunkVerifyingInputStream(storage.chunks, assetSource, combinedDigest)

        var totalUncompressedBytes = 0L
        val buffer = ByteArray(STREAM_BUFFER_BYTES)

        chunkStream.use { rawChunks ->
            try {
                GZIPInputStream(BufferedInputStream(rawChunks.asNonClosingView(), STREAM_BUFFER_BYTES), STREAM_BUFFER_BYTES).use { gzip ->
                    FileOutputStream(stagedFile).use { out ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = gzip.read(buffer)
                            if (n < 0) break
                            totalUncompressedBytes += n
                            if (totalUncompressedBytes > storage.uncompressedSizeBytes) {
                                rawChunks.drainAndVerifyRemaining()
                                return DictionaryError.CorruptedEdition(
                                    "Decompressed size exceeded manifest limit (${storage.uncompressedSizeBytes} bytes)",
                                )
                            }
                            uncompressedDigest.update(buffer, 0, n)
                            out.write(buffer, 0, n)
                        }
                        out.flush()
                        out.fd.sync()
                    }
                }
            } catch (ioErr: IOException) {
                if (ioErr is ChunkChecksumFailedException) throw ioErr
                rawChunks.drainAndVerifyRemaining()
                throw ioErr
            }
            rawChunks.drainAndVerifyRemaining()
        }

        val actualCompressedSha = combinedDigest.digest().toSha256Hex()
        if (chunkStream.totalBytesRead != storage.compressedSizeBytes || actualCompressedSha != storage.compressedSha256) {
            return DictionaryError.ChecksumMismatch("combined gzip stream", storage.compressedSha256, actualCompressedSha)
        }

        val actualUncompressedSha = uncompressedDigest.digest().toSha256Hex()
        if (totalUncompressedBytes != storage.uncompressedSizeBytes || actualUncompressedSha != storage.uncompressedSha256) {
            return DictionaryError.ChecksumMismatch("uncompressed SQLite file", storage.uncompressedSha256, actualUncompressedSha)
        }
        return null
    }

    private fun atomicSwapEdition(
        stagedFile: File,
        targetFile: File,
        stagedReceiptFile: File,
        priorFile: File?,
        onBeforeReplaceActiveFile: (() -> Unit)?,
    ): Boolean {
        val receiptFile = File(editionsDirectory, ACTIVE_RECEIPT_FILE)
        val replacingSamePath = targetFile.exists()
        val backupFile = File(editionsDirectory, "${targetFile.name}.bak")
        if (backupFile.exists()) backupFile.delete()

        if (replacingSamePath) {
            onBeforeReplaceActiveFile?.invoke()
            if (!targetFile.renameTo(backupFile)) return false
        }
        if (!stagedFile.renameTo(targetFile)) {
            if (replacingSamePath && backupFile.exists()) backupFile.renameTo(targetFile)
            return false
        }

        val receiptBackup = File(editionsDirectory, "$ACTIVE_RECEIPT_FILE.bak")
        if (receiptBackup.exists()) receiptBackup.delete()
        val hadReceipt = receiptFile.exists()
        if (hadReceipt) receiptFile.renameTo(receiptBackup)
        if (!stagedReceiptFile.renameTo(receiptFile)) {
            if (hadReceipt && receiptBackup.exists()) receiptBackup.renameTo(receiptFile)
            if (replacingSamePath && backupFile.exists()) {
                targetFile.delete()
                backupFile.renameTo(targetFile)
            }
            return false
        }

        if (receiptBackup.exists()) receiptBackup.delete()
        if (backupFile.exists()) backupFile.delete()
        if (!replacingSamePath) {
            onBeforeReplaceActiveFile?.invoke()
            if (priorFile != null && priorFile.absolutePath != targetFile.absolutePath && priorFile.exists()) {
                priorFile.delete()
            }
        }
        return true
    }

    private fun readActiveReceipt(): InstalledEditionReceipt? {
        val file = File(editionsDirectory, ACTIVE_RECEIPT_FILE)
        if (!file.isFile) return null
        return runCatching { InstalledEditionReceipt.parse(file.readText(Charsets.UTF_8)) }.getOrNull()
    }

    private fun cleanupStaleTempFiles() {
        if (!editionsDirectory.isDirectory) return
        editionsDirectory.listFiles { f ->
            f.isFile && (f.name.contains(".tmp.") || f.name.endsWith(".tmp"))
        }.orEmpty().forEach { it.delete() }
    }

    companion object {
        const val MANIFEST_FILE = "manifest.json"
        const val ACTIVE_RECEIPT_FILE = "built_in_active.json"
        const val DEFAULT_STORAGE_HEADROOM_BYTES = 16L * 1024L * 1024L
        private const val STREAM_BUFFER_BYTES = 64 * 1024

        fun defaultUsableSpaceBytes(directory: File): Long {
            var probe: File? = directory
            while (probe != null && !probe.exists()) probe = probe.parentFile
            return probe?.usableSpace ?: 0L
        }
    }
}
