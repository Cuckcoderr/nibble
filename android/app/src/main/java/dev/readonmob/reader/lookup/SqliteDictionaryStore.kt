package dev.readonmob.reader.lookup

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import java.io.File
import java.io.FileInputStream
import java.util.Locale

internal sealed interface SqliteEditionValidationResult {
    data class Valid(
        val meta: Map<String, String>,
        val provenance: DictionaryEditionProvenance,
        val entryCount: Int,
        val senseCount: Int,
        val lookupKeyCount: Int,
    ) : SqliteEditionValidationResult

    data class Invalid(
        val error: DictionaryError,
    ) : SqliteEditionValidationResult
}

internal object SqliteDictionaryStore {
    const val EXPECTED_SCHEMA_VERSION = 1
    private val SQLITE_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

    /** The built-in edition has 638 letters here. */
    private const val MOST_META_LETTERS = 1_000_000

    private val REQUIRED_TABLES = setOf(
        "edition_meta",
        "entries",
        "senses",
        "lookup_index",
        "entry_relations",
    )

    private val REQUIRED_META_KEYS = setOf(
        "schema_version",
        "edition_id",
        "display_name",
        "language",
        "language_name",
        "source_name",
        "source_url",
        "dump_date",
        "extracted_date",
        "extractor",
        "extractor_version",
        "source_sha256",
        "license_spdx",
        "license_name",
        "license_url",
        "required_notice",
        "entry_count",
        "sense_count",
        "lookup_key_count",
        "tool_version",
    )

    fun hasValidSqliteHeader(file: File): Boolean {
        if (!file.isFile || file.length() < 100L) return false
        val header = ByteArray(SQLITE_MAGIC.size)
        val read = runCatching { FileInputStream(file).use { it.read(header) } }.getOrDefault(-1)
        return read == SQLITE_MAGIC.size && header.contentEquals(SQLITE_MAGIC)
    }

    fun validateDatabaseFile(
        file: File,
        expectedEditionId: String? = null,
        expectedLanguage: String? = null,
        runQuickCheck: Boolean = true,
    ): SqliteEditionValidationResult {
        if (!hasValidSqliteHeader(file)) {
            return SqliteEditionValidationResult.Invalid(
                DictionaryError.CorruptedEdition("File is missing SQLite header: ${file.name}"),
            )
        }
        val db = try {
            openReadOnlyDatabase(file)
        } catch (err: SQLiteException) {
            return SqliteEditionValidationResult.Invalid(
                DictionaryError.CorruptedEdition(err.message ?: "Unable to open SQLite dictionary"),
            )
        }
        return try {
            validateOpenDatabase(db, expectedEditionId, expectedLanguage, runQuickCheck)
        } catch (err: SQLiteException) {
            SqliteEditionValidationResult.Invalid(
                DictionaryError.CorruptedEdition(err.message ?: "SQLite validation failed"),
            )
        } finally {
            db.close()
        }
    }

    fun openHandle(
        file: File,
        provenanceOverride: DictionaryEditionProvenance? = null,
        runQuickCheck: Boolean = false,
        expectedEditionId: String? = null,
        expectedLanguage: String? = null,
    ): SqliteDictionaryHandle {
        if (!hasValidSqliteHeader(file)) {
            throw SQLiteException("Invalid SQLite file header: ${file.name}")
        }
        val db = openReadOnlyDatabase(file)
        val validation = try {
            validateOpenDatabase(db, expectedEditionId, expectedLanguage, runQuickCheck)
        } catch (err: Throwable) {
            db.close()
            throw err
        }
        when (validation) {
            is SqliteEditionValidationResult.Invalid -> {
                db.close()
                throw SQLiteException(validation.error.message)
            }
            is SqliteEditionValidationResult.Valid -> {
                val prov = provenanceOverride ?: validation.provenance
                return SqliteDictionaryHandle(
                    file = file,
                    editionId = prov.editionId,
                    language = prov.language,
                    languageName = prov.languageName,
                    displayName = prov.displayName,
                    entryCount = validation.entryCount,
                    senseCount = validation.senseCount,
                    lookupKeyCount = validation.lookupKeyCount,
                    provenance = prov,
                    db = db,
                )
            }
        }
    }

    private fun openReadOnlyDatabase(file: File): SQLiteDatabase = SQLiteDatabase.openDatabase(
        file.absolutePath,
        null,
        SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
    )

