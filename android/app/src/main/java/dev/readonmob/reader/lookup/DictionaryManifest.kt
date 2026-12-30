package dev.readonmob.reader.lookup

import android.content.res.AssetManager
import java.io.InputStream
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

internal interface DictionaryAssetSource {
    fun open(relativePath: String): InputStream
}

internal class AndroidDictionaryAssetSource(
    private val assetManager: AssetManager,
    private val basePath: String = DEFAULT_BUILT_IN_ASSET_PATH,
) : DictionaryAssetSource {
    override fun open(relativePath: String): InputStream {
        val clean = relativePath.trimStart('/')
        val fullPath = if (basePath.isEmpty()) clean else "$basePath/$clean"
        return assetManager.open(fullPath)
    }

    companion object {
        const val DEFAULT_BUILT_IN_ASSET_PATH = "dictionaries/edition"
    }
}

internal data class BuiltInChunkSpec(
    val file: String,
    val sizeBytes: Long,
    val sha256: String,
)

internal data class BuiltInStorageSpec(
    val schemaVersion: Int,
    val sqliteFile: String,
    val uncompressedSizeBytes: Long,
    val uncompressedSha256: String,
    val pageSize: Int,
    val compression: String,
    val compressedSizeBytes: Long,
    val compressedSha256: String,
    val chunks: List<BuiltInChunkSpec>,
)

internal data class BuiltInDictionaryManifest(
    val formatVersion: Int,
    val editionId: String,
    val displayName: String,
    val language: String,
    val languageName: String,
    val entryCount: Int,
    val senseCount: Int,
    val lookupKeyCount: Int,
    val storage: BuiltInStorageSpec,
    val provenance: DictionaryEditionProvenance,
) {
    fun toPackInfo(status: DictionaryEditionStatus): DictionaryPackInfo = DictionaryPackInfo(
        language = language,
        displayName = displayName,
        entryCount = entryCount,
        builtIn = true,
        editionId = editionId,
        languageName = languageName,
        senseCount = senseCount,
        lookupKeyCount = lookupKeyCount,
        installedSizeBytes = storage.uncompressedSizeBytes,
        format = DictionaryEditionFormat.SQLITE_INDEX,
        status = status,
        provenance = provenance,
    )
}

internal data class InstalledEditionReceipt(
    val editionId: String,
    val language: String,
    val languageName: String,
    val displayName: String,
    val sqliteFileName: String,
    val installedSha256: String,
    val uncompressedSizeBytes: Long,
    val schemaVersion: Int,
    val installedAtEpochMs: Long,
    val entryCount: Int,
    val senseCount: Int,
    val lookupKeyCount: Int,
) {
    fun toJson(): String = JSONObject().apply {
        put("editionId", editionId)
        put("language", language)
        put("languageName", languageName)
        put("displayName", displayName)
        put("sqliteFileName", sqliteFileName)
        put("installedSha256", installedSha256)
        put("uncompressedSizeBytes", uncompressedSizeBytes)
        put("schemaVersion", schemaVersion)
        put("installedAtEpochMs", installedAtEpochMs)
        put("entryCount", entryCount)
        put("senseCount", senseCount)
        put("lookupKeyCount", lookupKeyCount)
    }.toString()

    fun toPackInfo(
        status: DictionaryEditionStatus,
        provenance: DictionaryEditionProvenance? = null,
    ): DictionaryPackInfo = DictionaryPackInfo(
        language = language,
        displayName = displayName,
        entryCount = entryCount,
        builtIn = true,
        editionId = editionId,
        languageName = languageName,
        senseCount = senseCount,
        lookupKeyCount = lookupKeyCount,
        installedSizeBytes = uncompressedSizeBytes,
        format = DictionaryEditionFormat.SQLITE_INDEX,
        status = status,
        provenance = provenance,
    )

    companion object {
        fun parse(jsonText: String): InstalledEditionReceipt? = runCatching {
            val root = JSONObject(jsonText)
            val editionId = root.getString("editionId").trim()
            val language = root.getString("language").trim().lowercase(Locale.ROOT)
            val fileName = root.getString("sqliteFileName").trim()
            val sha = root.getString("installedSha256").trim().lowercase(Locale.ROOT)
            val size = root.getLong("uncompressedSizeBytes")
            val schema = root.getInt("schemaVersion")
            if (!isValidEditionId(editionId) || !isValidLanguageCode(language) || !isSafeLeafName(fileName) || !isValidSha256Hex(sha) || size <= 0L) {
                return null
            }
            InstalledEditionReceipt(
                editionId = editionId,
                language = language,
                languageName = root.optString("languageName", language).ifBlank { language },
                displayName = root.optString("displayName", editionId).ifBlank { editionId },
                sqliteFileName = fileName,
                installedSha256 = sha,
                uncompressedSizeBytes = size,
                schemaVersion = schema,
                installedAtEpochMs = root.optLong("installedAtEpochMs", 0L),
                entryCount = root.optInt("entryCount", 0),
                senseCount = root.optInt("senseCount", 0),
                lookupKeyCount = root.optInt("lookupKeyCount", 0),
            )
        }.getOrNull()
    }
}

internal object DictionaryManifestParser {
    const val SUPPORTED_FORMAT_VERSION = 1
    const val SUPPORTED_SCHEMA_VERSION = 1

