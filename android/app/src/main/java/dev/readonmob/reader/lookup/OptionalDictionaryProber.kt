package dev.readonmob.reader.lookup

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

internal enum class DictionaryImportFormat {
    SQLITE,
    GZIP_SQLITE,
    ZIP_BUNDLE,
    LEGACY_JSON,
    UNKNOWN,
}

internal data class DictionaryImportPreview(
    val uri: Uri,
    val fileName: String,
    val format: DictionaryImportFormat,
    val sourceSizeBytes: Long?,
    val estimatedInstalledBytes: Long?,
    val availableStorageBytes: Long,
    val editionId: String? = null,
    val displayName: String? = null,
    val language: String? = null,
    val entryCount: Int? = null,
    val replacesEdition: DictionaryPackInfo? = null,
    val conflictsWithBuiltIn: Boolean = false,
    val insufficientStorage: Boolean = false,
)

internal object OptionalDictionaryProber {
    private const val STREAM_BUFFER_BYTES = 64 * 1024
    private const val MAX_OPTIONAL_SQLITE_BYTES = 512L * 1024L * 1024L
    private const val MAX_NOTICE_BYTES = 512 * 1024
    private const val MAX_ZIP_ENTRIES = 64
    private const val STORAGE_HEADROOM_BYTES = 16L * 1024L * 1024L
    private const val PROBE_PREFIX = "dict-probe-"
    private const val STALE_PROBE_MILLIS = 60L * 60L * 1000L
    private val SQLITE_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