    /** A table that stores its rows. A virtual table or a worked-out column could make endless text from a small file. */
    private fun SQLiteDatabase.hasPlainTable(name: String): Boolean {
        val stored = rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ? AND sql NOT LIKE 'CREATE VIRTUAL%';",
            arrayOf(name),
        ).use { it.moveToFirst() }
        // Versions of SQLite without this pragma answer with no rows. They have no such columns either.
        return stored && rawQuery("PRAGMA table_xinfo($name);", null).use { c ->
            val hidden = c.getColumnIndex("hidden")
            generateSequence { c.moveToNext().takeIf { it } }.none { hidden >= 0 && c.getInt(hidden) != 0 }
        }
    }

    private fun validateOpenDatabase(
        db: SQLiteDatabase,
        expectedEditionId: String?,
        expectedLanguage: String?,
        runQuickCheck: Boolean,
    ): SqliteEditionValidationResult {
        val userVersion = db.rawQuery("PRAGMA user_version;", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else -1
        }
        if (userVersion != EXPECTED_SCHEMA_VERSION) {
            return SqliteEditionValidationResult.Invalid(
                DictionaryError.UnsupportedSchema(userVersion, EXPECTED_SCHEMA_VERSION),
            )
        }

        val missingTables = REQUIRED_TABLES.filterNot { db.hasPlainTable(it) }
        if (missingTables.isNotEmpty()) {
            return SqliteEditionValidationResult.Invalid(
                DictionaryError.CorruptedEdition("Missing required tables: ${missingTables.sorted().joinToString()}"),
            )
        }

        if (runQuickCheck) {
            val checkRows = buildList {
                db.rawQuery("PRAGMA quick_check;", null).use { c ->
                    while (c.moveToNext()) add(c.getString(0))
                }
            }
            if (checkRows.size != 1 || !checkRows[0].equals("ok", ignoreCase = true)) {
                return SqliteEditionValidationResult.Invalid(
                    DictionaryError.CorruptedEdition("PRAGMA quick_check failed: ${checkRows.take(3)}"),
                )
            }
        }

        val meta = LinkedHashMap<String, String>()
        val room = DictionaryReadLimit(MOST_META_LETTERS)
        db.rawQuery("SELECT key, value FROM edition_meta;", null).use { c ->
            while (c.moveToNext()) meta[room.take(c.getString(0))] = room.take(c.getString(1))
        }
        val missingMeta = REQUIRED_META_KEYS - meta.keys
        if (missingMeta.isNotEmpty()) {
            return SqliteEditionValidationResult.Invalid(
                DictionaryError.CorruptedEdition("Missing edition_meta keys: ${missingMeta.sorted().joinToString()}"),
            )
        }
        val metaSchema = meta["schema_version"]?.toIntOrNull() ?: -1
        if (metaSchema != EXPECTED_SCHEMA_VERSION) {
            return SqliteEditionValidationResult.Invalid(
                DictionaryError.UnsupportedSchema(metaSchema, EXPECTED_SCHEMA_VERSION),
            )
        }
        val editionId = meta.getValue("edition_id").trim()
        val language = meta.getValue("language").trim().lowercase(Locale.ROOT)
        if (!isValidEditionId(editionId) || !isValidLanguageCode(language)) {
            return SqliteEditionValidationResult.Invalid(
                DictionaryError.CorruptedEdition("Invalid edition identity in edition_meta"),
            )
        }
        if (expectedEditionId != null && editionId != expectedEditionId) {
            return SqliteEditionValidationResult.Invalid(
                DictionaryError.CorruptedEdition("Expected edition_id $expectedEditionId, found $editionId"),
            )
        }
        if (expectedLanguage != null && language != expectedLanguage.lowercase(Locale.ROOT)) {
            return SqliteEditionValidationResult.Invalid(
                DictionaryError.CorruptedEdition("Expected language $expectedLanguage, found $language"),
            )
        }

        val entryCount = meta["entry_count"]?.toIntOrNull() ?: 0
        val senseCount = meta["sense_count"]?.toIntOrNull() ?: 0
        val lookupKeyCount = meta["lookup_key_count"]?.toIntOrNull() ?: 0
        val provenance = DictionaryEditionProvenance(
            editionId = editionId,
            displayName = meta.getValue("display_name"),
            language = language,
            languageName = meta.getValue("language_name"),
            sourceName = meta.getValue("source_name"),
            sourceUrl = meta.getValue("source_url"),
            dumpDate = meta.getValue("dump_date"),
            extractedDate = meta.getValue("extracted_date"),
            extractor = meta.getValue("extractor"),
            extractorVersion = meta.getValue("extractor_version"),
            sourceSha256 = meta.getValue("source_sha256"),
            licenseSpdx = meta.getValue("license_spdx"),
            licenseName = meta.getValue("license_name"),
            licenseUrl = meta.getValue("license_url"),
            shareAlike = meta.getValue("license_spdx").contains("SA", ignoreCase = true),
            requiredNotice = meta.getValue("required_notice"),
        )
        return SqliteEditionValidationResult.Valid(meta, provenance, entryCount, senseCount, lookupKeyCount)
    }
}