    fun parse(jsonText: String): BuiltInDictionaryManifest {
        val root = JSONObject(jsonText)
        val formatVersion = root.getInt("formatVersion")
        require(formatVersion == SUPPORTED_FORMAT_VERSION) {
            "Unsupported dictionary manifest formatVersion: $formatVersion"
        }

        val editionId = root.getString("editionId").trim()
        require(isValidEditionId(editionId)) { "Invalid editionId: $editionId" }
        val displayName = root.getString("displayName").trim()
        require(displayName.isNotEmpty()) { "Missing displayName" }
        val language = root.getString("language").trim().lowercase(Locale.ROOT)
        require(isValidLanguageCode(language)) { "Invalid language code: $language" }
        val languageName = root.optString("languageName", language).trim().ifEmpty { language }

        val storageObj = root.getJSONObject("storage")
        val schemaVersion = storageObj.getInt("schemaVersion")
        require(schemaVersion == SUPPORTED_SCHEMA_VERSION) {
            "Unsupported dictionary storage schemaVersion: $schemaVersion"
        }
        val sqliteFile = storageObj.getString("sqliteFile").trim()
        require(isSafeLeafName(sqliteFile)) { "Invalid sqliteFile: $sqliteFile" }
        val uncompressedSize = storageObj.getLong("uncompressedSizeBytes")
        require(uncompressedSize > 0L) { "uncompressedSizeBytes must be positive" }
        val uncompressedSha = storageObj.getString("uncompressedSha256").trim().lowercase(Locale.ROOT)
        require(isValidSha256Hex(uncompressedSha)) { "Invalid uncompressedSha256" }
        val pageSize = storageObj.optInt("pageSize", 4096)
        val compression = storageObj.getString("compression").trim().lowercase(Locale.ROOT)
        require(compression == "gzip") { "Unsupported compression: $compression" }
        val compressedSize = storageObj.getLong("compressedSizeBytes")
        require(compressedSize > 0L) { "compressedSizeBytes must be positive" }
        val compressedSha = storageObj.getString("compressedSha256").trim().lowercase(Locale.ROOT)
        require(isValidSha256Hex(compressedSha)) { "Invalid compressedSha256" }

        val chunksArray = storageObj.getJSONArray("chunks")
        require(chunksArray.length() > 0) { "Manifest must declare at least one chunk" }
        val chunks = buildList {
            for (i in 0 until chunksArray.length()) {
                val obj = chunksArray.getJSONObject(i)
                val file = obj.getString("file").trim()
                require(isSafeLeafName(file)) { "Invalid chunk file name: $file" }
                val size = obj.getLong("sizeBytes")
                require(size > 0L) { "Chunk size must be positive for $file" }
                val sha = obj.getString("sha256").trim().lowercase(Locale.ROOT)
                require(isValidSha256Hex(sha)) { "Invalid chunk sha256 for $file" }
                add(BuiltInChunkSpec(file, size, sha))
            }
        }
        require(chunks.sumOf { it.sizeBytes } == compressedSize) {
            "Sum of chunk sizes does not match compressedSizeBytes"
        }

        val counts = root.optJSONObject("counts") ?: JSONObject()
        val entryCount = counts.optInt("entries", 0)
        val senseCount = counts.optInt("senses", 0)
        val lookupKeyCount = counts.optInt("lookupKeys", 0)

        val source = root.optJSONObject("source") ?: JSONObject()
        val license = root.optJSONObject("license") ?: JSONObject()
        val attribution = root.optJSONObject("attribution") ?: JSONObject()
        val noticesFile = license.optString("noticesFile", "").trim().takeIf { isSafeLeafName(it) }
        val licenseFile = license.optString("licenseFile", "").trim().takeIf { isSafeLeafName(it) }

        val provenance = DictionaryEditionProvenance(
            editionId = editionId,
            displayName = displayName,
            language = language,
            languageName = languageName,
            sourceName = source.optString("name", ""),
            sourceUrl = source.optString("url", ""),
            dumpDate = source.optString("dumpDate", ""),
            extractedDate = source.optString("extractedDate", ""),
            extractor = source.optString("extractor", ""),
            extractorVersion = source.optString("extractorVersion", ""),
            sourceSha256 = source.optString("sourceSha256", ""),
            licenseSpdx = license.optString("spdx", ""),
            licenseName = license.optString("name", ""),
            licenseUrl = license.optString("url", ""),
            shareAlike = license.optBoolean("shareAlike", false),
            requiredNotice = attribution.optString("requiredNotice", ""),
            contributors = attribution.optString("contributors", ""),
            extractorCredit = attribution.optString("extractorCredit", ""),
            citation = attribution.optString("citation", ""),
            filteringRules = readStringArray(source.optJSONArray("filteringRules")),
            creditsAssetPath = noticesFile,
            licenseAssetPath = licenseFile,
        )

        return BuiltInDictionaryManifest(
            formatVersion = formatVersion,
            editionId = editionId,
            displayName = displayName,
            language = language,
            languageName = languageName,
            entryCount = entryCount,
            senseCount = senseCount,
            lookupKeyCount = lookupKeyCount,
            storage = BuiltInStorageSpec(
                schemaVersion = schemaVersion,
                sqliteFile = sqliteFile,
                uncompressedSizeBytes = uncompressedSize,
                uncompressedSha256 = uncompressedSha,
                pageSize = pageSize,
                compression = compression,
                compressedSizeBytes = compressedSize,
                compressedSha256 = compressedSha,
                chunks = chunks,
            ),
            provenance = provenance,
        )
    }

    private fun readStringArray(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        return buildList(array.length()) {
            for (i in 0 until array.length()) {
                array.optString(i).trim().takeIf { it.isNotEmpty() }?.let(::add)
            }
        }
    }
}

internal fun isSafeLeafName(name: String): Boolean =
    name.isNotEmpty() && !name.contains('/') && !name.contains('\\') && !name.contains("..") && name != "."
