package dev.readonmob.reader.lookup

import dev.readonmob.reader.toSha256Hex
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal data class PersistedOptionalEdition(
    val editionId: String,
    val language: String,
    val generation: String?,
    val sqliteFileName: String,
    val sqliteSha256: String? = null,
    val sqliteSizeBytes: Long? = null,
    val creditsFileName: String? = null,
    val licenseFileName: String? = null,
)

internal class OptionalDictionaryRegistry(
    val optionalDirectory: File,
) {
    val editionsRoot: File = File(optionalDirectory, EDITIONS_DIR)
    val stagingRoot: File = File(optionalDirectory, STAGING_DIR)

    fun ensureDirs() {
        if (!optionalDirectory.mkdirs() && !optionalDirectory.isDirectory) {
            throw IOException("Couldn't create optional dictionary directory.")
        }
        if (!editionsRoot.mkdirs() && !editionsRoot.isDirectory) {
            throw IOException("Couldn't create optional editions directory.")
        }
        if (!stagingRoot.mkdirs() && !stagingRoot.isDirectory) {
            throw IOException("Couldn't create optional staging directory.")
        }
    }

    fun recoverRegistryIfNeeded() {
        val target = File(optionalDirectory, REGISTRY_FILE)
        val backup = File(optionalDirectory, "$REGISTRY_FILE.bak")
        if ((!target.isFile || parseRegistryFile(target) == null) && backup.isFile && parseRegistryFile(backup) != null) {
            if (target.exists()) target.delete()
            backup.renameTo(target)
        } else if (target.isFile && parseRegistryFile(target) != null && backup.exists()) {
            backup.delete()
        }
        optionalDirectory.listFiles { f -> f.isFile && f.name.startsWith("$REGISTRY_FILE.tmp.") }
            .orEmpty()
            .forEach { it.delete() }
    }

    fun readRecords(): List<PersistedOptionalEdition> = parseRegistryFile(File(optionalDirectory, REGISTRY_FILE)).orEmpty()

    fun commitAtomically(records: List<PersistedOptionalEdition>) {
        ensureDirs()
        val arr = JSONArray()
        records.forEach { r ->
            arr.put(
                JSONObject().apply {
                    put("editionId", r.editionId)
                    put("language", r.language)
                    r.generation?.let { put("generation", it) }
                    put("sqliteFileName", r.sqliteFileName)
                    r.sqliteSha256?.let { put("sqliteSha256", it) }
                    r.sqliteSizeBytes?.let { put("sqliteSizeBytes", it) }
                    r.creditsFileName?.let { put("creditsFileName", it) }
                    r.licenseFileName?.let { put("licenseFileName", it) }
                },
            )
        }
        val target = File(optionalDirectory, REGISTRY_FILE)
        val backup = File(optionalDirectory, "$REGISTRY_FILE.bak")
        val tmp = File(optionalDirectory, "$REGISTRY_FILE.tmp.${UUID.randomUUID().toString().take(8)}")
        try {
            FileOutputStream(tmp).use { out ->
                out.write(arr.toString().toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            if (backup.exists()) backup.delete()
            val hadExisting = target.exists()
            if (hadExisting && !target.renameTo(backup)) {
                throw IOException("Couldn't preserve prior dictionary registry.")
            }
            if (!tmp.renameTo(target)) {
                if (hadExisting && backup.exists()) backup.renameTo(target)
                throw IOException("Couldn't commit dictionary registry.")
            }
            if (backup.exists()) backup.delete()
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    fun resolveRecordFile(record: PersistedOptionalEdition, leafName: String): File? {
        if (!isValidEditionId(record.editionId) || !isSafeLeafName(leafName)) return null
        val dir = if (record.generation != null) {
            if (!isSafeLeafName(record.generation)) return null
            File(File(editionsRoot, record.editionId), record.generation)
        } else {
            optionalDirectory
        }
        val candidate = File(dir, leafName)
        return candidate.takeIf(::isContainedInOptionalDir)
    }

    fun verifyPersistedSqliteFile(record: PersistedOptionalEdition, file: File): Boolean {
        if (!file.isFile) return false
        if (record.sqliteSizeBytes != null && file.length() != record.sqliteSizeBytes) return false
        if (!SqliteDictionaryStore.hasValidSqliteHeader(file)) return false
        if (record.sqliteSha256 != null) {
            val actualSha = runCatching { computeFileSha256(file) }.getOrNull() ?: return false
            if (actualSha != record.sqliteSha256) return false
        }
        return SqliteDictionaryStore.validateDatabaseFile(
            file = file,
            expectedEditionId = record.editionId,
            expectedLanguage = record.language,
            runQuickCheck = false,
        ) is SqliteEditionValidationResult.Valid
    }

    fun deleteRecordFilesBestEffort(record: PersistedOptionalEdition) {
        runCatching {
            if (record.generation != null) {
                val genDir = File(File(editionsRoot, record.editionId), record.generation)
                if (isContainedInOptionalDir(genDir)) genDir.deleteRecursively()
                val parent = File(editionsRoot, record.editionId)
                if (parent.isDirectory && parent.list().isNullOrEmpty()) parent.delete()
            } else {
                resolveRecordFile(record, record.sqliteFileName)?.delete()
                record.creditsFileName?.let { resolveRecordFile(record, it)?.delete() }
                record.licenseFileName?.let { resolveRecordFile(record, it)?.delete() }
            }
        }
    }

    fun gcUnreferencedGenerationDirs(activeKeys: Set<String>) {
        if (!editionsRoot.isDirectory) return
        editionsRoot.listFiles().orEmpty().forEach { edDir ->
            if (!edDir.isDirectory) {
                edDir.delete()
                return@forEach
            }
            edDir.listFiles().orEmpty().forEach { genDir ->
                val key = "${edDir.name}/${genDir.name}"
                if (key !in activeKeys && isContainedInOptionalDir(genDir)) genDir.deleteRecursively()
            }
            if (edDir.list().isNullOrEmpty()) edDir.delete()
        }
    }

    fun cleanupStaleStaging() {
        if (stagingRoot.isDirectory) stagingRoot.listFiles().orEmpty().forEach { it.deleteRecursively() }
    }

    fun safeChild(parent: File, leaf: String): File {
        require(isSafeLeafName(leaf)) { "Unsafe path component: $leaf" }
        val child = File(parent, leaf)
        if (!isContainedInOptionalDir(child)) throw IOException("Path escapes dictionary storage root: $leaf")
        return child
    }

    fun computeFileSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().toSha256Hex()
    }

    private fun isContainedInOptionalDir(target: File): Boolean = runCatching {
        val rootPath = optionalDirectory.canonicalFile.path
        val targetPath = target.canonicalFile.path
        targetPath == rootPath || targetPath.startsWith(rootPath + File.separator)
    }.getOrDefault(false)

    private fun parseRegistryFile(file: File): List<PersistedOptionalEdition>? {
        if (!file.isFile) return null
        return runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val editionId = obj.optString("editionId", "").trim()
                    val language = obj.optString("language", "").trim().lowercase(Locale.ROOT)
                    val sqliteFile = obj.optString("sqliteFileName", "").trim()
                    if (!isValidEditionId(editionId) || !isValidLanguageCode(language) || !isSafeLeafName(sqliteFile)) continue
                    val generation = obj.optString("generation", "").trim().takeIf { isSafeLeafName(it) }
                    val sha = obj.optString("sqliteSha256", "").trim().lowercase(Locale.ROOT).takeIf(::isValidSha256Hex)
                    val size = if (obj.has("sqliteSizeBytes")) obj.optLong("sqliteSizeBytes", -1L).takeIf { it > 0L } else null
                    val credits = obj.optString("creditsFileName", "").trim().takeIf { isSafeLeafName(it) }
                    val license = obj.optString("licenseFileName", "").trim().takeIf { isSafeLeafName(it) }
                    add(PersistedOptionalEdition(editionId, language, generation, sqliteFile, sha, size, credits, license))
                }
            }
        }.getOrNull()
    }

    companion object {
        const val REGISTRY_FILE = "optional_editions.json"
        const val EDITIONS_DIR = "editions"
        const val STAGING_DIR = "staging"
    }
}
