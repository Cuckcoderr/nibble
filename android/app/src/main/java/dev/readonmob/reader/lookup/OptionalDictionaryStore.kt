package dev.readonmob.reader.lookup

import android.content.Context
import android.net.Uri
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class OptionalDictionaryStore(
    private val context: Context,
    private val optionalDirectory: File,
    private val availableSpaceProvider: (File) -> Long = BuiltInDictionaryInstaller::defaultUsableSpaceBytes,
) {
    private val storeMutex = Mutex()
    private val registry = OptionalDictionaryRegistry(optionalDirectory)

    @Volatile
    private var onBeforeRegistryCommitHook: (() -> Unit)? = null

    @Volatile
    private var onAfterRegistryCommitHook: (() -> Unit)? = null

    fun setTestHooks(
        onBeforeRegistryCommit: (() -> Unit)? = null,
        onAfterRegistryCommit: (() -> Unit)? = null,
    ) {
        onBeforeRegistryCommitHook = onBeforeRegistryCommit
        onAfterRegistryCommitHook = onAfterRegistryCommit
    }

    suspend fun previewImport(
        uri: Uri,
        installedPacks: List<DictionaryPackInfo>,
        protectedBuiltInEditionId: String?,
    ): DictionaryImportPreview = OptionalDictionaryProber.previewImport(
        context = context,
        uri = uri,
        installedPacks = installedPacks,
        protectedBuiltInEditionId = protectedBuiltInEditionId,
        availableStorageBytes = availableSpaceProvider(optionalDirectory),
    )

    suspend fun recoverAndListPersisted(): List<PersistedOptionalEdition> = storeMutex.withLock {
        registry.recoverRegistryIfNeeded()
        registry.cleanupStaleStaging()
        val records = registry.readRecords()
        val activeDirs = HashSet<String>()
        val verified = ArrayList<PersistedOptionalEdition>()

        for (record in records) {
            val file = registry.resolveRecordFile(record, record.sqliteFileName) ?: continue
            if (!registry.verifyPersistedSqliteFile(record, file)) continue
            verified.add(record)
            record.generation?.let { gen -> activeDirs.add("${record.editionId}/$gen") }
        }
        registry.gcUnreferencedGenerationDirs(activeDirs)
        verified
    }

    fun sqliteFileFor(record: PersistedOptionalEdition): File? = registry.resolveRecordFile(record, record.sqliteFileName)

    fun readCreditsText(editionId: String, provenance: DictionaryEditionProvenance?): DictionaryCreditsText? {
        val record = registry.readRecords().firstOrNull { it.editionId == editionId }
        val creditsMd = record?.creditsFileName?.let { registry.resolveRecordFile(record, it) }
            ?.takeIf { it.isFile }
            ?.let { runCatching { it.readText(Charsets.UTF_8) }.getOrNull() }
        val licenseTxt = record?.licenseFileName?.let { registry.resolveRecordFile(record, it) }
            ?.takeIf { it.isFile }
            ?.let { runCatching { it.readText(Charsets.UTF_8) }.getOrNull() }
        if (creditsMd != null || licenseTxt != null) {
            return DictionaryCreditsText(
                editionId = editionId,
                creditsMarkdown = creditsMd ?: OptionalDictionaryProber.synthesizeCredits(provenance, editionId),
                licenseText = licenseTxt ?: OptionalDictionaryProber.synthesizeLicense(provenance),
            )
        }
        return provenance?.let {
            DictionaryCreditsText(
                editionId = editionId,
                creditsMarkdown = OptionalDictionaryProber.synthesizeCredits(it, editionId),
                licenseText = OptionalDictionaryProber.synthesizeLicense(it),
            )
        }
    }

    /**
     * Stages and validates the complete edition set (SQLite + optional credits/license) in an
     * immutable generation directory, then activates it through a single durable registry commit.
     * Existing active files, credits, and concurrent handles remain untouched until commit succeeds.
     */
    suspend fun importFromUri(
        uri: Uri,
        protectedBuiltInEditionId: String?,
        onActivated: suspend (ImportedOptionalSqlite) -> Unit,
    ): ImportedOptionalSqlite = storeMutex.withLock {
        currentCoroutineContext().ensureActive()
        registry.recoverRegistryIfNeeded()
        registry.cleanupStaleStaging()
        registry.ensureDirs()

        val token = UUID.randomUUID().toString().take(10)
        val stageDir = File(registry.stagingRoot, "stage-$token").apply {
            if (!mkdirs() && !isDirectory) throw IOException("Couldn't create dictionary staging directory.")
        }
        val stagedSqlite = File(stageDir, INDEX_FILE_NAME)
        var stagedCredits: File? = null
        var stagedLicense: File? = null
        var generationDir: File? = null
        var committed = false

        try {
            val stream = context.contentResolver.openInputStream(uri)
                ?: throw IOException("Couldn't open selected dictionary file.")
            stream.use { rawIn ->
                val buffered = BufferedInputStream(rawIn, STREAM_BUFFER_BYTES)
                buffered.mark(64)
                val header = ByteArray(16)
                val readCount = buffered.read(header)
                if (readCount <= 0) throw IOException("Selected dictionary file is empty.")
                buffered.reset()

                when {
                    OptionalDictionaryProber.isSqliteMagic(header, readCount) ->
                        streamBoundedToFile(buffered, stagedSqlite, MAX_OPTIONAL_SQLITE_BYTES)
                    OptionalDictionaryProber.isGzipMagic(header, readCount) ->
                        GZIPInputStream(buffered, STREAM_BUFFER_BYTES).use { gz ->
                            streamBoundedToFile(gz, stagedSqlite, MAX_OPTIONAL_SQLITE_BYTES)
                        }
                    OptionalDictionaryProber.isZipMagic(header, readCount) -> {
                        val extracted = extractZipBundle(buffered, stageDir, stagedSqlite)
                        stagedCredits = extracted.first
                        stagedLicense = extracted.second
                    }
                    else -> throw IllegalArgumentException(
                        "Unsupported dictionary file format. Choose a valid SQLite, .sqlite.gz, .zip, or legacy .json file.",
                    )
                }
            }

            currentCoroutineContext().ensureActive()
            val validation = SqliteDictionaryStore.validateDatabaseFile(stagedSqlite, runQuickCheck = true)
            val valid = when (validation) {
                is SqliteEditionValidationResult.Invalid -> throw IOException(validation.error.message)
                is SqliteEditionValidationResult.Valid -> validation
            }
            val editionId = valid.provenance.editionId
            if (!isValidEditionId(editionId)) throw IOException("Unsafe edition ID: $editionId")
            if (editionId == protectedBuiltInEditionId) {
                throw IllegalArgumentException("Built-in English edition cannot be overwritten. Import a distinct optional edition ID.")
            }

            val sqliteSize = stagedSqlite.length()
            if (availableSpaceProvider(optionalDirectory) < STORAGE_HEADROOM_BYTES) {
                throw IOException("Not enough free storage to activate optional dictionary.")
            }
            val sqliteSha = registry.computeFileSha256(stagedSqlite)

            val editionParent = registry.safeChild(registry.editionsRoot, editionId)
            if (!editionParent.mkdirs() && !editionParent.isDirectory) {
                throw IOException("Couldn't prepare directory for $editionId")
            }
            val generation = "gen-${System.currentTimeMillis()}-$token"
            val targetGenDir = registry.safeChild(editionParent, generation)
            if (!stageDir.renameTo(targetGenDir)) {
                throw IOException("Couldn't promote staged edition $editionId")
            }
            generationDir = targetGenDir

            val finalSqlite = registry.safeChild(targetGenDir, INDEX_FILE_NAME)
            val priorRecords = registry.readRecords()
            val superseded = priorRecords.firstOrNull { it.editionId == editionId }
            val newRecord = PersistedOptionalEdition(
                editionId = editionId,
                language = valid.provenance.language,
                generation = generation,
                sqliteFileName = INDEX_FILE_NAME,
                sqliteSha256 = sqliteSha,
                sqliteSizeBytes = sqliteSize,
                creditsFileName = stagedCredits?.name,
                licenseFileName = stagedLicense?.name,
            )

            // SINGLE DURABLE ACTIVATION POINT:
            currentCoroutineContext().ensureActive()
            onBeforeRegistryCommitHook?.invoke()
            // Once saved, the new edition must also be taken into use, even if the import is cancelled.
            withContext(NonCancellable) {
                registry.commitAtomically(priorRecords.filterNot { it.editionId == editionId } + newRecord)
                committed = true
                onAfterRegistryCommitHook?.invoke()

                val result = ImportedOptionalSqlite(newRecord, finalSqlite, valid.provenance)
                onActivated(result)
                superseded?.let(registry::deleteRecordFilesBestEffort)
                result
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            if (stageDir.exists()) stageDir.deleteRecursively()
            if (!committed) generationDir?.takeIf { it.exists() }?.deleteRecursively()
        }
    }

    /**
     * Durable removal: deactivates edition in registry FIRST, closes live handles, then deletes files.
     */
    suspend fun deactivateAndRemove(
        editionId: String,
        onDeactivated: suspend () -> Unit,
    ): Boolean = storeMutex.withLock {
        registry.recoverRegistryIfNeeded()
        val current = registry.readRecords()
        val match = current.firstOrNull { it.editionId == editionId } ?: return@withLock false

        onBeforeRegistryCommitHook?.invoke()
        // Once saved, the removal must be finished, even if the caller is cancelled.
        withContext(NonCancellable) {
            registry.commitAtomically(current.filterNot { it.editionId == editionId })
            onDeactivated()
            onAfterRegistryCommitHook?.invoke()

            registry.deleteRecordFilesBestEffort(match)
        }
        true
    }

    fun looksLikeJsonStream(uri: Uri): Boolean = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(64)
            val n = input.read(buf)
            if (n <= 0) return false
            String(buf, 0, n, Charsets.UTF_8).trimStart('\uFEFF', ' ', '\t', '\r', '\n').startsWith("{")
        } ?: false
    }.getOrDefault(false)

    private suspend fun extractZipBundle(input: InputStream, stageDir: File, stagedSqlite: File): Pair<File?, File?> {
        var foundSqlite = false
        var creditsFile: File? = null
        var licenseFile: File? = null
        ZipInputStream(input).use { zis ->
            var entryCount = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val entry = zis.nextEntry ?: break
                entryCount++
                if (entryCount > MAX_ZIP_ENTRIES) throw IOException("Dictionary archive contains too many entries.")
                val entryName = entry.name.replace('\\', '/')
                if (entryName.startsWith("/") || entryName.split('/').any { it == ".." }) {
                    throw IOException("Invalid path in dictionary archive: $entryName")
                }
                if (entry.isDirectory) continue
                val leaf = entryName.substringAfterLast('/')
                when {
                    leaf.endsWith(".sqlite", ignoreCase = true) && !foundSqlite -> {
                        streamBoundedToFile(zis, stagedSqlite, MAX_OPTIONAL_SQLITE_BYTES)
                        foundSqlite = true
                    }
                    leaf.endsWith(".sqlite.gz", ignoreCase = true) && !foundSqlite -> {
                        val gzTmp = File(stageDir, "bundle.gz.tmp")
                        try {
                            streamBoundedToFile(zis, gzTmp, MAX_OPTIONAL_SQLITE_BYTES)
                            GZIPInputStream(BufferedInputStream(gzTmp.inputStream(), STREAM_BUFFER_BYTES)).use { gz ->
                                streamBoundedToFile(gz, stagedSqlite, MAX_OPTIONAL_SQLITE_BYTES)
                            }
                            foundSqlite = true
                        } finally {
                            if (gzTmp.exists()) gzTmp.delete()
                        }
                    }
                    leaf.equals(CREDITS_FILE_NAME, ignoreCase = true) -> {
                        val target = File(stageDir, CREDITS_FILE_NAME)
                        streamBoundedToFile(zis, target, MAX_NOTICE_BYTES)
                        creditsFile = target
                    }
                    leaf.equals(LICENSE_FILE_NAME, ignoreCase = true) -> {
                        val target = File(stageDir, LICENSE_FILE_NAME)
                        streamBoundedToFile(zis, target, MAX_NOTICE_BYTES)
                        licenseFile = target
                    }
                }
            }
        }
        if (!foundSqlite) throw IOException("Dictionary archive does not contain a .sqlite or .sqlite.gz index.")
        return creditsFile to licenseFile
    }

    private suspend fun streamBoundedToFile(input: InputStream, target: File, maxBytes: Long) {
        if (availableSpaceProvider(optionalDirectory) < STORAGE_HEADROOM_BYTES) {
            throw IOException("Not enough free storage to stage optional dictionary.")
        }
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        var total = 0L
        FileOutputStream(target).use { out ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (total > maxBytes) {
                    throw IOException("Dictionary file exceeds maximum supported size (${maxBytes / (1024 * 1024)} MiB).")
                }
                out.write(buffer, 0, n)
            }
            out.flush()
            out.fd.sync()
        }
    }

    data class ImportedOptionalSqlite(
        val record: PersistedOptionalEdition,
        val sqliteFile: File,
        val provenance: DictionaryEditionProvenance,
    )

    companion object {
        private const val INDEX_FILE_NAME = "index.sqlite"
        private const val CREDITS_FILE_NAME = "CREDITS.md"
        private const val LICENSE_FILE_NAME = "LICENSE.txt"
        private const val STREAM_BUFFER_BYTES = 64 * 1024
        private const val MAX_OPTIONAL_SQLITE_BYTES = 512L * 1024L * 1024L
        private const val MAX_NOTICE_BYTES = 512L * 1024L
        private const val MAX_ZIP_ENTRIES = 64
        private const val STORAGE_HEADROOM_BYTES = 16L * 1024L * 1024L
    }
}