    suspend fun previewImport(
        context: Context,
        uri: Uri,
        installedPacks: List<DictionaryPackInfo>,
        protectedBuiltInEditionId: String?,
        availableStorageBytes: Long,
    ): DictionaryImportPreview {
        deleteStaleProbes(context)
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "dictionary"
        var size: Long? = null
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { c ->
                    if (c.moveToFirst()) {
                        val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIdx >= 0 && !c.isNull(nameIdx)) name = c.getString(nameIdx)
                        val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIdx >= 0 && !c.isNull(sizeIdx)) size = c.getLong(sizeIdx)
                    }
                }
        }
        if (size == null && uri.scheme == "file") {
            size = uri.path?.let(::File)?.takeIf { it.isFile }?.length()
        }

        val probed = probeMetadataFromUri(context, uri, size, availableStorageBytes)
        val estimatedBytes = probed.estimatedInstalledBytes ?: size
        val replaces = installedPacks.firstOrNull { pack ->
            !pack.builtIn && (
                (probed.editionId != null && pack.editionId == probed.editionId) ||
                    (probed.format == DictionaryImportFormat.LEGACY_JSON && probed.language != null && pack.language == probed.language)
                )
        }
        val builtInConflict = (probed.editionId != null && probed.editionId == protectedBuiltInEditionId) ||
            (probed.format == DictionaryImportFormat.LEGACY_JSON && probed.language == "en")
        val lowSpace = availableStorageBytes < (estimatedBytes ?: 0L) + STORAGE_HEADROOM_BYTES

        return DictionaryImportPreview(
            uri = uri,
            fileName = name,
            format = probed.format,
            sourceSizeBytes = size,
            estimatedInstalledBytes = estimatedBytes,
            availableStorageBytes = availableStorageBytes,
            editionId = probed.editionId,
            displayName = probed.displayName,
            language = probed.language,
            entryCount = probed.entryCount,
            replacesEdition = replaces,
            conflictsWithBuiltIn = builtInConflict,
            insufficientStorage = lowSpace,
        )
    }

    fun isSqliteMagic(h: ByteArray, len: Int): Boolean =
        len >= SQLITE_MAGIC.size && h.copyOfRange(0, SQLITE_MAGIC.size).contentEquals(SQLITE_MAGIC)

    fun isGzipMagic(h: ByteArray, len: Int): Boolean =
        len >= 2 && (h[0].toInt() and 0xFF) == 0x1F && (h[1].toInt() and 0xFF) == 0x8B

    fun isZipMagic(h: ByteArray, len: Int): Boolean =
        len >= 4 && h[0] == 0x50.toByte() && h[1] == 0x4B.toByte() && h[2] == 0x03.toByte() && h[3] == 0x04.toByte()

    fun synthesizeCredits(p: DictionaryEditionProvenance?, editionId: String): String = buildString {
        appendLine("# ${p?.displayName ?: editionId}")
        appendLine()
        appendLine("- Edition ID: $editionId")
        if (p != null) {
            if (p.languageName.isNotBlank()) appendLine("- Language: ${p.languageName} (${p.language})")
            if (p.sourceName.isNotBlank()) appendLine("- Source: ${p.sourceName}")
            if (p.sourceUrl.isNotBlank()) appendLine("- Source URL: ${p.sourceUrl}")
            if (p.dumpDate.isNotBlank()) appendLine("- Dump date: ${p.dumpDate}")
            if (p.extractor.isNotBlank()) appendLine("- Extractor: ${p.extractor} ${p.extractorVersion}".trim())
            if (p.licenseName.isNotBlank()) appendLine("- License: ${p.licenseName} (${p.licenseSpdx})")
            if (p.requiredNotice.isNotBlank()) { appendLine(); appendLine(p.requiredNotice) }
        }
    }

    fun synthesizeLicense(p: DictionaryEditionProvenance?): String = buildString {
        if (p != null) {
            appendLine("${p.licenseName} (${p.licenseSpdx})")
            if (p.licenseUrl.isNotBlank()) appendLine(p.licenseUrl)
            if (p.requiredNotice.isNotBlank()) { appendLine(); appendLine(p.requiredNotice) }
        }
    }.ifBlank { "Offline dictionary license information unavailable." }

    private data class ProbedMetadata(
        val format: DictionaryImportFormat,
        val editionId: String? = null,
        val displayName: String? = null,
        val language: String? = null,
        val entryCount: Int? = null,
        val estimatedInstalledBytes: Long? = null,
    )

    private suspend fun probeMetadataFromUri(
        context: Context,
        uri: Uri,
        sourceSize: Long?,
        availableStorageBytes: Long,
    ): ProbedMetadata = runCatching {
        val maxCopyBytes = minOf(MAX_OPTIONAL_SQLITE_BYTES, availableStorageBytes - STORAGE_HEADROOM_BYTES)
        val copyFits = maxCopyBytes > 0L && (sourceSize ?: 0L) <= maxCopyBytes
        context.contentResolver.openInputStream(uri)?.use { raw ->
            val buffered = BufferedInputStream(raw, STREAM_BUFFER_BYTES)
            buffered.mark(64)
            val header = ByteArray(64)
            val n = buffered.read(header)
            if (n <= 0) return ProbedMetadata(DictionaryImportFormat.UNKNOWN)
            buffered.reset()

            when {
                isSqliteMagic(header, n) -> {
                    val valid = when {
                        uri.scheme == "file" -> uri.path?.let(::File)?.let(::validEdition)
                        copyFits -> probeCopy(context, maxCopyBytes) { buffered }?.first
                        else -> null
                    }
                    ProbedMetadata(
                        format = DictionaryImportFormat.SQLITE,
                        editionId = valid?.provenance?.editionId,
                        displayName = valid?.provenance?.displayName,
                        language = valid?.provenance?.language,
                        entryCount = valid?.entryCount,
                        estimatedInstalledBytes = sourceSize,
                    )
                }
                isGzipMagic(header, n) -> {
                    val copy = if (copyFits) {
                        probeCopy(context, maxCopyBytes) { GZIPInputStream(buffered, STREAM_BUFFER_BYTES) }
                    } else {
                        null
                    }
                    val valid = copy?.first
                    ProbedMetadata(
                        format = DictionaryImportFormat.GZIP_SQLITE,
                        editionId = valid?.provenance?.editionId,
                        displayName = valid?.provenance?.displayName,
                        language = valid?.provenance?.language,
                        entryCount = valid?.entryCount,
                        estimatedInstalledBytes = copy?.second
                            ?: sourceSize?.let { (it * 3L).coerceAtMost(MAX_OPTIONAL_SQLITE_BYTES) },
                    )
                }
                isZipMagic(header, n) -> probeZipMetadata(context, buffered, sourceSize)
                String(header, 0, n, Charsets.UTF_8).trimStart('\uFEFF', ' ', '\t', '\r', '\n').startsWith("{") ->
                    probeLegacyJsonMetadata(buffered, sourceSize)
                else -> ProbedMetadata(DictionaryImportFormat.UNKNOWN)
            }
        } ?: ProbedMetadata(DictionaryImportFormat.UNKNOWN)
    }.getOrElse { error ->
        if (error is CancellationException) throw error
        ProbedMetadata(DictionaryImportFormat.UNKNOWN)
    }

    private fun validEdition(file: File): SqliteEditionValidationResult.Valid? =
        SqliteDictionaryStore.validateDatabaseFile(file, runQuickCheck = false) as? SqliteEditionValidationResult.Valid

    /**
     * Copies a dictionary into a file of its own, because SQLite can only open files. Gives the
     * edition and its size, or null when it is larger than [maxBytes] or cannot be read.
     */
    private suspend fun probeCopy(
        context: Context,
        maxBytes: Long,
        open: () -> InputStream,
    ): Pair<SqliteEditionValidationResult.Valid, Long>? {
        val tmp = File(context.cacheDir, "$PROBE_PREFIX${UUID.randomUUID().toString().take(8)}.sqlite")
        return try {
            var total = 0L
            open().use { input ->
                FileOutputStream(tmp).use { out ->
                    val buffer = ByteArray(STREAM_BUFFER_BYTES)
                    while (total <= maxBytes) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total <= maxBytes) out.write(buffer, 0, n)
                    }
                }
            }
            if (total > maxBytes) null else validEdition(tmp)?.let { it to total }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            null // The preview then shows the file without its contents.
        } finally {
            tmp.delete()
        }
    }

    /** Removes copies that stayed behind because Android closed the app during a preview. */
    private fun deleteStaleProbes(context: Context) {
        val staleBefore = System.currentTimeMillis() - STALE_PROBE_MILLIS
        context.cacheDir.listFiles { file -> file.name.startsWith(PROBE_PREFIX) && file.lastModified() < staleBefore }
            ?.forEach { it.delete() }
    }

    private fun probeZipMetadata(context: Context, input: InputStream, sourceSize: Long?): ProbedMetadata {
        var editionId: String? = null
        var displayName: String? = null
        var language: String? = null
        var entryCount: Int? = null
        var estBytes: Long? = null
        ZipInputStream(input).use { zis ->
            var count = 0
            while (count < MAX_ZIP_ENTRIES) {
                val entry = zis.nextEntry ?: break
                count++
                val leaf = entry.name.replace('\\', '/').substringAfterLast('/')
                if (leaf.equals("manifest.json", ignoreCase = true)) {
                    val json = zis.readBytesBounded(MAX_NOTICE_BYTES).toString(Charsets.UTF_8)
                    runCatching { DictionaryManifestParser.parse(json) }.getOrNull()?.let { m ->
                        editionId = m.editionId
                        displayName = m.displayName
                        language = m.language
                        entryCount = m.entryCount
                        estBytes = m.storage.uncompressedSizeBytes
                    }
                } else if (leaf.endsWith(".sqlite", ignoreCase = true) && isSafeLeafName(leaf)) {
                    if (estBytes == null && entry.size > 0L) estBytes = entry.size
                    if (editionId == null && (entry.size <= 0L || entry.size <= 4L * 1024L * 1024L)) {
                        val tmp = File(context.cacheDir, "$PROBE_PREFIX${UUID.randomUUID().toString().take(8)}.sqlite")
                        try {
                            val bytes = zis.readBytesBounded(4 * 1024 * 1024)
                            FileOutputStream(tmp).use { it.write(bytes) }
                            if (estBytes == null) estBytes = bytes.size.toLong()
                            (SqliteDictionaryStore.validateDatabaseFile(tmp, runQuickCheck = false) as? SqliteEditionValidationResult.Valid)?.let { v ->
                                editionId = v.provenance.editionId
                                displayName = v.provenance.displayName
                                language = v.provenance.language
                                entryCount = v.entryCount
                            }
                        } catch (_: Exception) {
                            // Oversized/unreadable entry skips inline metadata probe safely.
                        } finally {
                            if (tmp.exists()) tmp.delete()
                        }
                    }
                }
            }
        }
        return ProbedMetadata(DictionaryImportFormat.ZIP_BUNDLE, editionId, displayName, language, entryCount, estBytes ?: sourceSize)
    }

    private fun probeLegacyJsonMetadata(input: InputStream, sourceSize: Long?): ProbedMetadata {
        val bytes = input.readBytesBounded(LegacyJsonDictionaryStore.MAX_LEGACY_JSON_BYTES.toInt())
        val parsed = runCatching {
            val root = JSONObject(bytes.toString(Charsets.UTF_8))
            val lang = root.optString("language", "").trim().lowercase(Locale.ROOT).takeIf(::isValidLanguageCode)
            val name = root.optString("name", lang ?: "").trim().ifEmpty { lang }
            val count = root.optJSONObject("entries")?.length()
            Triple(lang, name, count)
        }.getOrNull()
        return ProbedMetadata(
            format = DictionaryImportFormat.LEGACY_JSON,
            editionId = parsed?.first?.let { "legacy-json:$it" },
            displayName = parsed?.second,
            language = parsed?.first,
            entryCount = parsed?.third,
            estimatedInstalledBytes = sourceSize ?: bytes.size.toLong(),
        )
    }

    private fun InputStream.readBytesBounded(maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) throw IOException("Preview entry exceeds size limit.")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
